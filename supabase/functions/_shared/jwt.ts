// Copyright MetoChat contributors.
// JWS signing for the two push providers: RS256 for the Google service account that authorizes the
// FCM HTTP v1 API, ES256 for the Apple push key.

import { base64UrlEncode, base64UrlEncodeJson, concatBytes, pemToDer } from "./base64.ts";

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
  const header: Record<string, unknown> = { alg: options.algorithm, typ: "JWT" };
  if (options.keyId) header.kid = options.keyId;

  const encoder = new TextEncoder();
  const signingInput = `${base64UrlEncodeJson(header)}.${base64UrlEncodeJson({
    ...options.claims,
    iat: issuedAt,
    ...(options.lifetimeSeconds === null ? {} : { exp: issuedAt + options.lifetimeSeconds }),
  })}`;

  const key = await crypto.subtle.importKey(
    "pkcs8",
    pemToDer(options.privateKeyPem),
    options.algorithm === "RS256"
      ? { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }
      : { name: "ECDSA", namedCurve: "P-256" },
    false,
    ["sign"],
  );

  const signature = options.algorithm === "RS256"
    ? new Uint8Array(await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, encoder.encode(signingInput)))
    : derToRawSignature(
      new Uint8Array(await crypto.subtle.sign({ name: "ECDSA", hash: "SHA-256" }, key, encoder.encode(signingInput))),
    );

  return `${signingInput}.${base64UrlEncode(signature)}`;
}

/** P-256 coordinates are 32 bytes each. */
const COORDINATE_BYTES = 32;

/**
 * WebCrypto returns ECDSA signatures in DER (`SEQUENCE { INTEGER r, INTEGER s }`), JWS expects the
 * fixed-size `r || s` concatenation.
 */
function derToRawSignature(der: Uint8Array): Uint8Array {
  let offset = 0;
  if (der[offset++] !== 0x30) throw new Error("Unexpected ECDSA signature: no SEQUENCE");
  offset += lengthBytes(der, offset).sizeBytes;

  const readInteger = (): Uint8Array => {
    if (der[offset++] !== 0x02) throw new Error("Unexpected ECDSA signature: no INTEGER");
    const { size, sizeBytes } = lengthBytes(der, offset);
    const value = der.slice(offset + sizeBytes, offset + sizeBytes + size);
    offset += sizeBytes + size;
    // DER integers are signed: a leading zero keeps a high bit from meaning "negative".
    return value.length > COORDINATE_BYTES && value[0] === 0 ? value.slice(1) : value;
  };

  return concatBytes(padCoordinate(readInteger()), padCoordinate(readInteger()));
}

function lengthBytes(der: Uint8Array, offset: number): { size: number; sizeBytes: number } {
  const first = der[offset];
  if (first < 0x80) return { size: first, sizeBytes: 1 };

  const count = first & 0x7f;
  let size = 0;
  for (let index = 0; index < count; index++) size = (size << 8) | der[offset + 1 + index];
  return { size, sizeBytes: 1 + count };
}

function padCoordinate(value: Uint8Array): Uint8Array {
  if (value.length === COORDINATE_BYTES) return value;
  if (value.length > COORDINATE_BYTES) throw new Error("Unexpected ECDSA signature: coordinate too long");

  const padded = new Uint8Array(COORDINATE_BYTES);
  padded.set(value, COORDINATE_BYTES - value.length);
  return padded;
}
