// Copyright MetoChat contributors.
// export-user-data: Asynchronous DSAR data export worker (ADR 0037).
//
// Triggered either by:
//   1. `public.dispatch_data_export_job` via `pg_net` with header `x-metochat-push-secret` and
//      payload `{ "job_id": "<uuid>" }`, or
//   2. The signed-in client with `Authorization: Bearer <jwt>` and payload `{ "job_id": "<uuid>" }`
//      (so environments without Vault `pg_net` secrets still complete exports immediately).
//
// Collects the user's personal data (profile, notification preferences, friendships, outgoing blocks,
// conversation participation, visible messages, reactions, stars, poll votes, sticker packs, and
// 24-hour signed media URLs), packages them into a `.zip` archive in the private `dsar-exports`
// Storage bucket, transitions `public.dsar_export_jobs` to `ready` (emitting `data_export_changed`
// on `inbox:<user_id>`), and optionally sends an email download link or push notification.

const EXPORT_TTL_SECONDS = 24 * 60 * 60;
const PAGE_SIZE = 200;
const UTF8_ENCODER = new TextEncoder();

interface WorkerConfig {
  supabaseUrl: string;
  serviceRoleKey: string;
  anonKey: string;
  webhookSecret: string | null;
  resendApiKey: string | null;
  resendFromEmail: string;
}

interface ExportJobRow {
  id: string;
  user_id: string;
  delivery_method: "in_app" | "email";
  status: "pending" | "processing" | "ready" | "expired" | "failed";
  storage_path: string | null;
  file_name: string | null;
  size_bytes: number | null;
  error_code: string | null;
  requested_at: string;
  completed_at: string | null;
  expires_at: string | null;
  email_sent_at: string | null;
}

interface ZipEntryInput {
  name: string;
  content: Uint8Array | string;
  modifiedAt?: Date;
}

Deno.serve(async (request: Request): Promise<Response> => {
  if (request.method !== "POST") return json({ error: "Method not allowed" }, 405);

  let config: WorkerConfig;
  try {
    config = readWorkerConfig();
  } catch (error) {
    console.error(`export-user-data is not configured: ${error}`);
    return json({ error: "Not configured" }, 500);
  }

  let body: Record<string, unknown> = {};
  try {
    const raw = await request.text();
    if (raw.trim().length > 0) {
      body = JSON.parse(raw) as Record<string, unknown>;
    }
  } catch {
    return json({ error: "Invalid JSON" }, 400);
  }

  const webhookHeader = request.headers.get("x-metochat-push-secret");
  const isWebhookAuthorized = Boolean(
    config.webhookSecret && webhookHeader && webhookHeader === config.webhookSecret,
  );

  let authenticatedUserId: string | null = null;
  if (!isWebhookAuthorized) {
    const authHeader = request.headers.get("authorization") ?? "";
    const bearer = authHeader.toLowerCase().startsWith("bearer ")
      ? authHeader.slice(7).trim()
      : "";
    if (!bearer) {
      return json({ error: "Unauthorized" }, 401);
    }
    authenticatedUserId = await verifyUserBearerToken(config, bearer);
    if (!authenticatedUserId) {
      return json({ error: "Unauthorized" }, 401);
    }
  }

  const requestedJobId = asNonEmptyString(body.job_id);
  try {
    const job = await findTargetJob(config, requestedJobId, authenticatedUserId);
    if (!job) {
      return json({ ignored: "job_not_found" }, 200);
    }
    if (authenticatedUserId && job.user_id !== authenticatedUserId) {
      return json({ error: "Forbidden" }, 403);
    }
    if (job.status === "ready") {
      return json({ status: "ready", job_id: job.id }, 200);
    }
    if (job.status !== "pending") {
      return json({ status: job.status, job_id: job.id }, 200);
    }

    const claimed = await claimPendingJob(config, job.id);
    if (!claimed) {
      return json({ status: "already_claimed", job_id: job.id }, 200);
    }

    const completed = await executeExportJob(config, claimed);
    return json({ status: completed.status, job_id: completed.id, size_bytes: completed.size_bytes }, 200);
  } catch (error) {
    console.error(`Processing DSAR export job failed: ${error}`);
    if (requestedJobId) {
      await markJobFailed(config, requestedJobId, "export_generation_failed").catch((err) =>
        console.error(`Marking job ${requestedJobId} as failed also failed: ${err}`)
      );
    }
    return json({ failed: `${error}` }, 200);
  }
});

