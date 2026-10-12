// Notification text. English only, like the app (PROJECT_RULES R-LANG-3/R-LANG-4): the server
// answers with the same language the UI speaks. Pure functions, so they are unit tested without a
// network or a database (`content_test.ts`).

export interface ProfileRow {
  id: string;
  username: string;
  display_name: string | null;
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
}

export interface ConversationRow {
  id: string;
  kind: string;
  title: string | null;
}

export interface NotificationContent {
  /** Shown as the bold first line: who wrote, or the group. */
  title: string;
  body: string;
  /** `metochat://chat/<id>`: what a tap opens (R-NAV-13). */
  deepLink: string;
  conversationId: string;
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

  const text = message.body?.trim() || message.location_label?.trim() || "";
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

/** A message of someone else: the group name and the sender above the preview, or the sender alone. */
export function messageNotification(options: {
  message: MessageRow;
  conversation: ConversationRow | null;
  sender: ProfileRow | null;
  previewEnabled: boolean;
}): NotificationContent | null {
  const preview = messagePreview(options.message, options.previewEnabled);
  if (preview === null) return null;

  const senderName = personName(options.sender, "Someone");
  const isGroup = options.conversation?.kind === "group";

  return {
    title: isGroup ? groupTitle(options.conversation) : senderName,
    body: isGroup ? `${senderName}: ${preview}` : preview,
    deepLink: `metochat://chat/${options.message.conversation_id}`,
    conversationId: options.message.conversation_id,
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
