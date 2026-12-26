// Copyright MetoChat contributors.
// Secrets of the push function. Everything is optional: a provider without configuration is
// skipped, so a project that only uses Android push does not need an Apple key (and the other way
// around). The database half of the setup lives in `20261016120000_notifications.sql`.

export interface FcmConfig {
  clientEmail: string;
  privateKey: string;
  projectId: string;
}

export interface ApnsConfig {
  keyP8: string;
  keyId: string;
  teamId: string;
  /** The app's bundle id: APNs needs it as the `apns-topic` of every request. */
  bundleId: string;
  /** `sandbox` targets `api.sandbox.push.apple.com` (Xcode debug builds). */
  environment: "production" | "sandbox";
}

export interface PushConfig {
  restUrl: string;
  serviceRoleKey: string;
  /** Shared secret the database trigger sends; the function never runs without it. */
  webhookSecret: string | null;
  fcm: FcmConfig | null;
  apns: ApnsConfig | null;
}

export function readConfig(): PushConfig {
  return {
    restUrl: requiredEnv("SUPABASE_URL").replace(/\/+$/, ""),
    serviceRoleKey: requiredEnv("SUPABASE_SERVICE_ROLE_KEY"),
    webhookSecret: optionalEnv("PUSH_WEBHOOK_SECRET"),
    fcm: readFcm(optionalEnv("FCM_SERVICE_ACCOUNT")),
    apns: readApns(),
  };
}

function readFcm(raw: string | null): FcmConfig | null {
  if (!raw) return null;

  let parsed: Record<string, unknown>;
  try {
    parsed = JSON.parse(raw) as Record<string, unknown>;
  } catch {
    console.error("FCM_SERVICE_ACCOUNT is not valid JSON; Android push is disabled");
    return null;
  }

  const clientEmail = typeof parsed.client_email === "string" ? parsed.client_email : null;
  const privateKey = typeof parsed.private_key === "string" ? parsed.private_key : null;
  const projectId = typeof parsed.project_id === "string" ? parsed.project_id : null;
  if (!clientEmail || !privateKey || !projectId) {
    console.error("FCM_SERVICE_ACCOUNT is missing client_email, private_key or project_id; Android push is disabled");
    return null;
  }

  return { clientEmail, privateKey, projectId };
}

function readApns(): ApnsConfig | null {
  const keyP8 = optionalEnv("APNS_KEY_P8");
  const keyId = optionalEnv("APNS_KEY_ID");
  const teamId = optionalEnv("APNS_TEAM_ID");
  const bundleId = optionalEnv("APNS_BUNDLE_ID");
  if (!keyP8 || !keyId || !teamId || !bundleId) return null;

  return {
    keyP8,
    keyId,
    teamId,
    bundleId,
    environment: optionalEnv("APNS_ENVIRONMENT") === "sandbox" ? "sandbox" : "production",
  };
}

function requiredEnv(name: string): string {
  const value = Deno.env.get(name);
  if (!value) throw new Error(`${name} is not set`);
  return value;
}

function optionalEnv(name: string): string | null {
  const value = Deno.env.get(name)?.trim();
  return value ? value : null;
}