function readWorkerConfig(): WorkerConfig {
  const supabaseUrl = (Deno.env.get("SUPABASE_URL") ?? "").replace(/\/+$/, "");
  const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  const anonKey = Deno.env.get("SUPABASE_ANON_KEY") ?? serviceRoleKey;
  if (!supabaseUrl || !serviceRoleKey) {
    throw new Error("SUPABASE_URL and SUPABASE_SERVICE_ROLE_KEY are required");
  }
  return {
    supabaseUrl,
    serviceRoleKey,
    anonKey,
    webhookSecret: Deno.env.get("PUSH_WEBHOOK_SECRET") ?? null,
    resendApiKey: Deno.env.get("RESEND_API_KEY") ?? null,
    resendFromEmail: Deno.env.get("RESEND_FROM_EMAIL") ?? "MetoChat Privacy <privacy@metochat.app>",
  };
}

async function verifyUserBearerToken(config: WorkerConfig, token: string): Promise<string | null> {
  const response = await fetch(`${config.supabaseUrl}/auth/v1/user`, {
    headers: {
      apikey: config.anonKey,
      Authorization: `Bearer ${token}`,
    },
  });
  if (!response.ok) return null;
  const user = await response.json() as { id?: unknown };
  return asNonEmptyString(user.id);
}

async function findTargetJob(
  config: WorkerConfig,
  jobId: string | null,
  userId: string | null,
): Promise<ExportJobRow | null> {
  const params = new URLSearchParams();
  params.set(
    "select",
    "id,user_id,delivery_method,status,storage_path,file_name,size_bytes,error_code,requested_at,completed_at,expires_at,email_sent_at",
  );
  if (jobId) {
    params.set("id", `eq.${jobId}`);
  } else if (userId) {
    params.set("user_id", `eq.${userId}`);
    params.set("status", "eq.pending");
    params.set("order", "requested_at.desc,id.desc");
  } else {
    return null;
  }
  params.set("limit", "1");

  const rows = await restSelect<ExportJobRow>(config, "dsar_export_jobs", params);
  return rows[0] ?? null;
}

async function claimPendingJob(config: WorkerConfig, jobId: string): Promise<ExportJobRow | null> {
  const url = `${config.supabaseUrl}/rest/v1/dsar_export_jobs?id=eq.${encodeURIComponent(jobId)}&status=eq.pending`;
  const response = await fetch(url, {
    method: "PATCH",
    headers: {
      apikey: config.serviceRoleKey,
      Authorization: `Bearer ${config.serviceRoleKey}`,
      "Content-Type": "application/json",
      Prefer: "return=representation",
    },
    body: JSON.stringify({ status: "processing" }),
  });
  if (!response.ok) {
    throw new Error(`Claiming job ${jobId} failed with ${response.status}: ${await response.text()}`);
  }
  const rows = await response.json() as ExportJobRow[];
  return rows[0] ?? null;
}

async function markJobFailed(config: WorkerConfig, jobId: string, errorCode: string): Promise<void> {
  const url = `${config.supabaseUrl}/rest/v1/dsar_export_jobs?id=eq.${encodeURIComponent(jobId)}`;
  await fetch(url, {
    method: "PATCH",
    headers: {
      apikey: config.serviceRoleKey,
      Authorization: `Bearer ${config.serviceRoleKey}`,
      "Content-Type": "application/json",
      Prefer: "return=minimal",
    },
    body: JSON.stringify({
      status: "failed",
      error_code: errorCode,
      completed_at: new Date().toISOString(),
    }),
  });
}

