// Copyright MetoChat contributors.
// P06-024 worker tests: the acceptance is "service credentials remain server-only and every result is
// checked", so both halves are tested structurally rather than by inspection.
//
// Nothing here contacts a network or a database. `globalThis.fetch` is replaced, exactly like
// `_shared/apns_test.ts` does for Apple, because the real Supabase Storage API is unreachable from a
// development sandbox — and because a test that deleted a real object would be a disaster rather than
// a test. The live statuses are observed by probe N on a throwaway fixture the owner uploads
// (runbook §6j); these tests pin the CLASSIFICATION RULE and the request/response discipline around it.
//
// What is asserted, and why each one matters:
//   * Only an explicit 2xx can ever become `confirmed`. Everything else is "not erased". This is the
//     property that makes an unobserved not-found status safe to be wrong about.
//   * A 401/403 is `failed` and never `missing`: an unauthorized response says nothing about bytes.
//   * The delete URL encodes each path segment separately, so a claim can never address a different
//     object than the one the lease returned.
//   * One DELETE and one outcome record per claimed object — no fire-and-forget, and the summary's
//     counts must sum to what was claimed, so a dropped object is an arithmetic mismatch.
//   * The service key and the shared secret appear in NO log line and NO response body. They are
//     asserted absent as literal strings, which is why the fixtures below are unmistakeable.
//   * A closed knob performs zero Storage API calls: the worker cannot be talked into erasing anything
//     by whoever can reach it.

import { deepEqual, equal, match, ok, throws } from "node:assert/strict";
import {
  classifyDeletionOutcome,
  handleRequest,
  isSafeObjectPath,
  storageDeleteUrl,
  type DeletionOutcome,
  type WorkerConfig,
} from "./index.ts";

const SUPABASE_URL = "https://project-ref.supabase.co";
/** Unmistakeable on purpose: if either string turns up in a log or a response, the test names it. */
const SERVICE_KEY = "SERVICE-ROLE-KEY-MUST-NEVER-LEAK";
const WORKER_SECRET = "WORKER-SECRET-MUST-NEVER-LEAK";

const config: WorkerConfig = {
  supabaseUrl: SUPABASE_URL,
  serviceRoleKey: SERVICE_KEY,
  workerSecret: WORKER_SECRET,
};

interface FakeCall {
  url: string;
  method: string;
  headers: Record<string, string>;
  body: string | null;
}

/** Replaces `globalThis.fetch` with a router and records every call. Restored in a `finally`. */
function installFakeFetch(
  route: (url: string, init: RequestInit) => Response,
): { calls: FakeCall[]; restore: () => void } {
  const calls: FakeCall[] = [];
  const original = globalThis.fetch;
  globalThis.fetch = ((input: RequestInfo | URL, init?: RequestInit): Promise<Response> => {
    const started = init ?? {};
    calls.push({
      url: String(input),
      method: started.method ?? "GET",
      headers: (started.headers ?? {}) as Record<string, string>,
      body: typeof started.body === "string" ? started.body : null,
    });
    return Promise.resolve(route(String(input), started));
  }) as typeof fetch;
  return { calls, restore: () => { globalThis.fetch = original; } };
}

/** Collects every console line so "no credential reaches a log" is an assertion, not a promise. */
function captureConsole(): { lines: string[]; restore: () => void } {
  const lines: string[] = [];
  const target = console as unknown as Record<string, unknown>;
  const names = ["error", "info", "warn", "log", "debug"];
  const original: Record<string, unknown> = {};
  for (const name of names) {
    original[name] = target[name];
    target[name] = (...args: unknown[]) => { lines.push(args.map(String).join(" ")); };
  }
  return {
    lines,
    restore: () => { for (const name of names) target[name] = original[name]; },
  };
}

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
}

function post(body: unknown, secret: string | null = WORKER_SECRET): Request {
  const headers: Record<string, string> = { "Content-Type": "application/json" };
  if (secret !== null) headers["x-metochat-attachment-deletion-secret"] = secret;
  return new Request("https://project-ref.supabase.co/functions/v1/delete-queued-attachments", {
    method: "POST",
    headers,
    body: JSON.stringify(body),
  });
}

