// Node-only isolated HTTP entry test; no live Supabase, FCM, APNs or user data is touched.
// Run: node --experimental-transform-types supabase/functions/send-push/mls_entry.test.mjs
// Also run against the exact standalone deploy artifact with SEND_PUSH_BUNDLE=<bundle.js>.
import assert from "node:assert/strict";
import { generateKeyPairSync } from "node:crypto";
import { resolve } from "node:path";
import { pathToFileURL } from "node:url";

const fcmKey = generateKeyPairSync("rsa", {
  modulusLength: 2048,
  privateKeyEncoding: { type: "pkcs8", format: "pem" },
  publicKeyEncoding: { type: "spki", format: "pem" },
}).privateKey;
const conversationId = "11111111-1111-4111-8111-111111111111";
const messageId = "22222222-2222-4222-8222-222222222222";
const recipientId = "44444444-4444-4444-8444-444444444444";
let handler;
let clientId = "33333333-3333-8e2e-8333-333333333333";
let hasRecipient = false;
let recipientReadOrder = 0;
const queriedTables = [];
const providerPayloads = [];

globalThis.Deno = {
  env: { get: (key) => ({
    SUPABASE_URL: "https://supabase.invalid",
    SUPABASE_SERVICE_ROLE_KEY: "fixture-service-role",
    PUSH_WEBHOOK_SECRET: "fixture-secret",
    FCM_SERVICE_ACCOUNT: JSON.stringify({
      project_id: "fixture", client_email: "fixture@project.invalid", private_key: fcmKey,
    }),
  })[key] },
  serve: (callback) => { handler = callback; },
};
globalThis.fetch = async (input, options) => {
  const url = new URL(input);
  if (url.hostname === "oauth2.googleapis.com") {
    assert.equal(new URLSearchParams(options.body).get("grant_type"),
      "urn:ietf:params:oauth:grant-type:jwt-bearer");
    return Response.json({ access_token: "fixture-access", expires_in: 3600 });
  }
  if (url.hostname === "fcm.googleapis.com") {
    providerPayloads.push(JSON.parse(options.body).message);
    return Response.json({ name: "fixture-sent" });
  }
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
  if (table === "conversations") {
    assert.equal(url.searchParams.get("select"), "kind");
    return Response.json([{ kind: "group" }]);
  }
  if (table === "conversation_participants") {
    return Response.json(hasRecipient ? [
      { user_id: "sender", muted_until: null, mls_join_delivery_order: 0,
        mls_read_delivery_order: 0, mls_clear_delivery_order: 0 },
      { user_id: recipientId, muted_until: null, mls_join_delivery_order: 0,
        mls_read_delivery_order: recipientReadOrder, mls_clear_delivery_order: 0 },
    ] : []);
  }
  if (table === "notification_preferences") {
    return Response.json([{ user_id: recipientId, messages_enabled: true, groups_enabled: true }]);
  }
  if (table === "device_tokens") {
    return Response.json([{ id: "fixture-device", user_id: recipientId,
      platform: "android", token: "fixture-fid", updated_at: new Date().toISOString() }]);
  }
  if (table === "get_unread_message_count") return Response.json(1);
  throw new Error(`Unexpected network request to ${table}`);
};
const entry = process.env.SEND_PUSH_BUNDLE
  ? pathToFileURL(resolve(process.env.SEND_PUSH_BUNDLE)).href
  : new URL("./index.ts", import.meta.url).href;
await import(entry);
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
queriedTables.length = 0;
hasRecipient = true;
assert.deepEqual(await invoke("untrusted-hint"), { delivered: 1 },
  "a visible MLS message must reach the recipient's provider, not unknown_type");
assert.deepEqual(queriedTables.sort(), [
  "mls_application_messages", "conversations", "conversation_participants",
  "notification_preferences", "device_tokens", "get_unread_message_count",
].sort());
assert.equal(providerPayloads.length, 1);
const sent = providerPayloads[0];
assert.equal(sent.fid, "fixture-fid");
assert.equal(sent.data.recipient_id, recipientId);
assert.equal(sent.data.protocol, "mls");
assert.equal(sent.data.conversation_id, conversationId);
assert.equal(sent.data.message_id, messageId);
assert.equal(sent.data.delivery_order, "7");
assert.equal(sent.data.title, "MetoChat");
assert.equal(sent.data.body, "New message");
assert.equal(JSON.stringify(sent).includes("untrusted-hint"), false);
assert.equal(JSON.stringify(sent).includes("fixture-service-role"), false);
recipientReadOrder = 7;
queriedTables.length = 0;
assert.deepEqual(await invoke("untrusted-hint"), { delivered: 0, reason: "nobody_to_notify" });
assert.equal(providerPayloads.length, 1, "a read message must not notify the same device");
assert.deepEqual(queriedTables.sort(),
  ["mls_application_messages", "conversations", "conversation_participants"].sort());
console.log("MLS Edge source/deploy artifact routes generic provider alerts and filters actions/reads");