async function executeExportJob(config: WorkerConfig, job: ExportJobRow): Promise<ExportJobRow> {
  const userId = job.user_id;
  const now = new Date();
  const exportedAt = now.toISOString();
  const expiresAt = new Date(now.getTime() + EXPORT_TTL_SECONDS * 1000).toISOString();
  const dateLabel = exportedAt.slice(0, 10);

  const [
    authUser,
    profileRows,
    notificationPrefsRows,
    deviceRows,
    friendships,
    outgoingBlocks,
    participations,
    hiddenRows,
    reactions,
    stars,
    pollVotes,
    stickerPacks,
    stickerItems,
  ] = await Promise.all([
    fetchAuthUserSummary(config, userId),
    restSelect<Record<string, unknown>>(
      config,
      "profiles",
      new URLSearchParams({
        id: `eq.${userId}`,
        select: "id,username,display_name,first_name,last_name,bio,avatar_url,created_at,updated_at",
        limit: "1",
      }),
    ),
    restSelect<Record<string, unknown>>(
      config,
      "notification_preferences",
      new URLSearchParams({
        user_id: `eq.${userId}`,
        select: "messages_enabled,groups_enabled,friend_requests_enabled,preview_enabled,updated_at",
        limit: "1",
      }),
    ),
    // Raw push tokens are omitted so an exported file cannot be used to target APNs/FCM directly.
    restSelect<Record<string, unknown>>(
      config,
      "device_tokens",
      new URLSearchParams({
        user_id: `eq.${userId}`,
        select: "id,platform,created_at,updated_at",
        order: "created_at.asc,id.asc",
      }),
    ),
    fetchAllKeyset(config, "friendships", {
      or: `(requester_id.eq.${userId},addressee_id.eq.${userId})`,
      select: "id,requester_id,addressee_id,status,created_at,responded_at",
    }),
    // GDPR Art. 15(4) & ADR 0029: only blocks initiated by the user (`blocker_id = userId`) are exported.
    fetchAllKeyset(config, "user_blocks", {
      blocker_id: `eq.${userId}`,
      select: "id,blocked_id,created_at,unblocked_at",
    }),
    restSelect<{
      conversation_id: string;
      role: string;
      joined_at: string;
      last_read_at: string | null;
      cleared_at: string | null;
      hidden_at: string | null;
      muted_until: string | null;
      pinned_at: string | null;
      archived_at: string | null;
    }>(
      config,
      "conversation_participants",
      new URLSearchParams({
        user_id: `eq.${userId}`,
        select: "conversation_id,role,joined_at,last_read_at,cleared_at,hidden_at,muted_until,pinned_at,archived_at",
        order: "joined_at.asc,conversation_id.asc",
      }),
    ),
    restSelect<{ message_id: string }>(
      config,
      "message_hidden",
      new URLSearchParams({
        user_id: `eq.${userId}`,
        select: "message_id",
      }),
    ),
    fetchAllKeyset(config, "message_reactions", {
      user_id: `eq.${userId}`,
      select: "message_id,emoji,created_at",
    }, "message_id"),
    fetchAllKeyset(config, "message_stars", {
      user_id: `eq.${userId}`,
      select: "message_id,created_at",
    }, "message_id"),
    fetchAllKeyset(config, "message_poll_votes", {
      user_id: `eq.${userId}`,
      select: "message_id,option_index,created_at",
    }, "message_id"),
    restSelect<Record<string, unknown>>(
      config,
      "sticker_packs",
      new URLSearchParams({
        user_id: `eq.${userId}`,
        deleted_at: "is.null",
        select: "id,name,created_at,updated_at",
        order: "created_at.asc,id.asc",
      }),
    ),
    restSelect<{
      id: string;
      pack_id: string;
      name: string | null;
      emojis: string[];
      storage_path: string;
      mime_type: string;
      width: number;
      height: number;
      size_bytes: number;
      created_at: string;
      updated_at: string;
    }>(
      config,
      "sticker_pack_items",
      new URLSearchParams({
        user_id: `eq.${userId}`,
        deleted_at: "is.null",
        select: "id,pack_id,name,emojis,storage_path,mime_type,width,height,size_bytes,created_at,updated_at",
        order: "created_at.asc,id.asc",
      }),
    ),
  ]);

  const hiddenMessageIds = new Set(hiddenRows.map((row) => row.message_id));
  const conversationIds = participations.map((row) => row.conversation_id);
  const conversationRows = conversationIds.length > 0
    ? await restSelect<{
      id: string;
      kind: string;
      title: string | null;
      group_photo_path: string | null;
      created_at: string;
      last_message_at: string | null;
    }>(
      config,
      "conversations",
      new URLSearchParams({
        id: `in.(${conversationIds.join(",")})`,
        select: "id,kind,title,group_photo_path,created_at,last_message_at",
      }),
    )
    : [];
  const conversationById = new Map(conversationRows.map((row) => [row.id, row]));

  const exportedConversations = participations.map((participation) => ({
    conversation: conversationById.get(participation.conversation_id) ?? { id: participation.conversation_id },
    participation,
  }));

  const exportedMessages: Record<string, unknown>[] = [];
  const exportedAttachments: {
    message_id: string;
    conversation_id: string;
    position: number;
    storage_path: string;
    file_name: string | null;
    mime_type: string;
    size_bytes: number;
    width: number | null;
    height: number | null;
    duration_ms: number | null;
    created_at: string;
  }[] = [];

  for (const participation of participations) {
    const rawMessages = await fetchConversationMessagesKeyset(
      config,
      participation.conversation_id,
      participation.cleared_at,
    );
    const visibleMessages = rawMessages.filter((msg) => !hiddenMessageIds.has(String(msg.id)));
    const activeMessageIds: string[] = [];

    for (const msg of visibleMessages) {
      const isDeleted = msg.deleted_at !== null && msg.deleted_at !== undefined;
      if (!isDeleted) {
        activeMessageIds.push(String(msg.id));
      }
      exportedMessages.push({
        id: msg.id,
        conversation_id: msg.conversation_id,
        sender_id: msg.sender_id,
        kind: msg.kind,
        body: isDeleted ? null : msg.body,
        reply_to_id: msg.reply_to_id,
        forwarded_from_message_id: msg.forwarded_from_message_id ?? null,
        location_latitude: isDeleted ? null : msg.location_latitude,
        location_longitude: isDeleted ? null : msg.location_longitude,
        location_label: isDeleted ? null : msg.location_label,
        created_at: msg.created_at,
        edited_at: msg.edited_at,
        deleted_at: msg.deleted_at,
      });
    }

    for (let i = 0; i < activeMessageIds.length; i += 100) {
      const batch = activeMessageIds.slice(i, i + 100);
      const attachments = await restSelect<{
        message_id: string;
        position: number;
        storage_path: string;
        file_name: string | null;
        mime_type: string;
        size_bytes: number;
        width: number | null;
        height: number | null;
        duration_ms: number | null;
        created_at: string;
      }>(
        config,
        "message_attachments",
        new URLSearchParams({
          message_id: `in.(${batch.join(",")})`,
          select: "message_id,position,storage_path,file_name,mime_type,size_bytes,width,height,duration_ms,created_at",
          order: "message_id.asc,position.asc",
        }),
      );
      for (const att of attachments) {
        exportedAttachments.push({
          ...att,
          conversation_id: participation.conversation_id,
        });
      }
    }
  }

  // Generate 24-hour signed URLs for media objects.
  const mediaUrls: Record<string, unknown>[] = [];
  const profile = profileRows[0] ?? null;
  const avatarUrl = asNonEmptyString(profile?.avatar_url);
  if (avatarUrl) {
    mediaUrls.push({
      category: "avatar",
      bucket: "avatars",
      url: avatarUrl,
      expires_at: null,
    });
  }

  for (const item of stickerItems) {
    const signedUrl = await createSignedStorageUrl(
      config,
      "sticker-library",
      item.storage_path,
      EXPORT_TTL_SECONDS,
    );
    mediaUrls.push({
      category: "sticker",
      bucket: "sticker-library",
      sticker_id: item.id,
      pack_id: item.pack_id,
      storage_path: item.storage_path,
      mime_type: item.mime_type,
      size_bytes: item.size_bytes,
      signed_url: signedUrl,
      expires_at: expiresAt,
    });
  }

  for (const att of exportedAttachments) {
    const signedUrl = await createSignedStorageUrl(
      config,
      "chat-media",
      att.storage_path,
      EXPORT_TTL_SECONDS,
    );
    mediaUrls.push({
      category: "chat_attachment",
      bucket: "chat-media",
      conversation_id: att.conversation_id,
      message_id: att.message_id,
      position: att.position,
      storage_path: att.storage_path,
      file_name: att.file_name,
      mime_type: att.mime_type,
      size_bytes: att.size_bytes,
      signed_url: signedUrl,
      expires_at: expiresAt,
    });
  }

  const manifest = {
    schema_version: 1,
    application: "MetoChat",
    job_id: job.id,
    user_id: userId,
    delivery_method: job.delivery_method,
    requested_at: job.requested_at,
    exported_at: exportedAt,
    expires_at: expiresAt,
    counts: {
      conversations: exportedConversations.length,
      messages: exportedMessages.length,
      attachments: exportedAttachments.length,
      friendships: friendships.length,
      blocked_users: outgoingBlocks.length,
      sticker_packs: stickerPacks.length,
      stickers: stickerItems.length,
    },
    files: [
      "export_manifest.json",
      "profile.json",
      "social_graph.json",
      "conversations.json",
      "messages.json",
      "stickers.json",
      "media_urls.json",
      "README.txt",
    ],
  };

  const readmeText = [
    "MetoChat Personal Data Export (DSAR)",
    "====================================",
    `Export ID: ${job.id}`,
    `Exported at: ${exportedAt}`,
    `Expires at: ${expiresAt}`,
    "",
    "Included files:",
    "- export_manifest.json: Metadata and record counts for this archive.",
    "- profile.json: Your account identity, profile details, notification settings, and registered devices.",
    "- social_graph.json: Your friend connections, requests, and accounts you have blocked.",
    "- conversations.json: Direct and group conversations you participate in and your per-chat settings.",
    "- messages.json: Visible messages in your conversations, plus your reactions, stars, and poll votes.",
    "- stickers.json: Your custom sticker packs and sticker metadata.",
    "- media_urls.json: Time-limited (24-hour) signed download URLs for your avatar, stickers, and chat media.",
    "",
    "For your security, this archive and its signed media links expire 24 hours after generation.",
  ].join("\n");

  const zipBytes = buildZipArchive([
    { name: "export_manifest.json", content: prettyJson(manifest), modifiedAt: now },
    {
      name: "profile.json",
      content: prettyJson({
        account: authUser,
        profile,
        notification_preferences: notificationPrefsRows[0] ?? null,
        registered_devices: deviceRows,
      }),
      modifiedAt: now,
    },
    {
      name: "social_graph.json",
      content: prettyJson({
        friendships,
        blocked_users: outgoingBlocks,
      }),
      modifiedAt: now,
    },
    {
      name: "conversations.json",
      content: prettyJson({
        conversations: exportedConversations,
      }),
      modifiedAt: now,
    },
    {
      name: "messages.json",
      content: prettyJson({
        messages: exportedMessages,
        attachments: exportedAttachments,
        reactions,
        stars,
        poll_votes: pollVotes,
      }),
      modifiedAt: now,
    },
    {
      name: "stickers.json",
      content: prettyJson({
        packs: stickerPacks,
        items: stickerItems,
      }),
      modifiedAt: now,
    },
    {
      name: "media_urls.json",
      content: prettyJson({
        expires_at: expiresAt,
        media: mediaUrls,
      }),
      modifiedAt: now,
    },
    { name: "README.txt", content: readmeText, modifiedAt: now },
  ]);

  const fileName = `metochat-export-${dateLabel}.zip`;
  const storagePath = `${userId}/${job.id}/${fileName}`;
  await uploadExportArchive(config, storagePath, zipBytes);

  let emailSentAt: string | null = null;
  if (job.delivery_method === "email") {
    const recipientEmail = asNonEmptyString(authUser?.email);
    if (recipientEmail) {
      const archiveSignedUrl = await createSignedStorageUrl(
        config,
        "dsar-exports",
        storagePath,
        EXPORT_TTL_SECONDS,
      );
      if (archiveSignedUrl) {
        await sendExportReadyEmail(config, recipientEmail, archiveSignedUrl, fileName, expiresAt);
        emailSentAt = new Date().toISOString();
      }
    }
  }

  const updateUrl = `${config.supabaseUrl}/rest/v1/dsar_export_jobs?id=eq.${encodeURIComponent(job.id)}`;
  const updateResponse = await fetch(updateUrl, {
    method: "PATCH",
    headers: {
      apikey: config.serviceRoleKey,
      Authorization: `Bearer ${config.serviceRoleKey}`,
      "Content-Type": "application/json",
      Prefer: "return=representation",
    },
    body: JSON.stringify({
      status: "ready",
      storage_path: storagePath,
      file_name: fileName,
      size_bytes: zipBytes.byteLength,
      completed_at: exportedAt,
      expires_at: expiresAt,
      email_sent_at: emailSentAt,
      error_code: null,
    }),
  });
  if (!updateResponse.ok) {
    throw new Error(`Updating job ${job.id} to ready failed: ${updateResponse.status} ${await updateResponse.text()}`);
  }
  const updatedRows = await updateResponse.json() as ExportJobRow[];
  return updatedRows[0] ?? {
    ...job,
    status: "ready",
    storage_path: storagePath,
    file_name: fileName,
    size_bytes: zipBytes.byteLength,
    completed_at: exportedAt,
    expires_at: expiresAt,
    email_sent_at: emailSentAt,
  };
}

