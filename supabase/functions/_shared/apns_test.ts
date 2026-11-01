// Copyright MetoChat contributors.
// APNs provider auth and wire tests with a fake fetch: no Apple endpoint is contacted.

import { deepEqual, equal, match, ok } from "node:assert/strict";
import { sendToDevice } from "./apns.ts";
import type { ApnsConfig } from "./config.ts";
import type { PushNotification } from "./push.ts";

function toPem(der: Uint8Array): string {
  const base64 = btoa(
    Array.from(der, (byte) => String.fromCharCode(byte)).join(""),
  );
  return `-----BEGIN PRIVATE KEY-----\n${base64}\n-----END PRIVATE KEY-----`;
}

function decodeBase64Url(segment: string): Uint8Array<ArrayBuffer> {
  const base64 = segment.replace(/-/g, "+").replace(/_/g, "/")
    .padEnd(Math.ceil(segment.length / 4) * 4, "=");
  const binary = atob(base64);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return bytes;
}

const notification: PushNotification = {
  title: "MetoChat",
  body: "New encrypted message",
  data: { conversation_id: "test-conversation" },
  collapseKey: "test-conversation",
  badge: 3,
};

Deno.test("APNs sends exactly one request with a verifiable ES256 provider token", async () => {
  const keys = await crypto.subtle.generateKey(
    { name: "ECDSA", namedCurve: "P-256" },
    true,
    ["sign", "verify"],
  );
  const config: ApnsConfig = {
    keyP8: toPem(
      new Uint8Array(await crypto.subtle.exportKey("pkcs8", keys.privateKey)),
    ),
    keyId: "APNS123456",
    teamId: "TEAM123456",
    bundleId: "com.metochat.test",
    environment: "sandbox",
  };
  const token = "cafebabe";
  const calls: Array<{ url: string; init: RequestInit }> = [];
  const originalFetch = globalThis.fetch;
  globalThis.fetch = (
    input: RequestInfo | URL,
    init?: RequestInit,
  ): Promise<Response> => {
    calls.push({ url: String(input), init: init ?? {} });
    return Promise.resolve(new Response(null, { status: 200 }));
  };
  try {
    equal(await sendToDevice(config, token, notification), "sent");
    equal(calls.length, 1);
    equal(calls[0].url, `https://api.sandbox.push.apple.com/3/device/${token}`);
    const headers = calls[0].init.headers as Record<string, string>;
    equal(headers["apns-topic"], config.bundleId);
    equal(headers["apns-push-type"], "alert");
    match(headers.authorization, /^bearer [\w.-]+$/);
    const segments = headers.authorization.slice("bearer ".length).split(".");
    equal(segments.length, 3);
    deepEqual(
      JSON.parse(new TextDecoder().decode(decodeBase64Url(segments[0]))),
      { alg: "ES256", typ: "JWT", kid: config.keyId },
    );
    const claims = JSON.parse(
      new TextDecoder().decode(decodeBase64Url(segments[1])),
    );
    equal(claims.iss, config.teamId);
    equal("exp" in claims, false);
    ok(Math.abs(claims.iat - Math.floor(Date.now() / 1000)) < 5);
    const signature = decodeBase64Url(segments[2]);
    equal(signature.length, 64);
    ok(
      await crypto.subtle.verify(
        { name: "ECDSA", hash: "SHA-256" },
        keys.publicKey,
        signature,
        new TextEncoder().encode(`${segments[0]}.${segments[1]}`),
      ),
    );
    deepEqual(JSON.parse(calls[0].init.body as string), {
      aps: {
        alert: { title: notification.title, body: notification.body },
        sound: "default",
        badge: 3,
        "thread-id": "test-conversation",
      },
      conversation_id: "test-conversation",
    });
  } finally {
    globalThis.fetch = originalFetch;
  }
});

Deno.test("an invalid APNs private key fails before any network request", async () => {
  const config: ApnsConfig = {
    keyP8: "not-a-PEM",
    keyId: "INVALIDKEY",
    teamId: "INVALIDTEAM",
    bundleId: "com.metochat.test",
    environment: "production",
  };
  let attempts = 0;
  const originalFetch = globalThis.fetch;
  const originalError = console.error;
  globalThis.fetch = (): Promise<Response> => {
    attempts++;
    return Promise.resolve(new Response(null, { status: 200 }));
  };
  console.error = () => {}; // The expected auth failure must not clutter the test output.
  try {
    equal(await sendToDevice(config, "cafebabe", notification), "failed");
    equal(attempts, 0);
  } finally {
    globalThis.fetch = originalFetch;
    console.error = originalError;
  }
});