function claim(id: string, path: string, bucket = "chat-media"): Record<string, unknown> {
  return {
    id,
    bucket_id: bucket,
    object_path: path,
    object_generation: null,
    object_class: "message_attachment",
    size_bytes: 2048,
  };
}

/** A router that answers the two RPCs and sends one scripted Storage status per claimed object. */
function router(options: {
  claims: Array<Record<string, unknown>>;
  workerEnabled?: boolean;
  storageStatuses?: number[];
  storageBodies?: string[];
  outcomeRecorded?: boolean;
}) {
  const statuses = options.storageStatuses ?? [];
  const bodies = options.storageBodies ?? [];
  let storageCalls = 0;
  return (url: string, _init: RequestInit): Response => {
    if (url.includes("/rest/v1/rpc/claim_queued_attachment_deletions")) {
      return jsonResponse({
        worker_enabled: options.workerEnabled ?? true,
        batch_limit: 25,
        examined: options.claims.length,
        claimed: options.claims.length,
        claims: options.claims,
        ...(options.workerEnabled === false ? { reason: "knob_closed" } : {}),
      });
    }
    if (url.includes("/rest/v1/rpc/record_attachment_deletion_outcome")) {
      return jsonResponse({ recorded: options.outcomeRecorded ?? true, outcome: "x" });
    }
    if (url.includes("/storage/v1/object/")) {
      const index = storageCalls++;
      return new Response(bodies[index] ?? "", { status: statuses[index] ?? 500 });
    }
    return jsonResponse({ error: `unexpected url ${url}` }, 500);
  };
}

// ---------------------------------------------------------------- classification

Deno.test("only an explicit 2xx is ever treated as confirmed erasure", () => {
  const cases: Array<[number | null, string, DeletionOutcome]> = [
    [200, "", "confirmed"],
    [200, '{"message":"Successfully deleted"}', "confirmed"],
    [204, "", "confirmed"],
    [299, "", "confirmed"],
    // The not-found hypothesis: 404, and a 400 that names the OBJECT.
    [404, "", "missing"],
    [404, "Object not found", "missing"],
    [400, '{"statusCode":"400","error":"Object not found"}', "missing"],
    [400, "The object does not exist", "missing"],
    // A 400 about anything else says nothing about this object's bytes, so it must stay `failed`.
    [400, '{"error":"Bucket not found"}', "failed"],
    [400, '{"error":"Invalid request"}', "failed"],
    [400, "", "failed"],
    // Unauthorized is named by ADR 0070 as not-success, and is never a statement about the bytes.
    [401, "", "failed"],
    [403, "Object not found", "failed"],
    // Everything else, including statuses nobody has seen and redirects that survived fetch.
    [302, "", "failed"],
    [409, "", "failed"],
    [429, "", "failed"],
    [500, "", "failed"],
    [503, "Object not found", "failed"],
    // No response at all: nothing was observed, so nothing may be claimed.
    [null, "", "failed"],
  ];
  for (const [status, body, expected] of cases) {
    equal(classifyDeletionOutcome(status, body), expected, `status=${status} body=${body}`);
  }
});

Deno.test("no non-2xx response can be talked into confirmed, whatever its body says", () => {
  // The body is attacker- and provider-controlled; the status is what decides. A body that claims
  // success must not upgrade a 4xx or 5xx.
  for (const status of [301, 400, 401, 403, 404, 409, 429, 500, 502, 503]) {
    for (const body of ["Successfully deleted", "confirmed", '{"deleted":true}', "200 OK"]) {
      const outcome = classifyDeletionOutcome(status, body);
      ok(outcome !== "confirmed", `status ${status} with body ${body} gave ${outcome}`);
    }
  }
});

// ---------------------------------------------------------------- URL construction

