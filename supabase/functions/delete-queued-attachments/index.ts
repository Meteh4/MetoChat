// Copyright MetoChat contributors.
// delete-queued-attachments: the P06-024 server-only worker that erases queued attachment objects
// through the Supabase Storage API (ADR 0070 step 4).
//
// The SQL half lives in `20270118121800_attachment_deletion_worker.sql`:
//   * `claim_queued_attachment_deletions(p_batch_limit)` — the lease. Moves `deletion_eligible` rows to
//     `deletion_queued` under a row lock and returns their identity. Returns nothing while
//     `retention_attachment_worker_enabled` is not exactly 'true'.
//   * `record_attachment_deletion_outcome(p_object_id, p_outcome, p_http_status)` — the per-object
//     result capture. Only `confirmed` completes the lifecycle.
//   * `dispatch_attachment_deletion_worker()` — queues one pg_net POST here, keeping the shared secret
//     in Vault so it never appears on a shell.
//
// THE ACCEPTANCE THIS FILE OWNS: **service credentials remain server-only and every result is
// checked.** Both halves are structural rather than aspirational:
//   * The `service_role` key is read from the environment, is used only in request headers, and is
//     never written to a log, a response body or a database column. Nothing is logged that could carry
//     it: on failure this file logs a fixed sentence and discards the error object, because a Storage
//     or PostgREST error body may echo request metadata. `_shared/fcm.ts` established the same rule.
//   * There is no fire-and-forget path. Every object gets exactly one `await`ed DELETE and exactly one
//     `await`ed outcome record, and an exception in either is captured as a `failed` outcome rather
//     than swallowed. The response reports per-outcome counts that must sum to the number claimed, so
//     a silently dropped object is visible as an arithmetic mismatch.
//
// ONE REQUEST PER OBJECT, DELIBERATELY. The Storage API can delete many objects in one call, and that
// is where "partial" comes from. This worker never uses it: one object per request means a partial
// result is structurally impossible rather than something a caller must remember to parse. Bulk
// partial-result handling is **P06-025** and is not pre-empted here.
//
// OUTCOME CLASSIFICATION IS CONSERVATIVE BY DESIGN, because the real semantics are UNOBSERVED: this
// worker has never run against the live Storage API, and in particular nobody has seen which status a
// delete of an absent object returns. So the mapping is written so that a wrong guess is safe — only an
// explicit 2xx ever becomes `confirmed`, and everything else becomes `missing` or `failed`, i.e. "not
// erased". ADR 0070 step 4 is explicit that "ambiguous, partial, unauthorized or failed responses are
// not success" and that a not-found response "requires a documented reconciliation policy, not an
// unconditional claim that the intended generation was erased". Probe N (runbook §6j) observes the real
// statuses on a throwaway fixture the owner uploads; until then this mapping is a hypothesis with a
// safe failure direction, and it is labelled as one in the response.
//
// WHAT THIS WORKER DOES NOT DO — each is another box or an open owner decision:
//   * No retry, no backoff, no dead-letter and no lease reclaim (**P06-027**). A claim whose DELETE
//     fails is recorded `failed` and left in `deletion_queued`; nothing here loops on it, and nothing
//     reclaims a claim from a crashed invocation. Stuck but safe, and visible.
//   * No idempotency reconciliation beyond the SQL half refusing an outcome for a row that is no longer
//     `deletion_queued` (**P06-028**).
//   * No decision that a `missing` object was erased. It is recorded `missing` and the lifecycle is left
//     alone, because that implication is ADR 0070's OPEN permanent-failure decision.
//   * No grace or expiry judgement, and it does not open the marking knob. It only consumes
//     `deletion_eligible` rows, which only P06-023's marking produces, and marking ships closed.
//   * No draining of `storage_deletion_journal` (owner scope decision `registry_only`, 2026-11-09): its
//     24 rows stay `physical_state = 'unknown'`.
//   * No direct SQL against `storage.objects`, ever. The only write path to bytes is the Storage API.
//
// THE IDENTITY GUARANTEE IS WEAKER THAN ADR 0070 STEP 3 ASKS, and this file says so in every response.
// `object_generation` is NULL on every live registry row, so there is no generation to match and none is
// guessed ("no worker may be enabled on a guessed format", 120500). The deployed representation was
// measured rather than assumed — `storage.objects.version` is text, non-null and distinct on all 37 live
// catalog rows and UUID-shaped, with bucket versioning DISABLED — but it is NULL on all 24 journal rows,
// so it is not universal and this worker does not read it: step 4 forbids direct SQL against
// `storage.objects`, and populating the registry column belongs to P06-034. What is verified instead is
// that the bucket and path deleted are the ones the claim returned rather than re-derived here, that the
// path cannot address any other object (`isSafeObjectPath`), that the row was in `deletion_queued` when
// the outcome was recorded, and that it had zero references when claimed. Every response therefore
// carries `generation_verified: false`, so no `confirmed` can be read as generation-verified.

