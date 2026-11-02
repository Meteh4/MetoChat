// Copyright MetoChat contributors.
// send-push: the only place that decides whether a notification leaves the server (ADR 0013).
//
// The database triggers (`20261016120000_notifications.sql`, `20261023120000_read_receipt_push.sql`)
// forward identifiers through pg_net:
//   { "type": "message",            "conversation_id": …, "message_id": …, "sender_id": … }
//     (the function turns a message that mentions a recipient into a `mention` push, ADR 0040)
//   { "type": "mls_message",        "conversation_id": …, "message_id": … }
//     (an opaque, verified-on-device MLS wire: no content is forwarded to a push provider)
//   { "type": "friend_request",     "friendship_id": …, "requester_id": …, "addressee_id": … }
//   { "type": "group_member_added", "conversation_id": …, "member_id": …, "actor_id": … }
//   { "type": "conversation_read",  "conversation_id": …, "user_id": …,
//     "protocol": "mls", "read_delivery_order": … } (MLS only; legacy omits both)
//
// Everything else — participants, mutes, preferences, devices, wording, badge, provider payload —
// is resolved here with the service role. Delivery is best effort: one failing device never stops
// the others, and the function always answers 200 for a well-formed event so pg_net does not retry
// a notification that no longer makes sense.

import { readConfig, type PushConfig } from "../_shared/config.ts";
import { RestClient, inFilter } from "../_shared/rest.ts";
import {
  friendRequestNotification,
  groupMemberAddedNotification,
  mentionNotification,
  messageNotification,
  type AttachmentRow,
  type ConversationRow,
  type MessageRow,
  type ProfileRow,
} from "../_shared/content.ts";
import { sendToInstallation } from "../_shared/fcm.ts";
import { sendToDevice } from "../_shared/apns.ts";
import { conversationReadData } from "./read.ts";
import type { PushNotification, PushResult } from "../_shared/push.ts";
import {
  bindMlsRecipientData,
  eligibleMlsRecipients,
  ignoreLegacyChatPushEvent,
  isSilentMlsAction,
  mlsNotification,
  type MlsParticipantRow,
  type MlsPreferenceRow,
  type MlsPushRow,
} from "./mls.ts";

/** Notifications about older messages only annoy: the app already showed them when it was opened. */
const MAX_MESSAGE_AGE_MS = 10 * 60 * 1000;

/** A device nobody refreshed for this long is treated as gone (app uninstalled, account abandoned). */
const MAX_DEVICE_AGE_MS = 180 * 24 * 60 * 60 * 1000;

interface DeviceRow {
  id: string;
  user_id: string;
  platform: string;
  token: string;
  updated_at: string;
}

interface ParticipantRow {
  user_id: string;
  muted_until: string | null;
}

/** One row of `message_mentions`: who a message calls by name (ADR 0040). */
interface MentionRow {
  message_id: string;
  user_id: string;
}

interface Recipient {
  userId: string;
  devices: DeviceRow[];
}

Deno.serve(async (request: Request): Promise<Response> => {
  if (request.method !== "POST") return json({ error: "Method not allowed" }, 405);

  let config: PushConfig;
  try {
    config = readConfig();
  } catch {
    console.error("The push function is not configured");
    return json({ error: "Not configured" }, 500);
  }

  // The trigger authenticates with a shared secret; the function is deployed with `verify_jwt = false`
  // because pg_net has no user session to send.
  if (!config.webhookSecret || request.headers.get("x-metochat-push-secret") !== config.webhookSecret) {
    return json({ error: "Unauthorized" }, 401);
  }

  let event: Record<string, unknown>;
  try {
    event = await request.json() as Record<string, unknown>;
  } catch {
    return json({ error: "Invalid JSON" }, 400);
  }

  // A queued old pg_net job or a service-role caller must not fetch a legacy message/group
  // title into memory or publish it to FCM/APNs. MLS pushes stay generic and order-bound.
  if (ignoreLegacyChatPushEvent(event)) return json({ ignored: "legacy_content_disabled" });

  const rest = new RestClient(config);
  try {
    switch (event.type) {
      case "message":
        return json(await handleMessage(config, rest, event));
      case "mls_message":
        return json(await handleMlsMessage(config, rest, event));
      case "friend_request":
        return json(await handleFriendRequest(config, rest, event));
      case "group_member_added":
        return json(await handleGroupMemberAdded(config, rest, event));
      case "conversation_read":
        return json(await handleConversationRead(config, rest, event));
      default:
        // An event body can include user-supplied fields; never dump it into Edge logs.
        console.warn("Ignoring unknown push event type");
        return json({ ignored: "unknown_type" });
    }
  } catch {
    // Do not echo an untrusted event or downstream HTTP response to logs or pg_net; they may
    // contain a message body, URL or bearer token. A 200 avoids retrying a stale notification.
    console.error("Handling push event failed");
    return json({ failed: "internal_error" });
  }
});

