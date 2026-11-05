// Copyright MetoChat contributors.
// Notification text. English only, like the app (PROJECT_RULES R-LANG-3/R-LANG-4): the server
// answers with the same language the UI speaks. Pure functions, so they are unit tested without a
// network or a database (`content_test.ts`).

export interface ProfileRow {
  id: string;
  username: string;
  display_name: string | null;
  /** Public URL of the profile photo (the `avatars` bucket is public), when there is one. */
  avatar_url?: string | null;
}

export interface MessageRow {
  id: string;
  conversation_id: string;
  sender_id: string;
  kind: string;
  body: string | null;
  location_label: string | null;
  created_at: string;
  deleted_at: string | null;
  /**
   * An E2EE row (ADR 0048): the content is ciphertext, and so are the files it points at. Nothing
   * of it is readable here — not the body, and not the images below.
   */
  is_encrypted?: boolean | null;
  /** Opaque fields copied to a size-bounded iOS push, never interpreted by the server. */
  client_id?: string | null;
  ciphertext?: string | null;
  nonce?: string | null;
  sender_key_id?: string | null;
  signature?: string | null;
  group_epoch?: number | null;
}

export interface ConversationRow {
  id: string;
  kind: string;
  title: string | null;
  /** Object path of the group photo in the private `chat-media` bucket, when the group has one. */
  group_photo_path?: string | null;
}

/** The first file of a message (`message_attachments`, position 0). */
export interface AttachmentRow {
  message_id: string;
  position: number;
  storage_path: string;
  mime_type: string;
  /** Poster frame of a video, an image in the same folder. */
  thumbnail_path?: string | null;
}

/** An image the app may show inside the notification: an object of the private `chat-media` bucket. */
export interface NotificationAttachment {
  path: string;
  mimeType: string;
}

export interface NotificationContent {
  /** Shown as the bold first line: who wrote, or the group. */
  title: string;
  body: string;
  /** `metochat://chat/<id>`: what a tap opens (R-NAV-13). */
  deepLink: string;
  conversationId: string;
}

/**
 * A message notification in parts, for apps that draw a conversation themselves (Android's
 * messaging style, ADR 0023): the sender and the preview separately, the kind of chat, and the
 * image the message carries. `title` and `body` stay what an older app shows.
 */
export interface MessageNotificationContent extends NotificationContent {
  senderName: string;
  /** What the message says — or what kind of message it is, while previews are off. */
  preview: string;
  isGroup: boolean;
  /** The group's name; `null` for a direct chat. */
  conversationTitle: string | null;
  /** The photo, the video poster or the uploaded sticker of the message; `null` while previews are off. */
  attachment: NotificationAttachment | null;
  /** The id of a sticker shipped with the app; `null` while previews are off. */
  bundledStickerId: string | null;
}

const MAX_PREVIEW_LENGTH = 140;

/** Name shown for a person: the display name when set, otherwise the handle. */
export function personName(profile: ProfileRow | null, fallback: string): string {
  const displayName = profile?.display_name?.trim();
  if (displayName) return displayName;
  const username = profile?.username?.trim();
  return username && username.length > 0 ? username : fallback;
}

export function groupTitle(conversation: ConversationRow | null): string {
  const title = conversation?.title?.trim();
  return title && title.length > 0 ? title : "Group chat";
}

export function truncate(text: string, maxLength: number = MAX_PREVIEW_LENGTH): string {
  const collapsed = text.replace(/\s+/g, " ").trim();
  return collapsed.length <= maxLength ? collapsed : `${collapsed.slice(0, maxLength - 1).trimEnd()}…`;
}

/**
 * The body of a message notification, or `null` when this message must not notify at all
 * (deleted and membership events).
 *
 * @param previewEnabled the user's "show message text" switch; with previews off the body only ever
 *   says what kind of message arrived.
 */
export function messagePreview(message: MessageRow, previewEnabled: boolean): string | null {
  if (message.deleted_at) return null;
  // Membership events are answered by their own notification (`group_member_added`).
  if (message.kind === "system") return null;

  // An encrypted row can only be opened on a verified device. Even if a damaged or privileged
  // row also carries plaintext columns, never move them into an APNs/FCM preview.
  const text = message.is_encrypted || message.kind === "sticker"
    ? ""
    : message.body?.trim() || message.location_label?.trim() || "";
  if (previewEnabled && text.length > 0) return truncate(text);

  switch (message.kind) {
    case "image":
      return "Photo";
    case "multi_image":
      return "Photos";
    case "video":
      return "Video";
    case "audio":
      return "Voice message";
    case "audio_file":
      return "Audio file";
    case "document":
      return "Document";
    case "location":
      return "Location";
    case "sticker":
      return "Sticker";
    case "poll":
      return "Poll";
    default:
      return "New message";
  }
}