async function fetchAuthUserSummary(
  config: WorkerConfig,
  userId: string,
): Promise<Record<string, unknown> | null> {
  const response = await fetch(`${config.supabaseUrl}/auth/v1/admin/users/${encodeURIComponent(userId)}`, {
    headers: {
      apikey: config.serviceRoleKey,
      Authorization: `Bearer ${config.serviceRoleKey}`,
    },
  });
  if (!response.ok) return null;
  const raw = await response.json() as Record<string, unknown>;
  return {
    id: raw.id ?? userId,
    email: raw.email ?? null,
    email_confirmed_at: raw.email_confirmed_at ?? null,
    created_at: raw.created_at ?? null,
    last_sign_in_at: raw.last_sign_in_at ?? null,
  };
}

async function fetchAllKeyset(
  config: WorkerConfig,
  table: string,
  baseFilters: Record<string, string>,
  tieBreakerColumn = "id",
): Promise<Record<string, unknown>[]> {
  const results: Record<string, unknown>[] = [];
  let cursorCreatedAt: string | null = null;
  let cursorTieBreaker: string | null = null;

  while (true) {
    const params = new URLSearchParams(baseFilters);
    if (cursorCreatedAt && cursorTieBreaker) {
      params.set(
        "and",
        `(or(created_at.gt.${cursorCreatedAt},and(created_at.eq.${cursorCreatedAt},${tieBreakerColumn}.gt.${cursorTieBreaker})))`,
      );
    }
    params.set("order", `created_at.asc,${tieBreakerColumn}.asc`);
    params.set("limit", `${PAGE_SIZE}`);

    const page = await restSelect<Record<string, unknown>>(config, table, params);
    results.push(...page);
    if (page.length < PAGE_SIZE) break;

    const last = page[page.length - 1];
    cursorCreatedAt = asNonEmptyString(last.created_at);
    cursorTieBreaker = asNonEmptyString(last[tieBreakerColumn]);
    if (!cursorCreatedAt || !cursorTieBreaker) break;
  }
  return results;
}