/** A new message: everyone else in the conversation, except its sender. */
async function handleMessage(
  config: PushConfig,
  rest: RestClient,
  event: Record<string, unknown>,
): Promise<Record<string, unknown>> {
  const conversationId = asText(event.conversation_id);
  const messageId = asText(event.message_id);
  if (!conversationId || !messageId) return { ignored: "missing_ids" };

  const messages = await rest.select<MessageRow>("messages", {
    id: `eq.${messageId}`,
    select: "id,conversation_id,sender_id,kind,body,location_label,created_at,deleted_at,is_encrypted",
    limit: "1",
  });
  const message = messages[0];
  if (!message) return { ignored: "message_gone" };
  if (Date.now() - Date.parse(message.created_at) > MAX_MESSAGE_AGE_MS) return { ignored: "message_too_old" };

  const conversations = await rest.select<ConversationRow>("conversations", {
    id: `eq.${conversationId}`,
    select: "id,kind,title,group_photo_path",
    limit: "1",
  });
  const conversation = conversations[0] ?? null;
  const isGroup = conversation?.kind === "group";

  const participants = await rest.select<ParticipantRow>("conversation_participants", {
    conversation_id: `eq.${conversationId}`,
    select: "user_id,muted_until",
  });
  // Everyone but the sender is a candidate; who actually receives what is decided below.
  const others = participants.filter((participant) => participant.user_id !== message.sender_id);
  if (others.length === 0) return { delivered: 0, reason: "nobody_to_notify" };

  const recipientIds = others.map((participant) => participant.user_id);
  const [senders, preferences, mentions, devices, attachment] = await Promise.all([
    rest.select<ProfileRow>("profiles", {
      id: `eq.${message.sender_id}`,
      select: "id,username,display_name,avatar_url",
      limit: "1",
    }),
    rest.select<{
      user_id: string;
      messages_enabled: boolean;
      groups_enabled: boolean;
      preview_enabled: boolean;
      mentions_enabled: boolean;
    }>("notification_preferences", {
      user_id: inFilter(recipientIds),
      select: "user_id,messages_enabled,groups_enabled,preview_enabled,mentions_enabled",
    }),
    // A mention is stored beside the message (ADR 0040); only these rows make one.
    rest.select<MentionRow>("message_mentions", {
      message_id: `eq.${message.id}`,
      select: "message_id,user_id",
    }),
    loadDevices(rest, recipientIds),
    loadFirstAttachment(rest, message),
  ]);
  const sender = senders[0] ?? null;

  const allowedBySwitch = new Map(
    preferences.map((row) => [row.user_id, isGroup ? row.groups_enabled : row.messages_enabled]),
  );
  const previewAllowed = new Map(preferences.map((row) => [row.user_id, row.preview_enabled]));
  const mentionsAllowed = new Map(preferences.map((row) => [row.user_id, row.mentions_enabled]));
  const mentionedIds = new Set(mentions.map((row) => row.user_id));

  /**
   * A mention of this recipient that their own switch still allows. A missing preferences row
   * means "everything on", like the other switches.
   */
  const isMentioned = (participant: ParticipantRow): boolean =>
    mentionedIds.has(participant.user_id) && (mentionsAllowed.get(participant.user_id) ?? true);

  const now = Date.now();
  // A mention is a call by name: it overrides the conversation's mute and the group switch, which
  // are about chatter, not about being called out. Everything else follows those two.
  const receiving = others.filter((participant) => {
    if (isMentioned(participant)) return true;
    if (isMuted(participant.muted_until, now)) return false;
    return allowedBySwitch.get(participant.user_id) ?? true;
  });
  if (receiving.length === 0) return { delivered: 0, reason: "disabled_by_preference" };

  const delivery = await Promise.all(receiving.map(async (participant) => {
    const mentioned = isMentioned(participant);
    const content = mentioned
      ? mentionNotification({
        message,
        conversation,
        sender,
        previewEnabled: previewAllowed.get(participant.user_id) ?? true,
        attachment,
      })
      : messageNotification({
        message,
        conversation,
        sender,
        previewEnabled: previewAllowed.get(participant.user_id) ?? true,
        attachment,
      });
    if (!content) return 0;
    return await deliver(config, rest, participant.user_id, devices, {
      title: content.title,
      body: content.body,
      // The parts an app needs to draw the conversation itself (Android, ADR 0023); `title` and
      // `body` stay for older apps. Empty values are left out: FCM data is text only.
      data: withoutEmpty({
        // `mention` is what puts the notification on its own Android channel (ADR 0040).
        type: mentioned ? "mention" : "message",
        conversation_id: content.conversationId,
        message_id: message.id,
        sender_id: message.sender_id,
        deep_link: content.deepLink,
        sent_at: `${Date.parse(message.created_at)}`,
        conversation_kind: content.isGroup ? "group" : "direct",
        conversation_title: content.conversationTitle ?? "",
        conversation_photo_path: conversation?.group_photo_path ?? "",
        sender_name: content.senderName,
        sender_avatar_url: sender?.avatar_url ?? "",
        message_kind: message.kind,
        preview: content.preview,
        attachment_path: content.attachment?.path ?? "",
        attachment_mime: content.attachment?.mimeType ?? "",
        sticker_id: content.bundledStickerId ?? "",
      }),
      collapseKey: `conversation:${content.conversationId}`,
    });
  }));

  return { delivered: delivery.reduce((total, count) => total + count, 0) };
}

