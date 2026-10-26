// Copyright MetoChat contributors.
// `deno test supabase/functions` — pure text building of the notifications, no network involved.

import { assertEquals, assertNull } from "jsr:@std/assert@1.0.6";
import {
  friendRequestNotification,
  groupMemberAddedNotification,
  mentionNotification,
  messageNotification,
  messagePreview,
  truncate,
  type AttachmentRow,
  type ConversationRow,
  type MessageRow,
  type ProfileRow,
} from "./content.ts";

const ada: ProfileRow = { id: "user-ada", username: "ada", display_name: "Ada Lovelace" };
const grace: ProfileRow = { id: "user-grace", username: "grace", display_name: null };
const direct: ConversationRow = { id: "conversation-1", kind: "direct", title: null };
const group: ConversationRow = { id: "conversation-2", kind: "group", title: "Trip" };

function message(overrides: Partial<MessageRow> = {}): MessageRow {
  return {
    id: "message-1",
    conversation_id: direct.id,
    sender_id: grace.id,
    kind: "text",
    body: "Hello there",
    location_label: null,
    created_at: new Date().toISOString(),
    deleted_at: null,
    is_encrypted: false,
    ...overrides,
  };
}

function attachment(path: string, mimeType: string): AttachmentRow {
  return { message_id: "message-1", position: 0, storage_path: path, mime_type: mimeType };
}

Deno.test("a direct message shows the sender and the text", () => {
  const content = messageNotification({ message: message(), conversation: direct, sender: ada, previewEnabled: true });
  assertEquals(content?.title, "Ada Lovelace");
  assertEquals(content?.body, "Hello there");
  assertEquals(content?.deepLink, "metochat://chat/conversation-1");
});

Deno.test("a group message puts the sender in front of the preview", () => {
  const content = messageNotification({
    message: message({ conversation_id: group.id }),
    conversation: group,
    sender: ada,
    previewEnabled: true,
  });
  assertEquals(content?.title, "Trip");
  assertEquals(content?.body, "Ada Lovelace: Hello there");
});

Deno.test("a group without a title still has a name", () => {
  const content = messageNotification({
    message: message({ conversation_id: group.id }),
    conversation: { ...group, title: null },
    sender: grace,
    previewEnabled: true,
  });
  assertEquals(content?.title, "Group chat");
  assertEquals(content?.body, "grace: Hello there");
});

Deno.test("previews off keeps the kind of message, never its text", () => {
  assertEquals(messagePreview(message(), false), "New message");
  assertEquals(messagePreview(message({ kind: "image", body: null }), false), "Photo");
  assertEquals(messagePreview(message({ kind: "audio", body: null }), false), "Voice message");
  assertEquals(messagePreview(message({ kind: "location", body: null, location_label: "Central Park" }), false), "Location");
});

Deno.test("previews on prefers the text and falls back to the location label", () => {
  assertEquals(messagePreview(message({ body: "  Hi  " }), true), "Hi");
  assertEquals(
    messagePreview(message({ kind: "location", body: null, location_label: "Central Park" }), true),
    "Central Park",
  );
});

Deno.test("deleted and membership messages never notify", () => {
  assertNull(messagePreview(message({ deleted_at: new Date().toISOString() }), true));
  assertNull(messagePreview(message({ kind: "system" }), true));
  assertNull(
    messageNotification({
      message: message({ kind: "system" }),
      conversation: direct,
      sender: ada,
      previewEnabled: true,
    }),
  );
});

Deno.test("long previews are shortened", () => {
  const long = "a".repeat(400);
  const preview = messagePreview(message({ body: long }), true);
  assertEquals(preview?.length, 140);
  assertEquals(preview?.endsWith("…"), true);
  assertEquals(truncate(["line", "break"].join("\n")), "line break");
});

Deno.test("the parts of a message notification name the sender and the chat separately", () => {
  const content = messageNotification({
    message: message({ conversation_id: group.id }),
    conversation: group,
    sender: ada,
    previewEnabled: true,
  });
  assertEquals(content?.senderName, "Ada Lovelace");
  assertEquals(content?.preview, "Hello there");
  assertEquals(content?.isGroup, true);
  assertEquals(content?.conversationTitle, "Trip");
  assertEquals(content?.attachment, null);

  const oneToOne = messageNotification({
    message: message(),
    conversation: direct,
    sender: ada,
    previewEnabled: true,
  });
  assertEquals(oneToOne?.conversationTitle, null);
  assertEquals(oneToOne?.isGroup, false);
});