async function fetchConversationMessagesKeyset(
  config: WorkerConfig,
  conversationId: string,
  clearedAt: string | null,
): Promise<Record<string, unknown>[]> {
  const results: Record<string, unknown>[] = [];
  let cursorCreatedAt: string | null = null;
  let cursorId: string | null = null;

  while (true) {
    const params = new URLSearchParams({
      conversation_id: `eq.${conversationId}`,
      select:
        "id,conversation_id,sender_id,kind,body,reply_to_id,forwarded_from_message_id,location_latitude,location_longitude,location_label,created_at,edited_at,deleted_at",
      order: "created_at.asc,id.asc",
      limit: `${PAGE_SIZE}`,
    });
    if (clearedAt) {
      params.set("created_at", `gt.${clearedAt}`);
    }
    if (cursorCreatedAt && cursorId) {
      params.set(
        "and",
        `(or(created_at.gt.${cursorCreatedAt},and(created_at.eq.${cursorCreatedAt},id.gt.${cursorId})))`,
      );
    }

    const page = await restSelect<Record<string, unknown>>(config, "messages", params);
    results.push(...page);
    if (page.length < PAGE_SIZE) break;

    const last = page[page.length - 1];
    cursorCreatedAt = asNonEmptyString(last.created_at);
    cursorId = asNonEmptyString(last.id);
    if (!cursorCreatedAt || !cursorId) break;
  }
  return results;
}