/**
 * A committed MLS wire wakes the other participants without making the server guess its
 * message type or contents. Check the stored row and its delivery-order join boundary again:
 * pg_net may deliver the trigger long after membership or preferences changed. All provider
 * payloads are identical, ciphertext-free and generic even when previews are enabled.
 */
async function handleMlsMessage(
  config: PushConfig,
  rest: RestClient,
  event: Record<string, unknown>,
): Promise<Record<string, unknown>> {
  const conversationId = asText(event.conversation_id);
  const messageId = asText(event.message_id);
  if (!conversationId || !messageId) return { ignored: "missing_ids" };
  const messages = await rest.select<MlsPushRow>("mls_application_messages", {
    id: `eq.${messageId}`,
    select: "id,conversation_id,sender_id,client_id,created_at,delivery_order",
    limit: "1",
  });
  const message = messages[0];
  if (!message || message.conversation_id !== conversationId) {
    return { ignored: "message_gone" };
  }
  // Recheck the persisted client ID, not a hint in the untrusted webhook. No preference,
  // participant, device or provider lookup is made for an action/replayed pg_net event.
  if (typeof message.client_id !== "string") return { ignored: "invalid_mls_client_id" };
  if (isSilentMlsAction(message.client_id)) return { ignored: "silent_action" };
  const sentAt = Date.parse(message.created_at);
  if (!Number.isFinite(sentAt) || Date.now() - sentAt > MAX_MESSAGE_AGE_MS) {
    return { ignored: "message_too_old" };
  }
  const [conversations, participants] = await Promise.all([
    rest.select<{ kind: string }>("conversations", {
      id: `eq.${conversationId}`,
      select: "kind",
      limit: "1",
    }),
    rest.select<MlsParticipantRow>("conversation_participants", {
      conversation_id: `eq.${conversationId}`,
      select: "user_id,muted_until,mls_join_delivery_order,mls_read_delivery_order,mls_clear_delivery_order",
    }),
  ]);
  if (
    conversations[0]?.kind !== "direct" && conversations[0]?.kind !== "group"
  ) {
    return { ignored: "conversation_gone" };
  }
  const isGroup = conversations[0].kind === "group";
  const candidates = eligibleMlsRecipients(
    message,
    participants,
    [],
    isGroup,
    Date.now(),
  );
  if (candidates.length === 0) {
    return { delivered: 0, reason: "nobody_to_notify" };
  }
  const preferences = await rest.select<MlsPreferenceRow>(
    "notification_preferences",
    {
      user_id: inFilter(candidates),
      select: "user_id,messages_enabled,groups_enabled",
    },
  );
  const recipients = eligibleMlsRecipients(
    message,
    participants,
    preferences,
    isGroup,
    Date.now(),
  );
  if (recipients.length === 0) {
    return { delivered: 0, reason: "disabled_by_preference" };
  }
  const devices = await loadDevices(rest, recipients);
  const notification = mlsNotification(message, isGroup);
  const delivered = await Promise.all(
    recipients.map((userId) =>
      deliver(config, rest, userId, devices, notification)
    ),
  );
  return { delivered: delivered.reduce((total, count) => total + count, 0) };
}

