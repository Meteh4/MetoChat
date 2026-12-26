// Copyright MetoChat contributors.
// JWS signing for the two push providers: RS256 for the Google service account that authorizes the
// FCM HTTP v1 API, ES256 for the Apple push key.

import { base64UrlEncode, base64UrlEncodeJson, pemToDer } from "./base64.ts";

export type JwtAlgorithm = "RS256" | "ES256";

/**
 * Signs a compact JWS. `keyId` goes into the header as `kid` (Apple requires it; Google's OAuth
 * assertion must not carry one).
 *
 * @param lifetimeSeconds how long the token stays valid (`exp`); `null` omits the claim, which is
 *   what Apple's provider token looks like (it must not expire, the sender rotates it instead).
 */
export async function signJwt(options: {
  algorithm: JwtAlgorithm;
  privateKeyPem: string;
  claims: Record<string, unknown>;
  keyId?: string;
  lifetimeSeconds: number | null;
}): Promise<string> {
  const issuedAt = Math.floor(Date.now() / 1000);
  const header: Record<string, unknown> = {
    alg: options.algorithm,
    typ: "JWT",
  };
  if (options.keyId) header.kid = options.keyId;

  const encoder = new TextEncoder();
  const signingInput = `${base64UrlEncodeJson(header)}.${
    base64UrlEncodeJson({
      ...options.claims,
      iat: issuedAt,
      ...(options.lifetimeSeconds === null
        ? {}
        : { exp: issuedAt + options.lifetimeSeconds }),
    })
  }`;

  const key = await crypto.subtle.importKey(
    "pkcs8",
    pemToDer(options.privateKeyPem),
    options.algorithm === "RS256"
      ? { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }
      : { name: "ECDSA", namedCurve: "P-256" },
    false,
    ["sign"],
  );

  const signature = new Uint8Array(
    options.algorithm === "RS256"
      ? await crypto.subtle.sign(
        "RSASSA-PKCS1-v1_5",
        key,
        encoder.encode(signingInput),
      )
      : await crypto.subtle.sign(
        { name: "ECDSA", hash: "SHA-256" },
        key,
        encoder.encode(signingInput),
      ),
  );
  // WebCrypto's ECDSA result is the fixed-width P1363 r||s encoding (RFC 7518 §3.4):
  // exactly what ES256 JWS requires. DER-decoding it rejects valid APNs provider tokens.
  // Reject nonconforming runtimes instead of sending an invalid token to Apple.
  if (options.algorithm === "ES256" && signature.length !== 64) {
    throw new Error("Unexpected ES256 signature length");
  }

  return `${signingInput}.${base64UrlEncode(signature)}`;
}
