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
// conversation participation, visible messages, attachments, polls, reactions, stars, poll votes,
// sticker packs, and 24-hour signed media URLs), packages them into a `.zip` archive in the private
// `dsar-exports` Storage bucket, transitions `public.dsar_export_jobs` to `ready` (emitting
// `data_export_changed` on `inbox:<user_id>`), and optionally sends an email download link.
// MLS content is exported ONLY as post-join/clear opaque wire, never decrypted server-side.

import { mlsExportBoundary, validateMlsExportPage } from "./mls-export.ts";
import type { MlsExportParticipation, MlsExportWire } from "./mls-export.ts";

const EXPORT_TTL_SECONDS = 24 * 60 * 60;
const PAGE_SIZE = 200;
const IN_BATCH_SIZE = 100;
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

interface ExportParticipationRow extends MlsExportParticipation {
  role: string;
  joined_at: string;
  last_read_at: string | null;
  cleared_at: string | null;
  hidden_at: string | null;
  muted_until: string | null;
  pinned_at: string | null;
  archived_at: string | null;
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
  // A caller-supplied job_id must NEVER be used for a service-role failure update. Only the
  // authenticated owner's successfully claimed job may be marked failed by this worker.
  let claimedJobId: string | null = null;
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
    if (claimed.id !== job.id || claimed.user_id !== job.user_id) {
      throw new Error("DSAR claim owner or job changed");
    }
    claimedJobId = claimed.id;