/**
 * The first file of a message, for the kinds whose notification can show a picture. Other kinds
 * skip the query; a failure only costs the picture, never the notification.
 */
async function loadFirstAttachment(rest: RestClient, message: MessageRow): Promise<AttachmentRow | null> {
  // A sealed message has no picture to show (ADR 0048 §2.6): its files are ciphertext, so the row
  // is not even read — one query less, and no path that an app could try to fetch unkeyed.
  if (message.is_encrypted) return null;
  if (!["image", "multi_image", "video", "sticker"].includes(message.kind)) return null;
  try {
    const attachments = await rest.select<AttachmentRow>("message_attachments", {
      message_id: `eq.${message.id}`,
      position: "eq.0",
      select: "message_id,position,storage_path,mime_type,thumbnail_path",
      limit: "1",
    });
    return attachments[0] ?? null;
  } catch {
    console.warn("Reading a legacy attachment failed");
    return null;
  }
}

/**
 * A conversation read on one device: the reader's other devices drop its notifications (and iOS
 * lowers the badge). Silent, so nothing is checked but the devices — a dismissal is always welcome.
 */
async function handleConversationRead(
  config: PushConfig,
  rest: RestClient,
  event: Record<string, unknown>,
): Promise<Record<string, unknown>> {
  const conversationId = asText(event.conversation_id);
  const userId = asText(event.user_id);
  if (!conversationId || !userId) return { ignored: "missing_ids" };
  const data = conversationReadData(conversationId, event);
  if (!data) return { ignored: "invalid_read_boundary" };

  const devices = await loadDevices(rest, [userId]);
  if (devices.length === 0) return { delivered: 0, reason: "no_devices" };

  const delivered = await deliver(config, rest, userId, devices, {
    title: "",
    body: "",
    data,
    collapseKey: `read:${conversationId}`,
    silent: true,
  });
  return { delivered };
}

