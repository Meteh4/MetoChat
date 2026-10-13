// `deno test supabase/functions` — pure text building of the notifications, no network involved.

import { assertEquals, assertNull } from "jsr:@std/assert@1.0.6";
import {
  friendRequestNotification,
  groupMemberAddedNotification,
  messageNotification,
  messagePreview,
  truncate,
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
    ...overrides,
  };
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
  assertEquals(messagePreview(message({ kind: "location", body: null, location_label: "Kızılay" }), false), "Location");
});

Deno.test("previews on prefers the text and falls back to the location label", () => {
  assertEquals(messagePreview(message({ body: "  Hi  " }), true), "Hi");
  assertEquals(
    messagePreview(message({ kind: "location", body: null, location_label: "Kızılay" }), true),
    "Kızılay",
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
  assertEquals(truncate("line\nbreak"), "line break");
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
