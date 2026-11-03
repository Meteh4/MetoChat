// Isolated provider-error logging tests. No live push provider or user token is used.
// Run: node --experimental-transform-types supabase/functions/send-push/provider_errors.test.mjs
import assert from "node:assert/strict";
import { generateKeyPairSync } from "node:crypto";
import { sendToInstallation } from "../_shared/fcm.ts";
import { sendToDevice } from "../_shared/apns.ts";

const leakedMarker = "fixture-private-token-must-not-be-logged";
const fcmPrivateKey = generateKeyPairSync("rsa", {
  modulusLength: 2048,
  privateKeyEncoding: { type: "pkcs8", format: "pem" },
  publicKeyEncoding: { type: "spki", format: "pem" },
}).privateKey;
const apnsPrivateKey = generateKeyPairSync("ec", {
  namedCurve: "prime256v1",
  privateKeyEncoding: { type: "pkcs8", format: "pem" },
  publicKeyEncoding: { type: "spki", format: "pem" },
}).privateKey;
const alert = {
  title: "MetoChat", body: "New encrypted message", badge: 1,
  data: { type: "message", protocol: "mls" }, collapseKey: "conversation:fixture",
};
const fcm = {
  clientEmail: "fixture@project.invalid", privateKey: fcmPrivateKey, projectId: "fixture",
};
const apns = {
  keyP8: apnsPrivateKey, keyId: "fixture", teamId: "fixture",
  bundleId: "com.metochat.fixture", environment: "sandbox",
};
const originalFetch = globalThis.fetch;
const originalError = console.error;
const originalWarn = console.warn;
const logs = [];
let providerStatus = 400;
try {
  console.error = (...args) => { logs.push(args.join(" ")); };
  console.warn = (...args) => { logs.push(args.join(" ")); };
  globalThis.fetch = async (input) => {
    const url = new URL(input);
    if (url.hostname === "oauth2.googleapis.com") {
      return Response.json({ access_token: "fixture-access-token", expires_in: 3600 });
    }
    if (url.hostname === "fcm.googleapis.com" || url.hostname.endsWith("push.apple.com")) {
      return Response.json({ error: leakedMarker }, { status: providerStatus });
    }
    throw new Error("Unexpected provider URL");
  };
  assert.equal(await sendToInstallation(fcm, leakedMarker, alert), "failed");
  providerStatus = 404;
  assert.equal(await sendToInstallation(fcm, leakedMarker, alert), "invalid");
  providerStatus = 403;
  assert.equal(await sendToDevice(apns, leakedMarker, alert), "failed");
  providerStatus = 410;
  assert.equal(await sendToDevice(apns, leakedMarker, alert), "invalid");
  const providerLogs = logs.filter((line) => /^(FCM|APNs) /.test(line));
  assert.equal(providerLogs.length, 4,
    providerLogs.map((line) => line.replaceAll(leakedMarker, "[redacted]")).join("\n"));
  assert.equal(providerLogs.some((line) => line.includes(leakedMarker)), false,
    "provider response and installation token must never reach logs");
  assert.equal(providerLogs.some((line) => line.includes("fixture-access-token")), false);
} finally {
  globalThis.fetch = originalFetch;
  console.error = originalError;
  console.warn = originalWarn;
}
console.log("FCM and APNs provider error logs hide tokens and responses");
