// Copyright MetoChat contributors.
import { deepEqual, equal } from "node:assert/strict";
import { conversationReadData } from "./read.ts";

Deno.test("MLS silent dismissals carry a positive delivery cursor and no content", () => {
  const event = {
    protocol: "mls", read_delivery_order: 42, user_id: "not-sent-to-device",
    title: "private group", body: "private message", wire: "secret-wire",
  };
  const data = conversationReadData("chat-id", event);
  deepEqual(data, {
    type: "conversation_read", conversation_id: "chat-id", protocol: "mls",
    read_delivery_order: "42",
  });
  equal(JSON.stringify(data).includes("private"), false);
  equal(JSON.stringify(data).includes("wire"), false);
});

Deno.test("unknown or malformed MLS cursor never falls back to an orderless legacy read", () => {
  for (const read_delivery_order of [undefined, 0, -1, "42", 1.5, Number.MAX_SAFE_INTEGER + 1]) {
    equal(conversationReadData("chat-id", { protocol: "mls", read_delivery_order }), null);
  }
  equal(conversationReadData("chat-id", { protocol: "unknown", read_delivery_order: 42 }), null);
  deepEqual(conversationReadData("chat-id", { user_id: "reader" }), {
    type: "conversation_read", conversation_id: "chat-id",
  });
});
