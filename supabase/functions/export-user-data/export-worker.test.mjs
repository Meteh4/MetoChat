import assert from "node:assert/strict";

// Isolated Edge worker fixture: real handler + ZIP encoder, fake PostgREST/Storage/GoTrue calls.
// The PostgreSQL function's role and membership checks are exercised separately by PGlite.
const userId = "11111111-1111-1111-1111-111111111111";
const otherUserId = "22222222-2222-2222-2222-222222222222";
const chatId = "33333333-3333-3333-3333-333333333333";
const jobId = "44444444-4444-4444-4444-444444444444";
const serviceKey = "test-service-role-key";
const job = {
  id: jobId, user_id: userId, delivery_method: "in_app", status: "pending",
  storage_path: null, file_name: null, size_bytes: null, error_code: null,
  requested_at: "2026-11-01T00:00:00Z", completed_at: null, expires_at: null,
  email_sent_at: null,
};
const rows = Array.from({ length: 201 }, (_, i) => ({
  id: `wire-${i}`, conversation_id: chatId, sender_id: userId,
  sender_device_id: "phone-01", client_id: `client-${i}`,
  group_id: "bound-group", epoch: 1, membership_revision: 1, wire_version: 1,
  wire: `opaque-${i}`, roster: [], delivery_order: i + 6,
  created_at: "2026-10-01T00:00:00Z", plaintext: "must not enter archive",
}));
const participant = {
  conversation_id: chatId, role: "member", joined_at: "2026-11-01T00:00:00Z",
  last_read_at: null, cleared_at: null, hidden_at: null, muted_until: null,
  pinned_at: null, archived_at: null, mls_join_delivery_order: 3,
  mls_clear_delivery_order: 5,
};
let handler;
globalThis.Deno = {
  env: { get: (name) => ({
    SUPABASE_URL: "https://supabase.example", SUPABASE_SERVICE_ROLE_KEY: serviceKey,
    SUPABASE_ANON_KEY: "test-anon-key",
  })[name] ?? null },
  serve: (callback) => { handler = callback; },
};

let uploaded = null;
let ready = null;
let failed = null;
let route = "success";
let lookupFailure = false;
const cursors = [];
globalThis.fetch = async (input, init = {}) => {
  const url = new URL(String(input));
  const method = init.method ?? "GET";
  const respond = (value, status = 200) => Response.json(value, { status });
  if (url.pathname === "/auth/v1/user") {
    return respond({ id: init.headers.Authorization.endsWith("other-token") ? otherUserId : userId });
  }
  if (url.pathname === `/auth/v1/admin/users/${userId}`) return respond({ id: userId });
  if (url.pathname === "/rest/v1/dsar_export_jobs" && method === "GET") {
    return lookupFailure ? respond({ error: "internal" }, 503) : respond([job]);
  }
  if (url.pathname === "/rest/v1/dsar_export_jobs" && method === "PATCH") {
    const body = JSON.parse(init.body);
    if (body.status === "processing") return respond([{ ...job, ...body }]);
    if (body.status === "ready") {
      ready = body;
      return respond([{ ...job, ...body }]);
    }
    if (body.status === "failed") {
      failed = body;
      return respond([]);
    }
  }
  if (url.pathname === "/rest/v1/rpc/reconcile_user_data_export_jobs") return respond({});
  if (url.pathname === "/rest/v1/rpc/export_mls_application_messages") {
    assert.equal(method, "POST");
    assert.equal(init.headers.Authorization, `Bearer ${serviceKey}`);
    const body = JSON.parse(init.body);
    assert.equal(body.p_user_id, userId, "The worker must use the job owner, not the request body");
    assert.equal(body.p_conversation_id, chatId);
    cursors.push(body.p_after_delivery_order);
    if (route === "revoked") return respond({ error: "private member check" }, 403);
    const start = body.p_after_delivery_order ?? 5;
    const page = rows.filter((row) => row.delivery_order > start).slice(0, body.p_limit);
    if (route === "invalid") return respond([{ ...page[0], conversation_id: "another-chat" }]);
    return respond(page);
  }
  if (url.pathname === "/rest/v1/conversation_participants") return respond([participant]);
  if (url.pathname === "/rest/v1/conversations") return respond([{
    id: chatId, kind: "direct", title: null, group_photo_path: null,
    created_at: "2026-11-01T00:00:00Z", last_message_at: null,
  }]);
  if (url.pathname.startsWith("/rest/v1/") && method === "GET") return respond([]);
  if (url.pathname.startsWith("/storage/v1/object/dsar-exports/") && method === "POST") {
    uploaded = new Uint8Array(init.body);
    return respond({ Key: url.pathname });
  }
  throw new Error(`Unexpected request: ${method} ${url.pathname}`);
};

await import("./index.ts");
assert.equal(typeof handler, "function");
const request = (token = "owner-token") => handler(new Request("https://edge.example/export-user-data", {
  method: "POST", headers: { authorization: `Bearer ${token}` },
  body: JSON.stringify({ job_id: jobId, user_id: otherUserId }),
}));

// Ownership is checked before claiming/uploading anything, despite a forged user_id in the body.
assert.equal((await request("other-token")).status, 403);
assert.equal(uploaded, null);
const success = await request();
assert.equal((await success.json()).status, "ready");
assert.deepEqual(cursors, [null, 205]);
assert.ok(uploaded && ready && !failed);

// The existing ZIP builder stores entries without compression; read its local file headers.
const files = new Map();
let offset = 0;
const view = new DataView(uploaded.buffer, uploaded.byteOffset, uploaded.byteLength);
while (view.getUint32(offset, true) === 0x04034b50) {
  const length = view.getUint32(offset + 18, true);
  const nameLength = view.getUint16(offset + 26, true);
  const name = new TextDecoder().decode(uploaded.subarray(offset + 30, offset + 30 + nameLength));
  const contentStart = offset + 30 + nameLength;
  files.set(name, new TextDecoder().decode(uploaded.subarray(contentStart, contentStart + length)));
  offset = contentStart + length;
}
assert.ok(files.has("mls_messages.json"));
assert.equal(files.has("e2ee.json"), true);
const manifest = JSON.parse(files.get("export_manifest.json"));
const mls = JSON.parse(files.get("mls_messages.json"));
assert.equal(manifest.schema_version, 2);
assert.equal(manifest.counts.mls_wires, 201);
assert.equal(mls.messages.length, 201);
assert.equal(mls.messages[0].delivery_order, 6);
assert.equal(mls.messages[200].delivery_order, 206);
assert.ok(!files.get("mls_messages.json").includes("must not enter archive"));
assert.ok(files.get("README.txt").includes("cannot be decrypted by this server"));
assert.ok(JSON.parse(files.get("messages.json")).messages.length === 0);

// Revocation or a malformed page fails the job before the archive is uploaded. Even an error
// body from a service-role call must not be reflected in an Edge response to the client.
for (const failure of ["revoked", "invalid"]) {
  uploaded = null;
  ready = null;
  failed = null;
  route = failure;
  const result = await request();
  const body = await result.json();
  assert.deepEqual(body, { failed: "export_generation_failed" });
  assert.equal(uploaded, null);
  assert.equal(ready, null);
  assert.equal(failed?.status, "failed");
}

// Even when lookup fails, the untrusted job_id from the request body cannot be marked failed
// using a service-role token: the job has not been authorized or claimed for this user.
failed = null;
lookupFailure = true;
assert.deepEqual(await (await request()).json(), { failed: "export_generation_failed" });
assert.equal(failed, null);
console.log("MLS export worker owner check, ZIP contents, pagination and fail-closed cases passed");