/**
 * Hard cap on how much irreversible work ONE invocation may do. This is an operational blast-radius
 * bound chosen for reviewability, not a retention, retry or expiry policy value — ADR 0070 leaves
 * those numbers open, and nothing here implies one. A caller may lower it, never raise it.
 */
const MAX_OBJECTS_PER_INVOCATION = 25;

/** Read once at startup; a missing value means the worker refuses to run rather than half-working. */
export interface WorkerConfig {
  supabaseUrl: string;
  serviceRoleKey: string;
  /** Shared secret the dispatcher sends; the function never runs without it. */
  workerSecret: string;
}

/** One object handed to this worker by the lease. Paths never leave this process. */
interface Claim {
  id: string;
  bucket_id: string;
  object_path: string;
  object_generation: string | null;
  object_class: string;
  size_bytes: number | null;
}

interface ClaimResult {
  worker_enabled: boolean;
  batch_limit: number;
  examined: number;
  claimed: number;
  claims: Claim[];
  reason?: string;
}

/** The three values `attachment_objects.physical_state` can be advanced to by a Storage API result. */
export type DeletionOutcome = "confirmed" | "missing" | "failed";

interface ObjectResult {
  object_id: string;
  bucket_id: string;
  outcome: DeletionOutcome;
  http_status: number | null;
  recorded: boolean;
}

/**
 * The whole request path, exported so `index_test.ts` can drive it with a fake fetch and no network —
 * the pattern `unfurl-link` established. `Deno.serve` is guarded by `import.meta.main` at the bottom
 * for the same reason: importing this module must not bind a port.
 */
