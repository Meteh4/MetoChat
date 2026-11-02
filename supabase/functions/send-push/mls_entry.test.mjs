// Node-only isolated HTTP entry test; no live Supabase, FCM, APNs or user data is touched.
// Run: node --experimental-transform-types supabase/functions/send-push/mls_entry.test.mjs
import assert from "node:assert/strict";

const conversationId = "11111111-1111-4111-8111-111111111111";
const messageId = "22222222-2222-4222-8222-222222222222";
let handler;
let clientId = "33333333-3333-8e2e-8333-333333333333";
const queriedTables = [];

globalThis.Deno = {
  env: { get: (key) => ({
    SUPABASE_URL: "https://supabase.invalid",
    SUPABASE_SERVICE_ROLE_KEY: "fixture-service-role",
    PUSH_WEBHOOK_SECRET: "fixture-secret",
  })[key] },
  serve: (callback) => { handler = callback; },
};
globalThis.fetch = async (input) => {
  const url = new URL(input);
  const table = url.pathname.split("/").at(-1);
  queriedTables.push(table);
  if (table === "mls_application_messages") {
    assert.equal(url.searchParams.get("select"),
      "id,conversation_id,sender_id,client_id,created_at,delivery_order");
    return Response.json([{
      id: messageId, conversation_id: conversationId, sender_id: "sender",
      client_id: clientId, created_at: new Date().toISOString(), delivery_order: 7,
    }]);
  }
  if (table === "conversations") return Response.json([{ kind: "group" }]);
  if (table === "conversation_participants") return Response.json([]);
  throw new Error(`Unexpected network request to ${table}`);
};
await import("./index.ts");
assert.equal(typeof handler, "function");
const invoke = async (untrustedHint) => {
  const response = await handler(new Request("https://edge.invalid/send-push", {
    method: "POST",
    headers: { "x-metochat-push-secret": "fixture-secret" },
    body: JSON.stringify({
      type: "mls_message", conversation_id: conversationId, message_id: messageId,
      client_id: untrustedHint, // The webhook must NOT control notification QoS.
    }),
  }));
  assert.equal(response.status, 200);
  return await response.json();
};
assert.deepEqual(await invoke("44444444-4444-4444-8444-444444444444"),
  { ignored: "silent_action" });
assert.deepEqual(queriedTables, ["mls_application_messages"],
  "A delayed action webhook must not read participants, preferences, devices or providers");
queriedTables.length = 0;
clientId = "33333333-3333-4333-8333-333333333333";
assert.deepEqual(await invoke("44444444-4444-8444-8444-444444444444"),
  { delivered: 0, reason: "nobody_to_notify" });
assert.deepEqual(queriedTables.sort(),
  ["mls_application_messages", "conversations", "conversation_participants"].sort(),
  "A visible message continues through the ordinary generic-notification eligibility path");
console.log("MLS silent action Edge entry and persisted-client-ID checks passed");