/**
 * The image a notification may show for a message: the photo (the first of an album), the poster
 * frame of a video, or the uploaded sticker. Nothing while previews are off — a user who hides the
 * text of a message hides its picture too — and nothing for kinds without a picture.
 */
export function notificationAttachment(
  message: MessageRow,
  attachment: AttachmentRow | null,
  previewEnabled: boolean,
): NotificationAttachment | null {
  if (!previewEnabled || !attachment || attachment.message_id !== message.id) return null;
  // A sealed message's "photo" is AES-GCM ciphertext: the panel would draw garbage, and fetching
  // it into the notification cache would copy a file this device cannot read anyway. An E2EE
  // message therefore never names one — its files are opened only from inside the app, with the
  // key that travels in the sealed content (ADR 0048 §2.6).
  if (message.is_encrypted) return null;
  switch (message.kind) {
    case "image":
    case "multi_image":
    case "sticker":
      return attachment.mime_type.startsWith("image/")
        ? { path: attachment.storage_path, mimeType: attachment.mime_type }
        : null;
    case "video":
      return attachment.thumbnail_path ? { path: attachment.thumbnail_path, mimeType: "image/jpeg" } : null;
    default:
      return null;
  }
}

/** The id of a bundled sticker message (its body), while previews are on. */
export function bundledStickerId(
  message: MessageRow,
  attachment: AttachmentRow | null,
  previewEnabled: boolean,
): string | null {
  if (!previewEnabled || message.is_encrypted || message.kind !== "sticker" || attachment) return null;
  const id = message.body?.trim() ?? "";
  return /^[a-z0-9_-]{1,64}$/.test(id) ? id : null;
}

/** A message of someone else: the group name and the sender above the preview, or the sender alone. */
export function messageNotification(options: {
  message: MessageRow;
  conversation: ConversationRow | null;
  sender: ProfileRow | null;
  previewEnabled: boolean;
  attachment?: AttachmentRow | null;
}): MessageNotificationContent | null {
  const preview = messagePreview(options.message, options.previewEnabled);
  if (preview === null) return null;

  const senderName = personName(options.sender, "Someone");
  const isGroup = options.conversation?.kind === "group";
  const attachment = options.attachment ?? null;

  return {
    title: isGroup ? groupTitle(options.conversation) : senderName,
    body: isGroup ? `${senderName}: ${preview}` : preview,
    deepLink: `metochat://chat/${options.message.conversation_id}`,
    conversationId: options.message.conversation_id,
    senderName,
    preview,
    isGroup,
    conversationTitle: isGroup ? groupTitle(options.conversation) : null,
    attachment: notificationAttachment(options.message, attachment, options.previewEnabled),
    bundledStickerId: bundledStickerId(options.message, attachment, options.previewEnabled),
  };
}

/**
 * A message that calls this recipient by name (ADR 0040).
 *
 * A mention is addressed to one person, so its wording names them rather than the chat: the title
 * is the group's name (it is always a group), and the body says who called and, while previews are
 * on, what they said. The mention rows are the only source of this notification: a message that
 * merely contains an `@` belongs to `messageNotification`.
 */
export function mentionNotification(options: {
  message: MessageRow;
  conversation: ConversationRow | null;
  sender: ProfileRow | null;
  previewEnabled: boolean;
  attachment?: AttachmentRow | null;
}): MessageNotificationContent | null {
  const preview = messagePreview(options.message, options.previewEnabled);
  if (preview === null) return null;

  const senderName = personName(options.sender, "Someone");
  const title = groupTitle(options.conversation);
  const called = `${senderName} mentioned you`;
  const attachment = options.attachment ?? null;

  return {
    title,
    body: options.previewEnabled ? `${called}: ${preview}` : called,
    deepLink: `metochat://chat/${options.message.conversation_id}`,
    conversationId: options.message.conversation_id,
    senderName,
    preview,
    isGroup: true,
    conversationTitle: title,
    attachment: notificationAttachment(options.message, attachment, options.previewEnabled),
    bundledStickerId: bundledStickerId(options.message, attachment, options.previewEnabled),
  };
}

export function friendRequestNotification(requester: ProfileRow | null): NotificationContent {
  return {
    title: personName(requester, "Someone"),
    body: "Sent you a friend request",
    deepLink: "metochat://friend-requests",
    conversationId: "",
  };
}

export function groupMemberAddedNotification(options: {
  conversation: ConversationRow | null;
  actor: ProfileRow | null;
}): NotificationContent {
  const actorName = options.actor ? personName(options.actor, "") : "";
  return {
    title: groupTitle(options.conversation),
    body: actorName.length > 0 ? `${actorName} added you to the group` : "You were added to the group",
    deepLink: `metochat://chat/${options.conversation?.id ?? ""}`,
    conversationId: options.conversation?.id ?? "",
  };
}