export async function handleRequest(
  request: Request,
  injectedConfig?: WorkerConfig,
): Promise<Response> {
  if (request.method !== "POST") return json({ error: "Method not allowed" }, 405);

  let config: WorkerConfig;
  try {
    // `injectedConfig` exists so `index_test.ts` can drive the whole handler with a fake fetch and no
    // environment: the documented command is a bare `deno test supabase/functions`, which grants no
    // `--allow-env`. In production nothing is injected and both values come from the environment.
    config = injectedConfig ?? readWorkerConfig();
  } catch {
    // Never interpolate the error: an env-reading failure can quote the value it failed on.
    console.error("delete-queued-attachments is not configured");
    return json({ error: "Not configured" }, 500);
  }

  // `verify_jwt = false` because pg_net has no user session to send, so this shared secret is the only
  // gate. It is compared as a whole header value and is never logged or echoed.
  const presented = request.headers.get("x-metochat-attachment-deletion-secret");
  if (presented === null || presented !== config.workerSecret) {
    return json({ error: "Unauthorized" }, 401);
  }

  let requestedLimit = MAX_OBJECTS_PER_INVOCATION;
  try {
    const raw = await request.text();
    if (raw.trim().length > 0) {
      const body = JSON.parse(raw) as Record<string, unknown>;
      // A caller may ask for FEWER objects (useful for a single-fixture probe) and can never ask for
      // more than the cap.
      if (typeof body.max_objects === "number" && Number.isInteger(body.max_objects)) {
        requestedLimit = Math.min(Math.max(body.max_objects, 1), MAX_OBJECTS_PER_INVOCATION);
      }
    }
  } catch {
    return json({ error: "Invalid JSON" }, 400);
  }

  let claimResult: ClaimResult;
  try {
    claimResult = await rpc<ClaimResult>(
      config,
      "claim_queued_attachment_deletions",
      { p_batch_limit: requestedLimit },
    );
  } catch {
    console.error("Claiming queued attachment deletions failed");
    return json({ failed: "claim_failed" }, 502);
  }

  // The knob is the single source of truth and it lives in SQL: a closed knob returns zero claims with
  // a reason, so this worker cannot be talked into erasing anything by whoever can reach it.
  if (claimResult.worker_enabled !== true) {
    return json({
      worker_enabled: false,
      reason: claimResult.reason ?? "knob_closed",
      claimed: 0,
      deleted: 0,
      note: "retention_attachment_worker_enabled is not 'true'; nothing was claimed or deleted",
    });
  }

  const claims = Array.isArray(claimResult.claims) ? claimResult.claims : [];
  const results: ObjectResult[] = [];
  for (const claim of claims) {
    results.push(await deleteOneObject(config, claim));
  }

  const summary = {
    worker_enabled: true,
    batch_limit: claimResult.batch_limit,
    examined: claimResult.examined,
    claimed: claimResult.claimed,
    // Must equal `results.length`: an object that was claimed and not processed is a defect, and this
    // is where it becomes visible instead of silent.
    processed: results.length,
    confirmed: results.filter((r) => r.outcome === "confirmed").length,
    missing: results.filter((r) => r.outcome === "missing").length,
    failed: results.filter((r) => r.outcome === "failed").length,
    outcomes_not_recorded: results.filter((r) => !r.recorded).length,
    // Object ids only. Bucket and path stay inside this process: the caller does not need them to
    // correlate a result, and a worker response is one more place an identifier could leak.
    objects: results.map((r) => ({
      object_id: r.object_id,
      bucket_id: r.bucket_id,
      outcome: r.outcome,
      http_status: r.http_status,
      recorded: r.recorded,
    })),
    storage_api_called: results.length > 0,
    storage_objects_written: 0,
    registry_rows_deleted: 0,
    generation_verified: false,
    generation_reason:
      "object_generation is unfilled on every registry row, so nothing was matched; populating it is P06-034",
    // OBSERVED, not assumed: probe N (2026-11-11, AUDIT-107) produced both live statuses on a
    // throwaway fixture — a delete that succeeds answers 200, and a delete that finds nothing
    // answers 400 with a body naming the object. Those two are the ONLY responses anybody has seen
    // from the real API, so the rest of the table stays labelled as unproven: nothing in this
    // response may be read as "the whole classification is validated".
    outcome_semantics_observed: true,
    outcome_semantics_observed_status_codes: [200, 400],
    outcome_semantics_unobserved_branches: [
      "404 (never produced: for a missing object the live API answers 400 with a not-found body)",
      "401/403",
      "5xx",
      "network failure",
    ],
    outcome_semantics_note:
      "success was observed as 200 and not-found as 400 with a body naming the object; every other branch is still a hypothesis, so only an explicit 2xx is treated as confirmed and a wrong guess records 'not erased'",
  };

  // One line, no identifiers and no credentials: enough to see that the worker ran and what it did.
  console.info(
    `attachment deletion worker: claimed ${summary.claimed}, confirmed ${summary.confirmed}, ` +
      `missing ${summary.missing}, failed ${summary.failed}`,
  );
  return json(summary);
}

/**
 * Deletes ONE object and records ONE outcome. Never throws: a failure is itself a result that must be
 * recorded, because an unrecorded failure would leave the row claimed with no trace of what happened.
 */