Deno.test("the delete URL encodes each path segment separately and cannot address another object", () => {
  equal(
    storageDeleteUrl(SUPABASE_URL, "chat-media", "conversations/7/photo.bin"),
    `${SUPABASE_URL}/storage/v1/object/chat-media/conversations/7/photo.bin`,
  );
  // A slash inside a segment must stay inside that segment: encoding it as %2F is what stops a claim
  // from being rewritten into a different object's name.
  equal(
    storageDeleteUrl(SUPABASE_URL, "chat-media", "weird/na%2Fme.bin"),
    `${SUPABASE_URL}/storage/v1/object/chat-media/weird/na%252Fme.bin`,
  );
  equal(
    storageDeleteUrl(SUPABASE_URL, "chat-media", "sp ace/üñí.bin"),
    `${SUPABASE_URL}/storage/v1/object/chat-media/sp%20ace/%C3%BC%C3%B1%C3%AD.bin`,
  );
  // A traversal-shaped path is REFUSED, not encoded. `fetch` normalizes dot segments per the WHATWG
  // URL spec, so an encoded-looking `../` would still be sent as a different bucket's object; this is
  // the one place where "just build the URL" would erase the wrong bytes.
  for (const unsafe of ["../avatars/other.bin", "..", "a/../b.bin", "./a.bin", "/a.bin", "a/", "a//b"]) {
    throws(() => storageDeleteUrl(SUPABASE_URL, "chat-media", unsafe), /unsafe/, `path=${unsafe}`);
  }
  throws(() => storageDeleteUrl(SUPABASE_URL, "", "a.bin"), /unsafe/, "an empty bucket is refused");
  // A trailing slash on the project URL must not produce a double slash.
  equal(
    storageDeleteUrl(`${SUPABASE_URL}/`, "avatars", "a/b.bin"),
    `${SUPABASE_URL}/storage/v1/object/avatars/a/b.bin`,
  );
  // The bucket is encoded too.
  match(storageDeleteUrl(SUPABASE_URL, "chat media", "a.bin"), /\/object\/chat%20media\/a\.bin$/);
});

Deno.test("a path is safe only if every segment names exactly one object", () => {
  for (const safe of ["a.bin", "conversations/7/photo.bin", "a/b/c/d.bin", "sp ace/üñí.bin",
                      "na%2Fme.bin", "..%2Fx.bin", "a\\..\\b.bin", "0/p06-probe-n/cand.bin"]) {
    equal(isSafeObjectPath(safe), true, `expected safe: ${safe}`);
  }
  for (const unsafe of ["", "..", ".", "../a.bin", "a/../b.bin", "./a.bin", "a/./b.bin", "/a.bin",
                        "a/", "a//b", "//"]) {
    equal(isSafeObjectPath(unsafe), false, `expected refused: ${unsafe}`);
  }
  // `%2e%2e` and a backslash are literals once encoded, so they cannot be re-read as a dot segment or
  // as a separator: safe to address, and they name the object whose path really contains them.
  equal(storageDeleteUrl(SUPABASE_URL, "chat-media", "%2e%2e/x.bin"),
    `${SUPABASE_URL}/storage/v1/object/chat-media/%252e%252e/x.bin`);
  equal(storageDeleteUrl(SUPABASE_URL, "chat-media", "a\\..\\b.bin"),
    `${SUPABASE_URL}/storage/v1/object/chat-media/a%5C..%5Cb.bin`);
});

// ---------------------------------------------------------------- the request gate

Deno.test("a request without the shared secret is refused and reaches no network", async () => {
  const fake = installFakeFetch(router({ claims: [] }));
  const logs = captureConsole();
  try {
    for (const secret of [null, "wrong-secret", ""]) {
      const response = await handleRequest(post({}, secret), config);
      equal(response.status, 401, `secret=${secret}`);
    }
    equal(fake.calls.length, 0, "an unauthorized request must not claim work or call Storage");
  } finally {
    fake.restore();
    logs.restore();
  }
});

Deno.test("a non-POST request is refused", async () => {
  const fake = installFakeFetch(router({ claims: [] }));
  try {
    const response = await handleRequest(
      new Request("https://project-ref.supabase.co/functions/v1/delete-queued-attachments", {
        method: "GET",
      }),
      config,
    );
    equal(response.status, 405);
    equal(fake.calls.length, 0);
  } finally {
    fake.restore();
  }
});

// ---------------------------------------------------------------- the closed knob