async function restSelect<T>(
  config: WorkerConfig,
  table: string,
  params: URLSearchParams,
): Promise<T[]> {
  const url = `${config.supabaseUrl}/rest/v1/${table}?${params.toString()}`;
  const response = await fetch(url, {
    headers: {
      apikey: config.serviceRoleKey,
      Authorization: `Bearer ${config.serviceRoleKey}`,
    },
  });
  if (!response.ok) {
    throw new Error(`SELECT ${table} failed with ${response.status}: ${await response.text()}`);
  }
  return await response.json() as T[];
}

async function uploadExportArchive(
  config: WorkerConfig,
  storagePath: string,
  zipBytes: Uint8Array,
): Promise<void> {
  const encodedPath = storagePath.split("/").map(encodeURIComponent).join("/");
  const url = `${config.supabaseUrl}/storage/v1/object/dsar-exports/${encodedPath}`;
  const response = await fetch(url, {
    method: "POST",
    headers: {
      apikey: config.serviceRoleKey,
      Authorization: `Bearer ${config.serviceRoleKey}`,
      "Content-Type": "application/zip",
      "x-upsert": "true",
    },
    body: zipBytes,
  });
  if (!response.ok) {
    throw new Error(`Uploading export archive to dsar-exports/${storagePath} failed: ${response.status} ${await response.text()}`);
  }
}