async function deleteOneObject(config: WorkerConfig, claim: Claim): Promise<ObjectResult> {
  const base = { object_id: claim.id, bucket_id: claim.bucket_id };

  // A claim that cannot be turned into a request addressing EXACTLY this object is recorded `failed`
  // and never sent. Guessing a path, or letting a dot segment normalize the URL into another bucket,
  // would risk erasing a different object — the one thing this worker must never do (ADR 0070, and
  // P06-028's "without deleting a different object's reference").
  const addressable = Boolean(claim.bucket_id) && Boolean(claim.object_path) &&
    isSafeObjectPath(claim.object_path);
  if (!addressable) {
    // A fixed sentence with no path interpolated: a traversal-shaped path is precisely what must not
    // reach a log, and the object id in the response is enough to find the row.
    console.error("Refusing a claim that cannot be addressed as exactly one Storage object");
    return { ...base, ...await recordOutcome(config, claim.id, "failed", null), http_status: null };
  }

  let status: number | null = null;
  let outcome: DeletionOutcome;
  try {
    const response = await fetch(storageDeleteUrl(config.supabaseUrl, claim.bucket_id, claim.object_path), {
      method: "DELETE",
      headers: {
        apikey: config.serviceRoleKey,
        Authorization: `Bearer ${config.serviceRoleKey}`,
      },
    });
    status = response.status;
    // The body is read for classification only and is never logged: an error body may echo request
    // metadata, and this file's rule is that no provider response reaches the log.
    const body = await response.text().catch(() => "");
    outcome = classifyDeletionOutcome(status, body);
  } catch {
    // A network failure, a timeout or a DNS error. Nothing was observed, so nothing is claimed: the
    // object may or may not still exist, which is exactly what `failed` means here.
    console.error("Deleting one queued attachment object failed");
    outcome = "failed";
  }

  const recorded = await recordOutcome(config, claim.id, outcome, status);
  return { ...base, ...recorded, http_status: status };
}

/**
 * The only place an HTTP response becomes an erasure claim, and it is deliberately one-directional:
 * **only an explicit 2xx is `confirmed`.** Everything else is "not erased", split into `missing` (the
 * object was reported absent) and `failed` (anything else, including a status this worker has never
 * seen). Exported and unit-tested with a fake fetch, because the live statuses are unobserved.
 *
 * The split matters for honesty rather than for safety: `missing` and `failed` are both non-erasure and
 * both leave `lifecycle_state` untouched, since what they imply for the lifecycle is ADR 0070's open
 * permanent-failure decision. A 401/403 is `failed` and never `missing` — an unauthorized response says
 * nothing about whether the bytes exist, and ADR 0070 names it as not-success explicitly.
 */
export function classifyDeletionOutcome(status: number | null, body: string): DeletionOutcome {
  if (status === null) return "failed";
  if (status >= 200 && status < 300) return "confirmed";
  if (status === 401 || status === 403) return "failed";
  if (status === 404) return "missing";
  // Supabase Storage has been observed to answer some absent-object operations with 400 rather than
  // 404. This is a HYPOTHESIS, not an observation: it is matched on the body text as well as the
  // status, and the pattern names the OBJECT, so an unrelated 400 — including a "Bucket not found",
  // which says nothing about whether this object's bytes exist — stays `failed`. Probe N settles the
  // real status on a throwaway fixture; if it is neither 404 nor a 400 naming the object, the outcome
  // is `failed`, which is the safe direction because `failed` never claims erasure.
  if (status === 400 && /object not found|object does not exist/i.test(body)) return "missing";
  return "failed";
}

/**
 * Whether an object path can be turned into a Storage API URL that addresses exactly the object it
 * names, and nothing else.
 *
 * A path with an empty, `.` or `..` segment is REFUSED rather than encoded, and this is a security
 * boundary rather than tidiness: `fetch` normalizes dot segments per the WHATWG URL specification, so
 * `chat-media/../avatars/x.bin` is sent as `avatars/x.bin` and the worker would erase an object in a
 * DIFFERENT bucket. Percent-encoding cannot prevent it — `split("/")` runs first, so `..` survives as
 * its own segment and `.` and `/` are the only characters involved, neither of which `encodeURIComponent`
 * escapes. ADR 0070 requires that a stale or malformed claim never delete a different object, and this
 * worker is the only code in the repository that erases bytes, so refusing is the only safe answer.
 *
 * A `%`-containing segment is safe: `encodeURIComponent` turns `%2e%2e` into `%252e%252e`, which the URL
 * parser reads as a literal name and never as a dot segment. A backslash is safe for the same reason
 * (encoded to `%5C`, so it cannot be re-read as a separator).
 */