Deno.test("a closed knob performs zero Storage API calls and says so", async () => {
  const fake = installFakeFetch(router({ claims: [], workerEnabled: false }));
  const logs = captureConsole();
  try {
    const response = await handleRequest(post({}), config);
    equal(response.status, 200);
    const body = await response.json() as Record<string, unknown>;
    equal(body.worker_enabled, false);
    equal(body.reason, "knob_closed");
    equal(body.claimed, 0);
    // The claim RPC was called (that is how the knob is read) and nothing else was.
    equal(fake.calls.length, 1);
    match(fake.calls[0].url, /\/rest\/v1\/rpc\/claim_queued_attachment_deletions$/);
    equal(fake.calls.filter((c) => c.url.includes("/storage/v1/object/")).length, 0);
    const text = JSON.stringify(body);
    ok(!text.includes(SERVICE_KEY), "the response leaked the service key");
    ok(!text.includes(WORKER_SECRET), "the response leaked the shared secret");
    ok(!logs.lines.join("\n").includes(SERVICE_KEY), "a log line leaked the service key");
  } finally {
    fake.restore();
    logs.restore();
  }
});

// ---------------------------------------------------------------- the happy path

Deno.test("one DELETE and one outcome record per claimed object, with per-outcome counts", async () => {
  const claims = [
    claim("11111111-1111-1111-1111-111111111111", "p06-probe-n/a.bin"),
    claim("22222222-2222-2222-2222-222222222222", "p06-probe-n/b.bin"),
    claim("33333333-3333-3333-3333-333333333333", "p06-probe-n/c.bin"),
    claim("44444444-4444-4444-4444-444444444444", "p06-probe-n/d.bin"),
  ];
  // success, not-found, unauthorized, server error: one of each shape the classifier distinguishes.
  const fake = installFakeFetch(router({
    claims,
    storageStatuses: [200, 404, 401, 500],
    storageBodies: ["", "", "", "Internal error"],
  }));
  const logs = captureConsole();
  try {
    const response = await handleRequest(post({}), config);
    equal(response.status, 200);
    const body = await response.json() as Record<string, unknown>;

    equal(body.claimed, 4);
    equal(body.processed, 4, "every claimed object must be processed");
    equal(body.confirmed, 1);
    equal(body.missing, 1);
    equal(body.failed, 2, "401 and 500 are both failures, not a missing object");
    equal(body.outcomes_not_recorded, 0);
    equal(body.storage_api_called, true);
    equal(body.storage_objects_written, 0);
    equal(body.registry_rows_deleted, 0);
    equal(body.generation_verified, false, "no live row has a generation, so none was verified");

    // Exactly one DELETE per object, in claim order, each addressed to its own path.
    const deletes = fake.calls.filter((c) => c.url.includes("/storage/v1/object/"));
    equal(deletes.length, 4);
    deepEqual(deletes.map((c) => c.method), ["DELETE", "DELETE", "DELETE", "DELETE"]);
    deepEqual(
      deletes.map((c) => c.url.slice(c.url.indexOf("/object/") + "/object/".length)),
      ["chat-media/p06-probe-n/a.bin", "chat-media/p06-probe-n/b.bin",
       "chat-media/p06-probe-n/c.bin", "chat-media/p06-probe-n/d.bin"],
    );

    // Exactly one outcome record per object, carrying the outcome and the real status.
    const records = fake.calls.filter((c) => c.url.includes("/rpc/record_attachment_deletion_outcome"));
    equal(records.length, 4);
    const recorded = records.map((c) => JSON.parse(c.body ?? "{}") as Record<string, unknown>);
    deepEqual(recorded.map((r) => r.p_outcome), ["confirmed", "missing", "failed", "failed"]);
    deepEqual(recorded.map((r) => r.p_http_status), [200, 404, 401, 500]);
    deepEqual(
      recorded.map((r) => r.p_object_id),
      claims.map((c) => c.id),
      "each outcome must be recorded against the object it describes",
    );

    // Every Storage call carried the service key, and nothing else did.
    for (const call of deletes) {
      equal(call.headers.apikey, SERVICE_KEY);
      equal(call.headers.Authorization, `Bearer ${SERVICE_KEY}`);
    }

    // THE CREDENTIAL HALF OF THE ACCEPTANCE: the key and the secret appear in no log line and no
    // response body, and the response does not echo the object paths it was given.
    const responseText = JSON.stringify(body);
    ok(!responseText.includes(SERVICE_KEY), "the response leaked the service key");
    ok(!responseText.includes(WORKER_SECRET), "the response leaked the shared secret");
    ok(!responseText.includes("p06-probe-n"), "the response echoed an object path");
    const logText = logs.lines.join("\n");
    ok(!logText.includes(SERVICE_KEY), "a log line leaked the service key");
    ok(!logText.includes(WORKER_SECRET), "a log line leaked the shared secret");
    ok(!logText.includes("p06-probe-n"), "a log line carried an object path");
    // The one informational line reports counts only.
    match(logText, /claimed 4, confirmed 1, missing 1, failed 2/);
    // Object ids ARE reported, so a failure can be correlated without exposing a path.
    const objects = body.objects as Array<Record<string, unknown>>;
    deepEqual(objects.map((o) => o.object_id), claims.map((c) => c.id));
    deepEqual(objects.map((o) => o.outcome), ["confirmed", "missing", "failed", "failed"]);
  } finally {
    fake.restore();
    logs.restore();
  }
});

