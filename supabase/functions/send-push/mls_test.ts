// Copyright MetoChat contributors.
import { deepEqual, equal } from "node:assert/strict";
import {
  bindMlsRecipientData,
  eligibleMlsRecipients,
  ignoreLegacyChatPushEvent,
  isSilentMlsAction,
  mlsNotification,
  type MlsParticipantRow,
  type MlsPushRow,
} from "./mls.ts";

const message: MlsPushRow = {
  id: "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
  conversation_id: "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb",
  sender_id: "alice",
  client_id: "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
  created_at: "2026-11-01T12:00:00Z",
  delivery_order: 17,
};
const participants: MlsParticipantRow[] = [
  { user_id: "alice", muted_until: null, mls_join_delivery_order: 0 },
  { user_id: "bob", muted_until: null, mls_join_delivery_order: 0 },
  {
    user_id: "joined-after-send",
    muted_until: null,
    mls_join_delivery_order: 17,
  },
  {
    user_id: "muted",
    muted_until: "2026-11-02T00:00:00Z",
    mls_join_delivery_order: 0,
  },
  {
    user_id: "unmuted",
    muted_until: "2026-10-31T00:00:00Z",
    mls_join_delivery_order: 0,
  },
].map((participant) => ({
  ...participant,
  mls_read_delivery_order: 0,
  mls_clear_delivery_order: 0,
}));
const now = Date.parse("2026-11-01T12:01:00Z");

Deno.test("first-release push ignores legacy content and orderless reads before a row lookup", () => {
  equal(ignoreLegacyChatPushEvent({ type: "message", body: "private" }), true);
  equal(ignoreLegacyChatPushEvent({ type: "group_member_added", title: "private" }), true);
  equal(ignoreLegacyChatPushEvent({ type: "conversation_read" }), true);
  equal(ignoreLegacyChatPushEvent({ type: "conversation_read", protocol: "legacy" }), true);
  equal(ignoreLegacyChatPushEvent({ type: "conversation_read", protocol: "mls" }), false);
  equal(ignoreLegacyChatPushEvent({ type: "mls_message", body: "not read by handler" }), false);
  equal(ignoreLegacyChatPushEvent({ type: "friend_request" }), false);
});

Deno.test("MLS push uses only delivery order and current recipient preferences", () => {
  deepEqual(eligibleMlsRecipients(message, participants, [], true, now), [
    "bob",
    "unmuted",
  ]);
  deepEqual(
    eligibleMlsRecipients(
      message,
      participants,
      [
        { user_id: "bob", groups_enabled: false, messages_enabled: true },
      ],
      true,
      now,
    ),
    ["unmuted"],
  );
  deepEqual(
    eligibleMlsRecipients(
      message,
      participants,
      [
        { user_id: "bob", groups_enabled: false, messages_enabled: true },
      ],
      false,
      now,
    ),
    ["bob", "unmuted"],
  );
  deepEqual(
    eligibleMlsRecipients(
      message,
      participants.map((row) =>
        row.user_id === "bob" ? { ...row, mls_read_delivery_order: 17 } : row
      ),
      [],
      true,
      now,
    ),
    ["unmuted"],
  );
  deepEqual(
    eligibleMlsRecipients(
      message,
      participants.map((row) =>
        row.user_id === "bob" ? { ...row, mls_clear_delivery_order: 17 } : row
      ),
      [],
      true,
      now,
    ),
    ["unmuted"],
  );
  deepEqual(
    eligibleMlsRecipients(
      { ...message, delivery_order: Number.MAX_SAFE_INTEGER + 1 },
      participants,
      [],
      true,
      now,
    ),
    [],
  );
  deepEqual(
    eligibleMlsRecipients(
      message,
      [
        {
          user_id: "broken",
          muted_until: null,
          mls_join_delivery_order: Number.NaN,
          mls_read_delivery_order: 0,
          mls_clear_delivery_order: 0,
        },
      ],
      [],
      true,
      now,
    ),
    [],
  );
});

Deno.test("MLS silent action uses only an immutable UUID version hint, not wire contents", () => {
  const silentId = "aaaaaaaa-aaaa-8e2e-8aaa-aaaaaaaaaaaa";
  equal(isSilentMlsAction(silentId), true);
  equal(isSilentMlsAction("aaaaaaaa-aaaa-8aaa-8aaa-aaaaaaaaaaaa"), false,
    "Unreserved historical UUIDv8 values are not action hints");
  equal(isSilentMlsAction(message.client_id), false);
  equal(isSilentMlsAction("not-a-uuid"), false);
  equal(isSilentMlsAction(undefined), false);
  deepEqual(eligibleMlsRecipients({ ...message, client_id: silentId }, participants, [], true, now), []);
  deepEqual(eligibleMlsRecipients(message, participants, [], true, now), ["bob", "unmuted"]);
});

Deno.test("MLS push carries only its actual recipient ID; legacy payloads are unchanged", () => {
  const original = mlsNotification(message, false).data;
  const bound = bindMlsRecipientData(original, "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
  equal(bound.recipient_id, "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
  equal(bound.protocol, "mls");
  equal(original.recipient_id, undefined);
  deepEqual(bindMlsRecipientData({ type: "message" }, "recipient"), { type: "message" });
});

Deno.test("MLS push provider never receives the wire, roster or guessed plaintext metadata", () => {
  const input = {
    ...message,
    wire: "must-not-leak",
    group_title: "must-not-leak",
  };
  const notification = mlsNotification(input, true);
  equal(notification.title, "MetoChat");
  equal(notification.body, "New encrypted message");
  equal(notification.data.protocol, "mls");
  equal(notification.data.conversation_kind, "group");
  equal(notification.data.conversation_id, message.conversation_id);
  equal(notification.data.message_id, message.id);
  equal(notification.data.delivery_order, `${message.delivery_order}`);
  equal(notification.data.type, "message");
  equal(notification.data.preview, "New encrypted message");
  equal(notification.collapseKey, `conversation:${message.conversation_id}`);
  equal(JSON.stringify(notification).includes("must-not-leak"), false);
  deepEqual(
    Object.keys(notification.data).sort(),
    [
      "type",
      "protocol",
      "conversation_id",
      "message_id",
      "delivery_order",
      "deep_link",
      "conversation_kind",
      "message_kind",
      "sender_name",
      "preview",
      "sent_at",
    ].sort(),
  );
  equal(mlsNotification(message, false).data.conversation_kind, "direct");
});