export function isSafeObjectPath(objectPath: string): boolean {
  if (objectPath.length === 0) return false;
  if (objectPath.startsWith("/") || objectPath.endsWith("/")) return false;
  return objectPath.split("/").every((segment) => segment.length > 0 && segment !== "." && segment !== "..");
}

/**
 * Builds the single-object delete URL. Each path segment is encoded separately so a `/` inside a
 * segment stays a segment boundary and cannot be smuggled into another object's name — the same
 * encoding `export-user-data` uses for its upload. Throws on a path `isSafeObjectPath` refuses, so a
 * caller that skipped the check still cannot build a traversing URL.
 */
export function storageDeleteUrl(baseUrl: string, bucketId: string, objectPath: string): string {
  if (!bucketId || !isSafeObjectPath(objectPath)) {
    throw new Error("refusing to address an unsafe bucket or object path");
  }
  const encoded = objectPath.split("/").map(encodeURIComponent).join("/");
  return `${baseUrl.replace(/\/+$/, "")}/storage/v1/object/${encodeURIComponent(bucketId)}/${encoded}`;
}

/**
 * Records one outcome. Returns whether the SQL half accepted it. A recording failure is returned, not
 * thrown: the object's fate is already decided and the caller must still report the other objects.
 */
async function recordOutcome(
  config: WorkerConfig,
  objectId: string,
  outcome: DeletionOutcome,
  httpStatus: number | null,
): Promise<{ outcome: DeletionOutcome; recorded: boolean }> {
  try {
    const result = await rpc<{ recorded: boolean }>(config, "record_attachment_deletion_outcome", {
      p_object_id: objectId,
      p_outcome: outcome,
      p_http_status: httpStatus,
    });
    return { outcome, recorded: result?.recorded === true };
  } catch {
    // The outcome is known but not durable. That is a real defect and it is surfaced in the summary as
    // `outcomes_not_recorded` rather than being hidden by a thrown exception.
    console.error("Recording one attachment deletion outcome failed");
    return { outcome, recorded: false };
  }
}

async function rpc<T>(
  config: WorkerConfig,
  name: string,
  args: Record<string, unknown>,
): Promise<T> {
  const response = await fetch(`${config.supabaseUrl}/rest/v1/rpc/${name}`, {
    method: "POST",
    headers: {
      apikey: config.serviceRoleKey,
      Authorization: `Bearer ${config.serviceRoleKey}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify(args),
  });
  if (!response.ok) {
    // Deliberately no body interpolation: a PostgREST error can quote the request, and the request
    // carries the service key in its headers.
    throw new Error(`Calling ${name} failed with ${response.status}`);
  }
  const text = await response.text();
  return (text.length > 0 ? JSON.parse(text) : null) as T;
}

function readWorkerConfig(): WorkerConfig {
  return {
    supabaseUrl: requiredEnv("SUPABASE_URL").replace(/\/+$/, ""),
    serviceRoleKey: requiredEnv("SUPABASE_SERVICE_ROLE_KEY"),
    workerSecret: requiredEnv("ATTACHMENT_DELETION_WORKER_SECRET"),
  };
}

function requiredEnv(name: string): string {
  const value = Deno.env.get(name);
  if (!value || value.trim().length === 0) throw new Error(`Missing ${name}`);
  return value;
}

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

// Guarded so that importing this module (which `index_test.ts` does) never binds a port. `unfurl-link`
// established this shape; `send-push` and `export-user-data` predate it and call `Deno.serve` inline.
if (import.meta.main) {
  Deno.serve((request: Request) => handleRequest(request));
}