// ---------------------------------------------------------------- failures are results, not exceptions

Deno.test("a Storage network failure is recorded as failed rather than swallowed", async () => {
  const claims = [claim("11111111-1111-1111-1111-111111111111", "p06-probe-n/a.bin")];
  const fake = installFakeFetch((url: string) => {
    if (url.includes("/rpc/claim_queued_attachment_deletions")) {
      return jsonResponse({ worker_enabled: true, batch_limit: 25, examined: 1, claimed: 1, claims });
    }
    if (url.includes("/rpc/record_attachment_deletion_outcome")) return jsonResponse({ recorded: true });
    // A DNS error, a timeout, a reset connection: fetch rejects rather than returning a status.
    return Promise.reject(new Error("network unreachable")) as unknown as Response;
  });
  const logs = captureConsole();
  try {
    const response = await handleRequest(post({}), config);
    equal(response.status, 200, "one object failing must not fail the whole invocation");
    const body = await response.json() as Record<string, unknown>;
    equal(body.processed, 1);
    equal(body.confirmed, 0);
    equal(body.failed, 1);
    const records = fake.calls.filter((c) => c.url.includes("/rpc/record_attachment_deletion_outcome"));
    equal(records.length, 1, "an unrecorded failure would leave the row claimed with no trace");
    const payload = JSON.parse(records[0].body ?? "{}") as Record<string, unknown>;
    equal(payload.p_outcome, "failed");
    equal(payload.p_http_status, null, "no status was ever observed");
    ok(!logs.lines.join("\n").includes("network unreachable"), "the raw error must not be logged");
  } finally {
    fake.restore();
    logs.restore();
  }
});

Deno.test("an outcome that cannot be recorded is surfaced, not hidden", async () => {
  const claims = [claim("11111111-1111-1111-1111-111111111111", "p06-probe-n/a.bin")];
  const fake = installFakeFetch((url: string) => {
    if (url.includes("/rpc/claim_queued_attachment_deletions")) {
      return jsonResponse({ worker_enabled: true, batch_limit: 25, examined: 1, claimed: 1, claims });
    }
    if (url.includes("/rpc/record_attachment_deletion_outcome")) {
      return jsonResponse({ error: "permission denied" }, 403);
    }
    return new Response("", { status: 200 });
  });
  const logs = captureConsole();
  try {
    const body = await (await handleRequest(post({}), config)).json() as Record<string, unknown>;
    equal(body.confirmed, 1, "the deletion itself still happened");
    equal(body.outcomes_not_recorded, 1, "and the fact that it is not durable must be visible");
    ok(!logs.lines.join("\n").includes("permission denied"), "a provider body must not be logged");
  } finally {
    fake.restore();
    logs.restore();
  }
});