    const completed = await executeExportJob(config, claimed);
    return json({ status: completed.status, job_id: completed.id, size_bytes: completed.size_bytes }, 200);
  } catch (error) {
    console.error(`Processing DSAR export job failed: ${error}`);
    if (claimedJobId) {
      await markJobFailed(config, claimedJobId, "export_generation_failed").catch((err) =>
        console.error(`Marking job ${claimedJobId} as failed also failed: ${err}`)
      );
    }
    // Never reflect a service-role SQL/Storage error (or an opaque wire) to the caller.
    return json({ failed: "export_generation_failed" }, 200);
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

async function reconcileExpiredJobs(config: WorkerConfig, userId: string): Promise<void> {
  await fetch(`${config.supabaseUrl}/rest/v1/rpc/reconcile_user_data_export_jobs`, {
    method: "POST",
    headers: {
      apikey: config.serviceRoleKey,
      Authorization: `Bearer ${config.serviceRoleKey}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify({ p_user_id: userId }),
  }).catch(() => undefined);
}

async function executeExportJob(config: WorkerConfig, job: ExportJobRow): Promise<ExportJobRow> {
  const userId = job.user_id;
  await reconcileExpiredJobs(config, userId);

  const now = new Date();
  const exportedAt = now.toISOString();
  const expiresAt = new Date(now.getTime() + EXPORT_TTL_SECONDS * 1000).toISOString();
  const dateLabel = exportedAt.slice(0, 10);

  const [
    authUser,
    profileRows,
    notificationPrefsRows,
    presenceRows,
    deviceRows,
    deviceSessionRows,
    friendships,
    outgoingBlocks,
    participations,
    hiddenRows,
    reactions,
    stars,
    pollVotes,
    stickerPacks,
    stickerItems,
    e2eeDeviceKeys,
    e2eeKeyBackups,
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
    // Own presence privacy setting and last server-recorded timestamp (ADR 0039). Internal runtime
    // lease fields (`is_online`, `lease_expires_at`) are omitted.
    restSelect<Record<string, unknown>>(
      config,
      "user_presence",
      new URLSearchParams({
        user_id: `eq.${userId}`,
        select: "visibility,last_seen_at,updated_at",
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
    // The devices the account is signed in on (ADR 0038). The GoTrue session ids and the
    // installation ids are omitted: they name sessions, not data the user wrote.
    restSelect<Record<string, unknown>>(
      config,
      "device_sessions",
      new URLSearchParams({
        user_id: `eq.${userId}`,
        select: "id,device_name,platform,os_version,app_version,created_at,last_seen_at,revoked_at,revoked_reason",
        order: "created_at.desc,id.desc",
      }),
    ),
    fetchAllKeyset(
      config,
      "friendships",
      {
        or: `(requester_id.eq.${userId},addressee_id.eq.${userId})`,
        select: "id,requester_id,addressee_id,status,created_at,responded_at",
      },
      "created_at",
      "id",
    ),
    // GDPR Art. 15(4) & ADR 0029: only blocks initiated by the user (`blocker_id = userId`) are exported.
    fetchAllKeyset(
      config,
      "user_blocks",
      {
        blocker_id: `eq.${userId}`,
        select: "blocked_id,created_at,unblocked_at",
      },
      "created_at",
      "blocked_id",
    ),
    fetchAllKeyset<ExportParticipationRow>(
      config,
      "conversation_participants",
      {
        user_id: `eq.${userId}`,
        select: "conversation_id,role,joined_at,last_read_at,cleared_at,hidden_at,muted_until,pinned_at,archived_at,mls_join_delivery_order,mls_clear_delivery_order",
      },
      "joined_at",
      "conversation_id",
    ),
    fetchAllKeyset(
      config,
      "message_hidden",
      {
        user_id: `eq.${userId}`,
        select: "message_id,hidden_at",
      },
      "hidden_at",
      "message_id",
    ),
    fetchAllKeyset(
      config,
      "message_reactions",
      {
        user_id: `eq.${userId}`,
        select: "message_id,emoji,created_at",
      },
      "created_at",
      "message_id",
    ),
    fetchAllKeyset(
      config,
      "message_stars",
      {
        user_id: `eq.${userId}`,
        select: "message_id,starred_at",
      },
      "starred_at",
      "message_id",
    ),
    fetchAllKeyset(
      config,
      "message_poll_votes",
      {
        user_id: `eq.${userId}`,
        select: "option_id,message_id,created_at",
      },
      "created_at",
      "option_id",
    ),
    restSelect<Record<string, unknown>>(
      config,
      "sticker_packs",
      new URLSearchParams({
        user_id: `eq.${userId}`,
        is_deleted: "eq.false",
        select: "id,name,created_at_millis,updated_at_millis",
        order: "created_at_millis.asc,id.asc",
      }),
    ),
    restSelect<{
      id: string;
      pack_id: string;
      name: string;
      storage_path: string;
      mime_type: string;
      size_bytes: number;
      position: number;
      updated_at_millis: number;
    }>(
      config,
      "sticker_pack_items",
      new URLSearchParams({
        user_id: `eq.${userId}`,
        is_deleted: "eq.false",
        select: "id,pack_id,name,storage_path,mime_type,size_bytes,position,updated_at_millis",
        order: "pack_id.asc,position.asc,id.asc",
      }),
    ),
    // ADR 0048 §2.9: the E2EE material the account holds. The **public** device keys, which are
    // what the ciphertext in messages.json was sealed against, and the caller's own key backup —
    // sealed on the device with a password-derived key, so the server exports it without ever being
    // able to read it. The private keys never reach the server, so no export can contain them;
    // without them that ciphertext cannot be opened, which is what makes this a complete record of
    // what the service stores rather than a readable copy of the messages.
    restSelect<Record<string, unknown>>(
      config,
      "device_keys",
      new URLSearchParams({
        user_id: `eq.${userId}`,
        select: "id,device_id,public_key,fingerprint,created_at",
        order: "created_at.asc,id.asc",
      }),
    ),
    restSelect<Record<string, unknown>>(
      config,
      "key_backups",
      new URLSearchParams({
        user_id: `eq.${userId}`,
        select: "encrypted_key_bundle,salt,version,created_at,updated_at",
        limit: "1",
      }),
    ),
  ]);

  const hiddenMessageIds = new Set(
    hiddenRows
      .map((row) => asNonEmptyString(row.message_id))
      .filter((id): id is string => id !== null),
  );
  const conversationIds = participations.map((row) => row.conversation_id);

  const conversationRows: {
    id: string;
    kind: string;
    title: string | null;
    group_photo_path: string | null;
    created_at: string;
    last_message_at: string | null;
  }[] = [];

  for (let i = 0; i < conversationIds.length; i += IN_BATCH_SIZE) {
    const batch = conversationIds.slice(i, i + IN_BATCH_SIZE);
    const rows = await restSelect<{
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
        id: `in.(${batch.join(",")})`,
        select: "id,kind,title,group_photo_path,created_at,last_message_at",
      }),
    );
    conversationRows.push(...rows);
  }
  const conversationById = new Map(conversationRows.map((row) => [row.id, row]));

  const exportedConversations = participations.map((participation) => ({
    conversation: conversationById.get(participation.conversation_id) ?? { id: participation.conversation_id },
    participation,
  }));

  const exportedMessages: Record<string, unknown>[] = [];
  const exportedMlsMessages: MlsExportWire[] = [];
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
    thumbnail_path: string | null;
    waveform: number[] | null;
  }[] = [];
  const exportedPolls: {
    message_id: string;
    conversation_id: string;
    multiple: boolean;
    options: { id: string; position: number; text: string }[];
  }[] = [];

  for (const participation of participations) {
    exportedMlsMessages.push(...await fetchMlsExportMessages(config, userId, participation));
    const rawMessages = await fetchConversationMessagesKeyset(
      config,
      participation.conversation_id,
      participation.cleared_at,
    );
    const visibleMessages = rawMessages.filter((msg) => !hiddenMessageIds.has(String(msg.id)));
    const activeMessageIds: string[] = [];
    const pollMessageIds: string[] = [];

    for (const msg of visibleMessages) {
      const isDeleted = msg.deleted_at !== null && msg.deleted_at !== undefined;
      const messageId = String(msg.id);
      if (!isDeleted) {
        activeMessageIds.push(messageId);
        if (msg.kind === "poll") {
          pollMessageIds.push(messageId);
        }
      }
      exportedMessages.push({
        id: msg.id,
        conversation_id: msg.conversation_id,
        sender_id: msg.sender_id,
        kind: msg.kind,
        body: isDeleted ? null : msg.body,
        // Sealed content, exactly as the server stores it: openable only with the key this account
        // holds (ADR 0048 §2.9 — plaintext is not exportable from the server, ciphertext is).
        ciphertext: isDeleted ? null : msg.ciphertext,
        nonce: isDeleted ? null : msg.nonce,
        sender_key_id: isDeleted ? null : msg.sender_key_id,
        is_encrypted: msg.is_encrypted === true,
        reply_to_id: msg.reply_to_id,
        latitude: isDeleted ? null : msg.latitude,
        longitude: isDeleted ? null : msg.longitude,
        location_label: isDeleted ? null : msg.location_label,
        link_preview: isDeleted ? null : (msg.link_preview ?? null),
        created_at: msg.created_at,
        edited_at: msg.edited_at,
        deleted_at: msg.deleted_at,
      });
    }

    for (let i = 0; i < activeMessageIds.length; i += IN_BATCH_SIZE) {
      const batch = activeMessageIds.slice(i, i + IN_BATCH_SIZE);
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
        thumbnail_path: string | null;
        waveform: number[] | null;
      }>(
        config,
        "message_attachments",
        new URLSearchParams({
          message_id: `in.(${batch.join(",")})`,
          select: "message_id,position,storage_path,file_name,mime_type,size_bytes,width,height,duration_ms,thumbnail_path,waveform",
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

    for (let i = 0; i < pollMessageIds.length; i += IN_BATCH_SIZE) {
      const batch = pollMessageIds.slice(i, i + IN_BATCH_SIZE);
      const [polls, pollOptions] = await Promise.all([
        restSelect<{ message_id: string; multiple: boolean }>(
          config,
          "message_polls",
          new URLSearchParams({
            message_id: `in.(${batch.join(",")})`,
            select: "message_id,multiple",
          }),
        ),
        restSelect<{ id: string; message_id: string; position: number; text: string }>(
          config,
          "message_poll_options",
          new URLSearchParams({
            message_id: `in.(${batch.join(",")})`,
            select: "id,message_id,position,text",
            order: "message_id.asc,position.asc",
          }),
        ),
      ]);
      const optionsByMessageId = new Map<string, { id: string; position: number; text: string }[]>();
      for (const opt of pollOptions) {
        const list = optionsByMessageId.get(opt.message_id) ?? [];
        list.push({ id: opt.id, position: opt.position, text: opt.text });
        optionsByMessageId.set(opt.message_id, list);
      }
      for (const poll of polls) {
        exportedPolls.push({
          message_id: poll.message_id,
          conversation_id: participation.conversation_id,
          multiple: poll.multiple,
          options: optionsByMessageId.get(poll.message_id) ?? [],
        });
      }
    }
  }

  // Generate 24-hour signed URLs in batches per bucket so large media histories complete quickly.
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

  const stickerPaths = stickerItems.map((item) => item.storage_path);
  const chatMediaPaths = Array.from(
    new Set(
      exportedAttachments.flatMap((att) =>
        att.thumbnail_path ? [att.storage_path, att.thumbnail_path] : [att.storage_path]
      ),
    ),
  );

  const [signedStickerUrls, signedChatMediaUrls] = await Promise.all([
    createSignedStorageUrlsBatch(config, "sticker-library", stickerPaths, EXPORT_TTL_SECONDS),
    createSignedStorageUrlsBatch(config, "chat-media", chatMediaPaths, EXPORT_TTL_SECONDS),
  ]);

  for (const item of stickerItems) {
    mediaUrls.push({
      category: "sticker",
      bucket: "sticker-library",
      sticker_id: item.id,
      pack_id: item.pack_id,
      storage_path: item.storage_path,
      mime_type: item.mime_type,
      size_bytes: item.size_bytes,
      signed_url: signedStickerUrls.get(item.storage_path) ?? null,
      expires_at: expiresAt,
    });
  }

  for (const att of exportedAttachments) {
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
      signed_url: signedChatMediaUrls.get(att.storage_path) ?? null,
      thumbnail_signed_url: att.thumbnail_path
        ? (signedChatMediaUrls.get(att.thumbnail_path) ?? null)
        : null,
      expires_at: expiresAt,
    });
  }

  const manifest = {
    schema_version: 2,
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
      mls_wires: exportedMlsMessages.length,
      attachments: exportedAttachments.length,
      polls: exportedPolls.length,
      friendships: friendships.length,
      blocked_users: outgoingBlocks.length,
      sticker_packs: stickerPacks.length,
      stickers: stickerItems.length,
      // ADR 0038: the two device sections of profile.json. Neither holds a push token or a
      // session id, so the counts are safe to state in the manifest.
      registered_devices: deviceRows.length,
      signed_in_devices: deviceSessionRows.length,
      // ADR 0048 §2.9: the published E2EE device keys and the (sealed) key backup, if any.
      e2ee_device_keys: e2eeDeviceKeys.length,
      e2ee_key_backups: e2eeKeyBackups.length,
    },
    files: [
      "export_manifest.json",
      "profile.json",
      "social_graph.json",
      "conversations.json",
      "messages.json",
      "mls_messages.json",
      "stickers.json",
      "e2ee.json",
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
    "- profile.json: Your account identity, profile details, notification settings, presence " +
      "privacy settings, registered devices, and signed-in devices.",
    "- social_graph.json: Your friend connections, requests, and accounts you have blocked.",
    "- conversations.json: Direct and group conversations you participate in and your per-chat settings.",
    "- messages.json: Legacy visible message rows, attachments, polls, reactions, stars, and poll votes.",
    "- mls_messages.json: Post-join/clear MLS transport wires and public routing metadata only.",
    "  MLS ciphertext cannot be decrypted by this server or restored from this ZIP alone.",
    "- e2ee.json: Published legacy public keys and legacy password-sealed backups, NOT MLS keys.",
    "- stickers.json: Your custom sticker packs and sticker metadata.",
    "- media_urls.json: Time-limited (24-hour) signed URLs for avatar, stickers, and legacy chat media.",
    "  MLS attachment references and object keys are inside native-authenticated messages on your device;",
    "  this server archive cannot identify or decrypt them, so it provides no MLS media links.",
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
        presence_privacy: presenceRows[0] ?? null,
        registered_devices: deviceRows,
        signed_in_devices: deviceSessionRows,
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
        polls: exportedPolls,
        reactions,
        stars,
        poll_votes: pollVotes,
      }),
      modifiedAt: now,
    },
    {
      name: "mls_messages.json",
      content: prettyJson({
        note: "Opaque MLS wires in committed delivery order. Sender, roster and routing fields " +
          "are server claims, not a native-authenticated identity. The owner's native MLS vault " +
          "and OS keys are not exported or recoverable from this archive.",
        messages: exportedMlsMessages,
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
      name: "e2ee.json",
      content: prettyJson({
        note:
          "Legacy sealed messages in messages.json can be opened only with their device keys. " +
          "device_keys contains published public halves, and key_backups contains an optional " +
          "legacy password-sealed key bundle. Neither includes an MLS private key, SQLCipher " +
          "vault, native group state or recovery secret. MLS wires in mls_messages.json are " +
          "opaque; this server cannot decrypt them or restore native history from this ZIP alone.",
        device_keys: e2eeDeviceKeys,
        key_backups: e2eeKeyBackups,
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

async function fetchAllKeyset<T = Record<string, unknown>>(
  config: WorkerConfig,
  table: string,
  baseFilters: Record<string, string>,
  timestampColumn = "created_at",
  tieBreakerColumn = "id",
): Promise<T[]> {
  const results: T[] = [];
  let cursorTimestamp: string | null = null;
  let cursorTieBreaker: string | null = null;

  while (true) {
    const params = new URLSearchParams(baseFilters);
    if (cursorTimestamp && cursorTieBreaker) {
      params.set(
        "and",
        `(or(${timestampColumn}.gt.${cursorTimestamp},and(${timestampColumn}.eq.${cursorTimestamp},${tieBreakerColumn}.gt.${cursorTieBreaker})))`,
      );
    }
    params.set("order", `${timestampColumn}.asc,${tieBreakerColumn}.asc`);
    params.set("limit", `${PAGE_SIZE}`);

    const page = await restSelect<T>(config, table, params);
    results.push(...page);
    if (page.length < PAGE_SIZE) break;

    const last = page[page.length - 1] as Record<string, unknown>;
    cursorTimestamp = asNonEmptyString(last[timestampColumn]);
    cursorTieBreaker = asNonEmptyString(last[tieBreakerColumn]);
    if (!cursorTimestamp || !cursorTieBreaker) throw new Error(`Incomplete ${table} export cursor`);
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
        // ADR 0048 §2.9: a sealed message has no `body` — its content is the ciphertext, which is
        // the user's own data and the only copy of it the server holds. Exporting the row without
        // these columns used to hand back an empty message and attachments nobody could open.
        "id,conversation_id,sender_id,kind,body,ciphertext,nonce,sender_key_id,is_encrypted," +
        "latitude,longitude,location_label,link_preview,reply_to_id,created_at,edited_at,deleted_at",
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

async function fetchMlsExportMessages(
  config: WorkerConfig,
  userId: string,
  participation: ExportParticipationRow,
): Promise<MlsExportWire[]> {
  const floor = mlsExportBoundary(participation);
  const results: MlsExportWire[] = [];
  let after: number | null = null;
  while (true) {
    // This is a service-role-only SQL RPC, NOT a raw service-role SELECT. Each page rechecks
    // CURRENT membership, the post-join/clear boundary and committed wire order in PostgreSQL.
    const response = await fetch(`${config.supabaseUrl}/rest/v1/rpc/export_mls_application_messages`, {
      method: "POST",
      headers: {
        apikey: config.serviceRoleKey,
        Authorization: `Bearer ${config.serviceRoleKey}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({
        p_user_id: userId,
        p_conversation_id: participation.conversation_id,
        p_after_delivery_order: after,
        p_limit: PAGE_SIZE,
      }),
    });
    if (!response.ok) {
      // A revoked membership must fail the job, not silently export an unscoped raw feed.
      // Do not log response bodies here: a server error can echo a request or opaque wire.
      throw new Error(`MLS export RPC failed with ${response.status}`);
    }
    const page = validateMlsExportPage(
      await response.json(), participation.conversation_id, floor, after, PAGE_SIZE,
    );
    results.push(...page);
    if (page.length < PAGE_SIZE) return results;
    after = page[page.length - 1].delivery_order;
  }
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
    const body = await response.text();
    // A table this deployment expects but the database does not have yet: say which migration,
    // because a DSAR export that fails must fail with an instruction, not a bare status code.
    const missing = response.status === 404 || /42P01|PGRST205/.test(body);
    const hint = missing
      ? ` — table "${table}" does not exist yet: apply supabase/migrations before deploying ` +
          "this function (see supabase/README.md)"
      : "";
    throw new Error(`SELECT ${table} failed with ${response.status}${hint}: ${body}`);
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
    body: zipBytes as unknown as BodyInit,
  });
  if (!response.ok) {
    throw new Error(`Uploading export archive to dsar-exports/${storagePath} failed: ${response.status} ${await response.text()}`);
  }
}