async function createSignedStorageUrl(
  config: WorkerConfig,
  bucket: string,
  storagePath: string,
  expiresInSeconds: number,
): Promise<string | null> {
  const encodedPath = storagePath.split("/").map(encodeURIComponent).join("/");
  const url = `${config.supabaseUrl}/storage/v1/object/sign/${bucket}/${encodedPath}`;
  const response = await fetch(url, {
    method: "POST",
    headers: {
      apikey: config.serviceRoleKey,
      Authorization: `Bearer ${config.serviceRoleKey}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify({ expiresIn: expiresInSeconds }),
  });
  if (!response.ok) return null;
  const payload = await response.json() as { signedURL?: string };
  if (!payload.signedURL) return null;
  return payload.signedURL.startsWith("http")
    ? payload.signedURL
    : `${config.supabaseUrl}/storage/v1${payload.signedURL}`;
}

async function sendExportReadyEmail(
  config: WorkerConfig,
  recipientEmail: string,
  signedDownloadUrl: string,
  fileName: string,
  expiresAt: string,
): Promise<void> {
  if (!config.resendApiKey) {
    console.info(
      `RESEND_API_KEY is not set; email delivery for ${fileName} recorded with in-app signed archive ready until ${expiresAt}.`,
    );
    return;
  }
  const response = await fetch("https://api.resend.com/emails", {
    method: "POST",
    headers: {
      Authorization: `Bearer ${config.resendApiKey}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify({
      from: config.resendFromEmail,
      to: [recipientEmail],
      subject: "Your MetoChat data export is ready",
      html: [
        "<p>Your requested MetoChat personal data archive is ready to download:</p>",
        `<p><a href="${signedDownloadUrl}">Download ${fileName}</a></p>`,
        `<p>For your security, this link expires at ${expiresAt}. You can also download the archive directly inside MetoChat under Profile &gt; Export your data.</p>`,
      ].join("\n"),
    }),
  });
  if (!response.ok) {
    console.warn(`Sending export email via Resend failed with ${response.status}: ${await response.text()}`);
  }
}

const CRC32_TABLE: Uint32Array = (() => {
  const table = new Uint32Array(256);
  for (let i = 0; i < 256; i++) {
    let c = i;
    for (let k = 0; k < 8; k++) {
      c = (c & 1) !== 0 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
    }
    table[i] = c >>> 0;
  }
  return table;
})();

function crc32(bytes: Uint8Array): number {
  let crc = 0xffffffff;
  for (let i = 0; i < bytes.length; i++) {
    crc = CRC32_TABLE[(crc ^ bytes[i]) & 0xff] ^ (crc >>> 8);
  }
  return (crc ^ 0xffffffff) >>> 0;
}

function buildZipArchive(entries: ZipEntryInput[]): Uint8Array {
  const localChunks: Uint8Array[] = [];
  const centralChunks: Uint8Array[] = [];
  let offset = 0;

  for (const entry of entries) {
    const nameBytes = UTF8_ENCODER.encode(entry.name);
    const dataBytes = typeof entry.content === "string"
      ? UTF8_ENCODER.encode(entry.content)
      : entry.content;
    const checksum = crc32(dataBytes);
    const { dosTime, dosDate } = toDosDateTime(entry.modifiedAt ?? new Date());

    const localHeader = new Uint8Array(30 + nameBytes.length);
    const localView = new DataView(localHeader.buffer);
    localView.setUint32(0, 0x04034b50, true);
    localView.setUint16(4, 20, true);
    localView.setUint16(6, 0x0800, true);
    localView.setUint16(8, 0, true);
    localView.setUint16(10, dosTime, true);
    localView.setUint16(12, dosDate, true);
    localView.setUint32(14, checksum, true);
    localView.setUint32(18, dataBytes.length, true);
    localView.setUint32(22, dataBytes.length, true);
    localView.setUint16(26, nameBytes.length, true);
    localView.setUint16(28, 0, true);
    localHeader.set(nameBytes, 30);

    const centralHeader = new Uint8Array(46 + nameBytes.length);
    const centralView = new DataView(centralHeader.buffer);
    centralView.setUint32(0, 0x02014b50, true);
    centralView.setUint16(4, 20, true);
    centralView.setUint16(6, 20, true);
    centralView.setUint16(8, 0x0800, true);
    centralView.setUint16(10, 0, true);
    centralView.setUint16(12, dosTime, true);
    centralView.setUint16(14, dosDate, true);
    centralView.setUint32(16, checksum, true);
    centralView.setUint32(20, dataBytes.length, true);
    centralView.setUint32(24, dataBytes.length, true);
    centralView.setUint16(28, nameBytes.length, true);
    centralView.setUint16(30, 0, true);
    centralView.setUint16(32, 0, true);
    centralView.setUint16(34, 0, true);
    centralView.setUint16(36, 0, true);
    centralView.setUint32(38, 0, true);
    centralView.setUint32(42, offset, true);
    centralHeader.set(nameBytes, 46);

    localChunks.push(localHeader, dataBytes);
    centralChunks.push(centralHeader);
    offset += localHeader.length + dataBytes.length;
  }

  const centralDirectoryOffset = offset;
  let centralDirectorySize = 0;
  for (const chunk of centralChunks) {
    centralDirectorySize += chunk.length;
  }

  const eocd = new Uint8Array(22);
  const eocdView = new DataView(eocd.buffer);
  eocdView.setUint32(0, 0x06054b50, true);
  eocdView.setUint16(4, 0, true);
  eocdView.setUint16(6, 0, true);
  eocdView.setUint16(8, entries.length, true);
  eocdView.setUint16(10, entries.length, true);
  eocdView.setUint32(12, centralDirectorySize, true);
  eocdView.setUint32(16, centralDirectoryOffset, true);
  eocdView.setUint16(20, 0, true);

  const totalSize = centralDirectoryOffset + centralDirectorySize + eocd.length;
  const archive = new Uint8Array(totalSize);
  let cursor = 0;
  for (const chunk of localChunks) {
    archive.set(chunk, cursor);
    cursor += chunk.length;
  }
  for (const chunk of centralChunks) {
    archive.set(chunk, cursor);
    cursor += chunk.length;
  }
  archive.set(eocd, cursor);
  return archive;
}

function toDosDateTime(date: Date): { dosTime: number; dosDate: number } {
  const year = Math.max(1980, Math.min(2107, date.getUTCFullYear()));
  const month = date.getUTCMonth() + 1;
  const day = date.getUTCDate();
  const hours = date.getUTCHours();
  const minutes = date.getUTCMinutes();
  const seconds = Math.floor(date.getUTCSeconds() / 2);

  const dosTime = ((hours & 0x1f) << 11) | ((minutes & 0x3f) << 5) | (seconds & 0x1f);
  const dosDate = (((year - 1980) & 0x7f) << 9) | ((month & 0x0f) << 5) | (day & 0x1f);
  return { dosTime, dosDate };
}

function prettyJson(value: unknown): string {
  return JSON.stringify(value, null, 2);
}

function asNonEmptyString(value: unknown): string | null {
  return typeof value === "string" && value.trim().length > 0 ? value.trim() : null;
}

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}