Deno.test("a claim with no bucket or path is recorded failed and never guessed at", async () => {
  const claims = [
    { id: "11111111-1111-1111-1111-111111111111", bucket_id: "chat-media", object_path: "" },
    { id: "22222222-2222-2222-2222-222222222222", bucket_id: null, object_path: "a.bin" },
  ];
  const fake = installFakeFetch(router({ claims }));
  const logs = captureConsole();
  try {
    const body = await (await handleRequest(post({}), config)).json() as Record<string, unknown>;
    equal(body.claimed, 2);
    equal(body.processed, 2);
    equal(body.failed, 2);
    equal(body.confirmed, 0);
    // Guessing a path would risk erasing a different object, so no DELETE is issued at all.
    equal(fake.calls.filter((c) => c.url.includes("/storage/v1/object/")).length, 0);
    const records = fake.calls.filter((c) => c.url.includes("/rpc/record_attachment_deletion_outcome"));
    equal(records.length, 2);
    for (const record of records) {
      const payload = JSON.parse(record.body ?? "{}") as Record<string, unknown>;
      equal(payload.p_outcome, "failed");
      equal(payload.p_http_status, null);
    }
  } finally {
    fake.restore();
    logs.restore();
  }
});

Deno.test("a traversal-shaped claim issues no DELETE at all, so it cannot erase another bucket", async () => {
  // The regression this pins: `../avatars/x.bin` built naively becomes a URL that `fetch` normalizes to
  // `avatars/x.bin`, i.e. a delete in a DIFFERENT bucket. The worker must refuse before any request.
  const claims = [
    claim("11111111-1111-1111-1111-111111111111", "../avatars/victim.bin"),
    claim("22222222-2222-2222-2222-222222222222", "a/../../sticker-library/victim.bin"),
    claim("33333333-3333-3333-3333-333333333333", "p06-probe-n/legitimate.bin"),
  ];
  const fake = installFakeFetch(router({ claims, storageStatuses: [200] }));
  const logs = captureConsole();
  try {
    const body = await (await handleRequest(post({}), config)).json() as Record<string, unknown>;
    equal(body.claimed, 3);
    equal(body.processed, 3);
    equal(body.failed, 2, "both traversal paths are refused");
    equal(body.confirmed, 1, "the legitimate object is still deleted");

    const deletes = fake.calls.filter((c) => c.url.includes("/storage/v1/object/"));
    equal(deletes.length, 1, "exactly one DELETE, for the legitimate object only");
    equal(deletes[0].url, `${SUPABASE_URL}/storage/v1/object/chat-media/p06-probe-n/legitimate.bin`);
    for (const call of deletes) {
      ok(!call.url.includes(".."), "no dot segment may reach the wire");
      ok(!call.url.includes("avatars") && !call.url.includes("sticker-library"),
        "no other bucket may be addressed");
    }

    const records = fake.calls.filter((c) => c.url.includes("/rpc/record_attachment_deletion_outcome"));
    equal(records.length, 3);
    const byId = new Map<string, Record<string, unknown>>(records.map((c) => {
      const p = JSON.parse(c.body ?? "{}") as Record<string, unknown>;
      return [p.p_object_id as string, p] as [string, Record<string, unknown>];
    }));
    equal(byId.get("11111111-1111-1111-1111-111111111111")?.p_outcome, "failed");
    equal(byId.get("22222222-2222-2222-2222-222222222222")?.p_outcome, "failed");
    equal(byId.get("33333333-3333-3333-3333-333333333333")?.p_outcome, "confirmed");

    // The refusal is logged as a fixed sentence: the path itself must not reach the log.
    const logText = logs.lines.join("\n");
    match(logText, /Refusing a claim that cannot be addressed as exactly one Storage object/);
    ok(!logText.includes("avatars"), "the refused path must not appear in a log line");
    ok(!logText.includes(SERVICE_KEY), "a log line leaked the service key");
  } finally {
    fake.restore();
    logs.restore();
  }
});

// ---------------------------------------------------------------- blast radius