async function createSignedStorageUrlsBatch(
  config: WorkerConfig,
  bucket: string,
  paths: string[],
  expiresInSeconds: number,
): Promise<Map<string, string>> {
  const signedMap = new Map<string, string>();
  const uniquePaths = Array.from(new Set(paths.filter((p) => p && p.trim().length > 0)));
  if (uniquePaths.length === 0) return signedMap;

  for (let i = 0; i < uniquePaths.length; i += IN_BATCH_SIZE) {
    const batch = uniquePaths.slice(i, i + IN_BATCH_SIZE);
    const url = `${config.supabaseUrl}/storage/v1/object/sign/${encodeURIComponent(bucket)}`;
    const response = await fetch(url, {
      method: "POST",
      headers: {
        apikey: config.serviceRoleKey,
        Authorization: `Bearer ${config.serviceRoleKey}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({
        expiresIn: expiresInSeconds,
        paths: batch,
      }),
    });

    if (response.ok) {
      const items = await response.json() as { path?: string; signedURL?: string }[];
      for (const item of items) {
        if (item.path && item.signedURL) {
          const fullUrl = item.signedURL.startsWith("http")
            ? item.signedURL
            : `${config.supabaseUrl}/storage/v1${item.signedURL}`;
          signedMap.set(item.path, fullUrl);
        }
      }
    } else {
      // Fallback to individual signing if batch signing is rejected for any item.
      const fallbackEntries = await Promise.all(
        batch.map(async (path) => [path, await createSignedStorageUrl(config, bucket, path, expiresInSeconds)] as const),
      );
      for (const [path, signedUrl] of fallbackEntries) {
        if (signedUrl) signedMap.set(path, signedUrl);
      }
    }
  }

  return signedMap;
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
