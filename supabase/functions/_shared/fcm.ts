// Copyright MetoChat contributors.
// Firebase Cloud Messaging HTTP v1.
//
// Android installations are targeted by their **Firebase Installation ID** (FID), the identifier the
// FCM Android SDK reports through `FirebaseMessagingService.onRegistered` (firebase-messaging
// 25.1+); the deprecated registration token flow is not used. Messages are **data only**: the app
// builds the notification itself, so it can open the right chat, hide it while the conversation is
// on screen and keep the wording under one roof. A silent message (`PushNotification.silent`)
// carries data only and travels with normal priority.

import type { FcmConfig } from "./config.ts";
import { signJwt } from "./jwt.ts";
import type { PushNotification, PushResult } from "./push.ts";

interface AccessToken {
  value: string;
  expiresAt: number;
}

let cachedToken: AccessToken | null = null;

export async function sendToInstallation(
  config: FcmConfig,
  installationId: string,
  notification: PushNotification,
): Promise<PushResult> {
  let accessToken: string;
  try {
    accessToken = await accessTokenFor(config);
  } catch {
    // OAuth failures may include a provider response with credentials or account metadata.
    console.error("FCM authorization failed");
    return "failed";
  }

  const response = await fetch(`https://fcm.googleapis.com/v1/projects/${config.projectId}/messages:send`, {
    method: "POST",
    headers: {
      Authorization: `Bearer ${accessToken}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify({
      message: {
        fid: installationId,
        data: notification.silent
          ? { ...notification.data, badge: `${notification.badge}` }
          : {
            ...notification.data,
            title: notification.title,
            body: notification.body,
            badge: `${notification.badge}`,
          },
        android: notification.silent
          // Nothing to show: a normal-priority message is delivered when the device is awake and
          // never spends the app's high-priority quota on a notification nobody sees.
          ? { priority: "normal", ttl: "300s", collapse_key: notification.collapseKey }
          : {
            // Data messages wake a backgrounded app only with high priority.
            priority: "high",
            ttl: "600s",
            collapse_key: notification.collapseKey,
          },
      },
    }),
  });

  if (response.ok) return "sent";

  const detail = await response.text();
  if (response.status === 404 || detail.includes("UNREGISTERED")) {
    // Never log the installation ID or a provider response that might repeat its token.
    console.warn(`FCM rejected a retired installation (${response.status})`);
    return "invalid";
  }
  // 400 INVALID_ARGUMENT is a problem with the *request* — a payload field, the project, the key —
  // not with the installation. The device stays registered, so fixing the request is enough; only a
  // gone installation (404 / UNREGISTERED) retires the row.

  console.error(`FCM send failed with status ${response.status}`);
  return "failed";
}

/** Google access tokens live for an hour; the function caches one per instance. */
async function accessTokenFor(config: FcmConfig): Promise<string> {
  const now = Date.now();
  if (cachedToken && cachedToken.expiresAt > now + 60_000) return cachedToken.value;

  const assertion = await signJwt({
    algorithm: "RS256",
    privateKeyPem: config.privateKey,
    claims: {
      iss: config.clientEmail,
      scope: "https://www.googleapis.com/auth/firebase.messaging",
      aud: "https://oauth2.googleapis.com/token",
    },
    lifetimeSeconds: 3600,
  });

  const response = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion,
    }).toString(),
  });
  if (!response.ok) {
    throw new Error(`${response.status}: ${await response.text()}`);
  }

  const body = await response.json() as { access_token?: string; expires_in?: number };
  if (!body.access_token) throw new Error("The token response has no access_token");

  cachedToken = {
    value: body.access_token,
    expiresAt: now + (body.expires_in ?? 3600) * 1000,
  };
  return cachedToken.value;
}