Deno.test("a photo, a video poster and an uploaded sticker travel as the notification's picture", () => {
  const photo = attachment("c/u/m/a.jpg", "image/jpeg");
  const content = messageNotification({
    message: message({ kind: "image", body: null }),
    conversation: direct,
    sender: ada,
    previewEnabled: true,
    attachment: photo,
  });
  assertEquals(content?.preview, "Photo");
  assertEquals(content?.attachment, { path: "c/u/m/a.jpg", mimeType: "image/jpeg" });
  assertEquals(content?.bundledStickerId, null);

  const video: AttachmentRow = { ...attachment("c/u/m/v.mp4", "video/mp4"), thumbnail_path: "c/u/m/v.jpg" };
  const poster = messageNotification({
    message: message({ kind: "video", body: null }),
    conversation: direct,
    sender: ada,
    previewEnabled: true,
    attachment: video,
  });
  assertEquals(poster?.attachment, { path: "c/u/m/v.jpg", mimeType: "image/jpeg" });

  const sticker = attachment("c/u/m/s.gif", "image/gif");
  const uploaded = messageNotification({
    message: message({ kind: "sticker", body: null }),
    conversation: direct,
    sender: ada,
    previewEnabled: true,
    attachment: sticker,
  });
  assertEquals(uploaded?.preview, "Sticker");
  assertEquals(uploaded?.attachment, { path: "c/u/m/s.gif", mimeType: "image/gif" });
});

Deno.test("a sealed message never names a picture, not even a video's poster", () => {
  // Its files are ciphertext (ADR 0048 §2.6): the panel would decode garbage and the app would
  // copy an unreadable object into the notification cache, so the picture is simply absent.
  const photo = attachment("c/u/m/a.jpg", "image/jpeg");
  const image = messageNotification({
    message: message({ kind: "image", body: null, is_encrypted: true }),
    conversation: direct,
    sender: ada,
    previewEnabled: true,
    attachment: photo,
  });
  assertEquals(image?.attachment, null);

  const video: AttachmentRow = { ...attachment("c/u/m/v.mp4", "video/mp4"), thumbnail_path: "c/u/m/v.jpg" };
  const poster = messageNotification({
    message: message({ kind: "video", body: null, is_encrypted: true }),
    conversation: direct,
    sender: ada,
    previewEnabled: true,
    attachment: video,
  });
  assertEquals(poster?.attachment, null);

  const sticker = messageNotification({
    message: message({ kind: "sticker", body: null, is_encrypted: true }),
    conversation: direct,
    sender: ada,
    previewEnabled: true,
    attachment: attachment("c/u/m/s.gif", "image/gif"),
  });
  assertEquals(sticker?.attachment, null);
});

Deno.test("a bundled sticker says Sticker and names its id, never its body", () => {
  const content = messageNotification({
    message: message({ kind: "sticker", body: "heart" }),
    conversation: direct,
    sender: ada,
    previewEnabled: true,
  });
  assertEquals(content?.preview, "Sticker");
  assertEquals(content?.body, "Sticker");
  assertEquals(content?.bundledStickerId, "heart");
  assertEquals(content?.attachment, null);
});

Deno.test("previews off hide the picture and the sticker as well as the text", () => {
  const photo = attachment("c/u/m/a.jpg", "image/jpeg");
  const content = messageNotification({
    message: message({ kind: "image", body: "Look at this" }),
    conversation: direct,
    sender: ada,
    previewEnabled: false,
    attachment: photo,
  });
  assertEquals(content?.preview, "Photo");
  assertEquals(content?.attachment, null);
  const bundled = messageNotification({
    message: message({ kind: "sticker", body: "heart" }),
    conversation: direct,
    sender: ada,
    previewEnabled: false,
  });
  assertEquals(bundled?.bundledStickerId, null);
});

Deno.test("a mention says who called and what they said", () => {
  const content = mentionNotification({
    message: message({ conversation_id: group.id, body: "@Ada can you review this?" }),
    conversation: group,
    sender: grace,
    previewEnabled: true,
  });
  assertEquals(content?.title, "Trip");
  // A profile without a display name is called by its handle, like every other notification.
  assertEquals(content?.body, "grace mentioned you: @Ada can you review this?");
  assertEquals(content?.senderName, "grace");
  assertEquals(content?.conversationId, group.id);
  assertEquals(content?.deepLink, "metochat://chat/conversation-2");
  assertEquals(content?.isGroup, true);
});

Deno.test("previews off leave a mention its sender and nothing else", () => {
  const content = mentionNotification({
    message: message({ conversation_id: group.id, body: "the budget is 40k" }),
    conversation: group,
    sender: ada,
    previewEnabled: false,
  });
  assertEquals(content?.body, "Ada Lovelace mentioned you");
  assertEquals(content?.preview, "New message");
  assertEquals(content?.attachment, null);
});

Deno.test("a deleted message is not a mention either", () => {
  assertNull(
    mentionNotification({
      message: message({ conversation_id: group.id, deleted_at: new Date().toISOString() }),
      conversation: group,
      sender: ada,
      previewEnabled: true,
    }),
  );
});

Deno.test("friend requests and group membership", () => {
  assertEquals(friendRequestNotification(ada).body, "Sent you a friend request");
  assertEquals(friendRequestNotification(ada).deepLink, "metochat://friend-requests");
  assertEquals(
    groupMemberAddedNotification({ conversation: group, actor: ada }).body,
    "Ada Lovelace added you to the group",
  );
  assertEquals(
    groupMemberAddedNotification({ conversation: group, actor: null }).body,
    "You were added to the group",
  );
});