Deno.test("a caller may lower the batch size but can never raise it above the cap", async () => {
  const seen: number[] = [];
  const fake = installFakeFetch((url: string, init: RequestInit) => {
    if (url.includes("/rpc/claim_queued_attachment_deletions")) {
      const payload = JSON.parse(String(init.body)) as Record<string, unknown>;
      seen.push(payload.p_batch_limit as number);
      return jsonResponse({ worker_enabled: true, batch_limit: 0, examined: 0, claimed: 0, claims: [] });
    }
    return jsonResponse({});
  });
  try {
    for (const requested of [1, 5, 25, 26, 100000, -3, 1.5, "many", null]) {
      await handleRequest(post({ max_objects: requested }), config);
    }
    // 25 is MAX_OBJECTS_PER_INVOCATION: anything above is clamped, anything below 1 is raised to 1,
    // and a value that is not an integer (1.5) or not a number at all is ignored in favour of the cap.
    deepEqual(seen, [1, 5, 25, 25, 25, 1, 25, 25, 25]);
  } finally {
    fake.restore();
  }
});

Deno.test("the worker only ever calls the two RPCs and the single-object delete endpoint", async () => {
  const claims = [claim("11111111-1111-1111-1111-111111111111", "p06-probe-n/a.bin")];
  const fake = installFakeFetch(router({ claims, storageStatuses: [200] }));
  try {
    await handleRequest(post({}), config);
    const urls = fake.calls.map((c) => c.url);
    equal(urls.length, 3);
    for (const url of urls) {
      ok(
        url.includes("/rest/v1/rpc/claim_queued_attachment_deletions") ||
        url.includes("/rest/v1/rpc/record_attachment_deletion_outcome") ||
        url.includes("/storage/v1/object/"),
        `unexpected endpoint ${url}`,
      );
    }
    // ADR 0070 step 4: never direct SQL against storage.objects. The bulk delete endpoint is the
    // Storage API's partial-result path and belongs to P06-025, so it must not appear here either.
    ok(!urls.some((u) => u.includes("/rest/v1/storage") || u.includes("/storage/v1/object/list")),
      "no PostgREST access to storage.objects");
    equal(fake.calls.filter((c) => c.method === "DELETE").length, 1);
  } finally {
    fake.restore();
  }
});

// ---------------------------------------------------------------- observed semantics (P06-059)

// The response used to assert that the live Storage API statuses had "not been observed yet". Probe N
// observed them, which made that sentence false in production. This pins the correction to what was
// actually seen, and — more importantly — pins the refusal to generalise from it: only 200 and 400
// have ever come back from the real API, so every other branch must stay named as unproven.
Deno.test("the response states exactly what was observed and refuses to imply the rest", async () => {
  const fake = installFakeFetch(router({
    claims: [claim("11111111-1111-1111-1111-111111111111", "p06-probe-n/a.bin")],
    storageStatuses: [200],
    storageBodies: [""],
  }));
  const logs = captureConsole();
  try {
    const body = await (await handleRequest(post({}), config)).json() as Record<string, unknown>;

    equal(
      body.outcome_semantics_observed,
      true,
      "probe N observed both live statuses on 2026-11-11, so the flag may no longer say false",
    );
    deepEqual(
      body.outcome_semantics_observed_status_codes,
      [200, 400],
      "exactly these two were produced by the real Storage API and nothing else",
    );

    const unobserved = body.outcome_semantics_unobserved_branches as string[];
    equal(unobserved.length, 4, "every unproven branch must be named, not summarised away");
    ok(unobserved.some((b) => b.startsWith("404")), "the 404 branch has never been produced");
    ok(unobserved.some((b) => b.includes("401")), "the unauthorized branch has never been produced");
    ok(unobserved.some((b) => b.startsWith("5xx")), "the server-error branch has never been produced");
    ok(unobserved.some((b) => b.toLowerCase().includes("network")), "the network branch has never been produced");

    const note = body.outcome_semantics_note as string;
    equal(
      note.includes("not been observed yet"),
      false,
      "that sentence was made false by the very call that produced the statuses",
    );
    ok(note.includes("200") && note.includes("400"), "the note names what was seen");
    ok(note.includes("hypothesis"), "the note still says the rest is unproven");
  } finally {
    fake.restore();
    logs.restore();
  }
});