async function handleFriendRequest(
  config: PushConfig,
  rest: RestClient,
  event: Record<string, unknown>,
): Promise<Record<string, unknown>> {
  const friendshipId = asText(event.friendship_id);
  if (!friendshipId) return { ignored: "missing_ids" };

  const friendships = await rest.select<{
    id: string;
    requester_id: string;
    addressee_id: string;
    status: string;
    created_at: string;
  }>("friendships", {
    id: `eq.${friendshipId}`,
    select: "id,requester_id,addressee_id,status,created_at",
    limit: "1",
  });
  const friendship = friendships[0];
  // Answered (or withdrawn) while the notification was on its way.
  if (!friendship || friendship.status !== "pending") return { ignored: "not_pending" };
  if (Date.now() - Date.parse(friendship.created_at) > MAX_MESSAGE_AGE_MS) return { ignored: "request_too_old" };

  const preferences = await rest.select<{ friend_requests_enabled: boolean; preview_enabled: boolean }>(
    "notification_preferences",
    {
      user_id: `eq.${friendship.addressee_id}`,
      select: "friend_requests_enabled,preview_enabled",
    },
  );
  if (preferences[0] && !preferences[0].friend_requests_enabled) {
    return { delivered: 0, reason: "disabled_by_preference" };
  }

  const [requesters, devices] = await Promise.all([
    rest.select<ProfileRow>("profiles", {
      id: `eq.${friendship.requester_id}`,
      select: "id,username,display_name,avatar_url",
      limit: "1",
    }),
    loadDevices(rest, [friendship.addressee_id]),
  ]);

  const requester = requesters[0] ?? null;
  const content = friendRequestNotification(requester);
  const delivered = await deliver(config, rest, friendship.addressee_id, devices, {
    title: content.title,
    body: content.body,
    data: withoutEmpty({
      type: "friend_request",
      friendship_id: friendship.id,
      sender_id: friendship.requester_id,
      sender_name: content.title,
      sender_avatar_url: requester?.avatar_url ?? "",
      deep_link: content.deepLink,
    }),
    collapseKey: "friend-requests",
  });
  return { delivered };
}

async function handleGroupMemberAdded(
  config: PushConfig,
  rest: RestClient,
  event: Record<string, unknown>,
): Promise<Record<string, unknown>> {
  const conversationId = asText(event.conversation_id);
  const memberId = asText(event.member_id);
  const actorId = asText(event.actor_id);
  if (!conversationId || !memberId) return { ignored: "missing_ids" };
  // Nobody is told about joining a group they created themselves.
  if (actorId === memberId) return { ignored: "self" };

  const participants = await rest.select<ParticipantRow>("conversation_participants", {
    conversation_id: `eq.${conversationId}`,
    user_id: `eq.${memberId}`,
    select: "user_id,muted_until",
  });
  const participant = participants[0];
  if (!participant) return { ignored: "not_a_member" };
  if (isMuted(participant.muted_until, Date.now())) return { delivered: 0, reason: "muted" };

  const preferences = await rest.select<{ groups_enabled: boolean }>("notification_preferences", {
    user_id: `eq.${memberId}`,
    select: "groups_enabled",
  });
  if (preferences[0] && !preferences[0].groups_enabled) {
    return { delivered: 0, reason: "disabled_by_preference" };
  }

  const [conversations, actors, devices] = await Promise.all([
    rest.select<ConversationRow>("conversations", {
      id: `eq.${conversationId}`,
      select: "id,kind,title,group_photo_path",
      limit: "1",
    }),
    actorId
      ? rest.select<ProfileRow>("profiles", { id: `eq.${actorId}`, select: "id,username,display_name", limit: "1" })
      : Promise.resolve([] as ProfileRow[]),
    loadDevices(rest, [memberId]),
  ]);

  const conversation = conversations[0] ?? null;
  if (conversation?.kind !== "group") return { ignored: "not_a_group" };

  const content = groupMemberAddedNotification({ conversation, actor: actors[0] ?? null });
  const delivered = await deliver(config, rest, memberId, devices, {
    title: content.title,
    body: content.body,
    data: withoutEmpty({
      type: "group_member_added",
      conversation_id: content.conversationId,
      sender_id: actorId ?? "",
      conversation_kind: "group",
      conversation_title: content.title,
      conversation_photo_path: conversation.group_photo_path ?? "",
      deep_link: content.deepLink,
    }),
    collapseKey: `conversation:${content.conversationId}`,
  });
  return { delivered };
}

