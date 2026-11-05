// Copyright MetoChat contributors.
// Regression tests for WebCrypto PKCS#8 key import and RSA JWT signing.

import { deepEqual, equal, ok } from "node:assert/strict";
import { pemToDer } from "./base64.ts";
import { signJwt } from "./jwt.ts";

function toPem(der: Uint8Array): string {
  const base64 = btoa(
    Array.from(der, (byte) => String.fromCharCode(byte)).join(""),
  );
  const lines = base64.match(/.{1,64}/g) ?? [];
  return ["-----BEGIN PRIVATE KEY-----", ...lines, "-----END PRIVATE KEY-----"]
    .join("\n");
}

function decodeBase64Url(value: string): Uint8Array<ArrayBuffer> {
  const base64 = value.replace(/-/g, "+").replace(/_/g, "/").padEnd(
    Math.ceil(value.length / 4) * 4,
    "=",
  );
  const binary = atob(base64);
  const bytes = new Uint8Array(new ArrayBuffer(binary.length));
  for (let index = 0; index < binary.length; index++) {
    bytes[index] = binary.charCodeAt(index);
  }
  return bytes;
}

Deno.test("pemToDer returns ArrayBuffer-backed EC key bytes accepted by WebCrypto", async () => {
  const keyPair = await crypto.subtle.generateKey(
    { name: "ECDSA", namedCurve: "P-256" },
    true,
    ["sign", "verify"],
  );
  const exported = new Uint8Array(
    await crypto.subtle.exportKey("pkcs8", keyPair.privateKey),
  );
  const der = pemToDer(toPem(exported));

  deepEqual(der, exported);
  ok(der.buffer instanceof ArrayBuffer);
  const imported = await crypto.subtle.importKey(
    "pkcs8",
    der,
    { name: "ECDSA", namedCurve: "P-256" },
    false,
    ["sign"],
  );
  const message = new TextEncoder().encode("PKCS#8 key import");
  const signature = await crypto.subtle.sign(
    { name: "ECDSA", hash: "SHA-256" },
    imported,
    message,
  );
  ok(
    await crypto.subtle.verify(
      { name: "ECDSA", hash: "SHA-256" },
      keyPair.publicKey,
      signature,
      message,
    ),
  );
});

Deno.test("signJwt produces an RFC 7518 ES256 token for APNs", async () => {
  const keys = await crypto.subtle.generateKey(
    { name: "ECDSA", namedCurve: "P-256" },
    true,
    ["sign", "verify"],
  );
  const privateKeyPem = toPem(
    new Uint8Array(await crypto.subtle.exportKey("pkcs8", keys.privateKey)),
  );
  const jwt = await signJwt({
    algorithm: "ES256",
    privateKeyPem,
    keyId: "TESTKEY123",
    claims: { iss: "TESTTEAM123" },
    lifetimeSeconds: null,
  });
  const segments = jwt.split(".");
  equal(segments.length, 3);
  deepEqual(
    JSON.parse(new TextDecoder().decode(decodeBase64Url(segments[0]))),
    { alg: "ES256", typ: "JWT", kid: "TESTKEY123" },
  );
  const payload = JSON.parse(
    new TextDecoder().decode(decodeBase64Url(segments[1])),
  );
  equal(payload.iss, "TESTTEAM123");
  equal(typeof payload.iat, "number");
  equal("exp" in payload, false);
  const signature = decodeBase64Url(segments[2]);
  equal(signature.length, 64, "ES256 JWS uses raw P-256 r||s, not DER");
  ok(
    await crypto.subtle.verify(
      { name: "ECDSA", hash: "SHA-256" },
      keys.publicKey,
      signature,
      new TextEncoder().encode(`${segments[0]}.${segments[1]}`),
    ),
  );
});

Deno.test("signJwt produces a verifiable RS256 token from a PEM key", async () => {
  const keyPair = await crypto.subtle.generateKey(
    {
      name: "RSASSA-PKCS1-v1_5",
      modulusLength: 2048,
      publicExponent: new Uint8Array([1, 0, 1]),
      hash: "SHA-256",
    },
    true,
    ["sign", "verify"],
  );
  const privateKeyPem = toPem(
    new Uint8Array(await crypto.subtle.exportKey("pkcs8", keyPair.privateKey)),
  );
  const jwt = await signJwt({
    algorithm: "RS256",
    privateKeyPem,
    claims: { iss: "test-service" },
    lifetimeSeconds: 3600,
  });

  const segments = jwt.split(".");
  equal(segments.length, 3);
  deepEqual(
    JSON.parse(new TextDecoder().decode(decodeBase64Url(segments[0]))),
    { alg: "RS256", typ: "JWT" },
  );
  const payload = JSON.parse(
    new TextDecoder().decode(decodeBase64Url(segments[1])),
  );
  equal(payload.iss, "test-service");
  equal(typeof payload.iat, "number");
  equal(payload.exp, payload.iat + 3600);
  ok(
    await crypto.subtle.verify(
      "RSASSA-PKCS1-v1_5",
      keyPair.publicKey,
      decodeBase64Url(segments[2]),
      new TextEncoder().encode(`${segments[0]}.${segments[1]}`),
    ),
  );
});
