// Copyright MetoChat contributors.
// Apple Push Notification service, HTTP/2 with the team's `.p8` key.
//
// iOS installations are targeted by their APNs device token (hex, as the app receives it in
// `didRegisterForRemoteNotificationsWithDeviceToken`). Unlike Android, the payload carries the
// visible alert: iOS shows it without waking the app, which is exactly what a backgrounded app
// needs. Whether a push that arrives while the app is on screen is shown is decided by the app's
// notification delegate (the chat on screen stays quiet, ADR 0023). A silent push
// (`PushNotification.silent`) is a background push: no alert, the app acts on the data.

import type { ApnsConfig } from "./config.ts";
import { signJwt } from "./jwt.ts";
import type { PushNotification, PushResult } from "./push.ts";

/** Apple rejects provider tokens older than an hour and asks for a refresh every 20–60 minutes. */
const TOKEN_LIFETIME_SECONDS = 50 * 60;

interface ProviderToken {
  value: string;
  createdAt: number;
  teamId: string;
  keyId: string;
  keyP8: string;
}

let cachedToken: ProviderToken | null = null;

/** Build the APNs wire without ever adding plaintext or a media key. */
export function apnsPayload(notification: PushNotification): Record<string, unknown> {
  if (notification.silent) {
    return { aps: { "content-available": 1, badge: notification.badge }, ...notification.data };
  }
  const isMessage = notification.data.type === "message" || notification.data.type === "mention";
  const base = {
    aps: {
      alert: { title: notification.title, body: notification.body },
      sound: "default",
      badge: notification.badge,
      "thread-id": notification.collapseKey,
      ...(isMessage ? { "mutable-content": 1 } : {}),
    },
    ...notification.data,
  };
  if (!isMessage || !notification.sealedMessage) return base;
  // APNs rejects a payload over 4096 bytes. Long messages still get the original generic alert.
  const rich = { ...base, sealed_message: notification.sealedMessage };
  return new TextEncoder().encode(JSON.stringify(rich)).byteLength <= 4096 ? rich : base;
}

export async function sendToDevice(
  config: ApnsConfig,
  deviceToken: string,
  notification: PushNotification,
): Promise<PushResult> {
  let providerToken: string;
  try {
    providerToken = await providerTokenFor(config);
  } catch {
    // A signing/provider failure must not put credentials or token data into Edge logs.
    console.error("APNs authorization failed");
    return "failed";
  }

  const host = config.environment === "sandbox"
    ? "api.sandbox.push.apple.com"
    : "api.push.apple.com";
  const response = await fetch(`https://${host}/3/device/${deviceToken}`, {
    method: "POST",
    headers: notification.silent
      ? {
        authorization: `bearer ${providerToken}`,
        "apns-topic": config.bundleId,
        // A background push: iOS wakes the app briefly (it needs the `remote-notification`
        // background mode) and shows nothing. Apple requires priority 5 for this type.
        "apns-push-type": "background",
        "apns-priority": "5",
        "apns-expiration": `${Math.floor(Date.now() / 1000) + 300}`,
      }
      : {
        authorization: `bearer ${providerToken}`,
        "apns-topic": config.bundleId,
        "apns-push-type": "alert",
        "apns-priority": "10",
        // A stale message is worse than no message; Apple may drop it after this window.
        "apns-expiration": `${Math.floor(Date.now() / 1000) + 600}`,
        "apns-collapse-id": notification.collapseKey,
      },
    body: JSON.stringify(apnsPayload(notification)),
  });

  if (response.ok) return "sent";

  const detail = await response.text();
  if (
    response.status === 410 || detail.includes("BadDeviceToken") ||
    detail.includes("Unregistered")
  ) {
    console.warn(`APNs rejected a retired device (${response.status})`);
    return "invalid";
  }

  console.error(`APNs send failed with status ${response.status}`);
  return "failed";
}

async function providerTokenFor(config: ApnsConfig): Promise<string> {
  const now = Date.now();
  if (
    cachedToken && cachedToken.teamId === config.teamId &&
    cachedToken.keyId === config.keyId && cachedToken.keyP8 === config.keyP8 &&
    now - cachedToken.createdAt < TOKEN_LIFETIME_SECONDS * 1000
  ) return cachedToken.value;

  const value = await signJwt({
    algorithm: "ES256",
    privateKeyPem: config.keyP8,
    keyId: config.keyId,
    claims: { iss: config.teamId },
    // Apple's provider token has no `exp`; rotating it on time is the sender's job.
    lifetimeSeconds: null,
  });
  cachedToken = {
    value,
    createdAt: now,
    teamId: config.teamId,
    keyId: config.keyId,
    keyP8: config.keyP8,
  };
  return value;
}