/** Sends the notification to every device of one account and retires the ones the provider rejects. */
async function deliver(
  config: PushConfig,
  rest: RestClient,
  userId: string,
  devices: DeviceRow[],
  notification: Omit<PushNotification, "badge">,
): Promise<number> {
  const targets = devices.filter((device) => device.user_id === userId);
  if (targets.length === 0) return 0;

  const badge = await unreadBadge(rest, userId);
  const results = await Promise.all(targets.map(async (device) => {
    // A push can outlive a sign-out or an installation's reassignment to another account. Bind
    // MLS routing/read cursors to the actual service-role recipient, not to a user ID supplied by
    // the incoming message event; Android drops MLS pushes for a different local owner.
    const data = bindMlsRecipientData(notification.data, device.user_id);
    const payload: PushNotification = { ...notification, data, badge };
    try {
      const result: PushResult = device.platform === "ios"
        ? await sendWithApns(config, device, payload)
        : await sendWithFcm(config, device, payload);
      return { device, result };
    } catch {
      // One unreachable device must not cancel the other devices of this account. Provider
      // errors may echo a token or notification body, so neither the error nor the ID is logged.
      console.error("Sending a push to a device failed");
      return { device, result: "failed" as PushResult };
    }
  }));

  await Promise.all(results.filter(({ result }) => result === "invalid").map(async ({ device }) => {
    await rest.delete("device_tokens", { id: `eq.${device.id}` }).catch(() =>
      console.error("Removing a retired push device failed")
    );
  }));

  return results.filter(({ result }) => result === "sent").length;
}

async function sendWithFcm(
  config: PushConfig,
  device: DeviceRow,
  notification: PushNotification,
): Promise<PushResult> {
  if (!config.fcm) {
    warnMissingProvider("FCM", "FCM_SERVICE_ACCOUNT");
    return "failed";
  }
  return await sendToInstallation(config.fcm, device.token, notification);
}

async function sendWithApns(
  config: PushConfig,
  device: DeviceRow,
  notification: PushNotification,
): Promise<PushResult> {
  if (!config.apns) {
    warnMissingProvider("APNs", "APNS_KEY_P8, APNS_KEY_ID, APNS_TEAM_ID and APNS_BUNDLE_ID");
    return "failed";
  }
  return await sendToDevice(config.apns, device.token, notification);
}

/**
 * Providers whose secrets are not set are skipped (a project may use one platform only). Saying so
 * exactly once per instance keeps an unconfigured platform from looking like a broken one: without
 * this, its devices would simply receive nothing, with no trace in the log.
 */
const warnedProviders = new Set<string>();

function warnMissingProvider(provider: string, secrets: string): void {
  if (warnedProviders.has(provider)) return;
  warnedProviders.add(provider);
  console.warn(`The ${provider} secrets are not set (${secrets}); its devices receive nothing.`);
}

async function loadDevices(rest: RestClient, userIds: string[]): Promise<DeviceRow[]> {
  if (userIds.length === 0) return [];
  const devices = await rest.select<DeviceRow>("device_tokens", {
    user_id: inFilter(userIds),
    select: "id,user_id,platform,token,updated_at",
  });
  // Skip (and forget) installations that stopped refreshing, plus platforms without a push channel.
  const fresh = devices.filter((device) =>
    device.platform !== "desktop" && Date.now() - Date.parse(device.updated_at) <= MAX_DEVICE_AGE_MS
  );
  const stale = devices.filter((device) => !fresh.includes(device));
  await Promise.all(stale.map(async (device) => {
    await rest.delete("device_tokens", { id: `eq.${device.id}` }).catch(() =>
      console.error("Removing a stale push device failed")
    );
  }));
  return fresh;
}

/** Unread messages of one account, for the app icon badge (capped; `0` clears the badge). */
async function unreadBadge(rest: RestClient, userId: string): Promise<number> {
  try {
    const badge = await rest.rpc<number | null>("get_unread_message_count", { p_user_id: userId });
    return typeof badge === "number" ? badge : 0;
  } catch {
    console.warn("Reading the badge count failed");
    return 0;
  }
}

function isMuted(mutedUntil: string | null, now: number): boolean {
  return mutedUntil !== null && Date.parse(mutedUntil) > now;
}

function asText(value: unknown): string | null {
  return typeof value === "string" && value.length > 0 ? value : null;
}

/** FCM data is a map of strings: an absent value is left out rather than sent as an empty string. */
function withoutEmpty(data: Record<string, string>): Record<string, string> {
  return Object.fromEntries(Object.entries(data).filter(([, value]) => value.length > 0));
}

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
}
