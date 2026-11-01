// Copyright MetoChat contributors.
// unfurl-link: Server-side Open Graph / HTML metadata, curated oEmbed & rich media unfurl worker
// with strict multi-layer SSRF protection and privacy-preserving Storage rehosting (ADR 0045).
//
// Security invariants (`security-appsec-engineer`):
//   1. Zero client third-party connections (HTML AND images):
//      - Clients NEVER fetch third-party HTML directly.
//      - `unfurl-link` fetches, magic-byte- & dimension-verifies (`JPEG`, `PNG`, `WebP`, `GIF` at
//        least 64x64 px — never scriptable `image/svg+xml` or 1x1 tracking beacons), and rehosts
//        thumbnails inside the project's own `link-previews` Supabase Storage bucket (capped at
//        2 MiB), so recipient devices NEVER connect to origin servers when rendering cards.
//   2. Zero client spoofing & atomic concurrency safety:
//      - Clients NEVER write `public.messages.link_preview`; `url` and `domain` are derived strictly
//        from the verified final HTTP destination URL (ignoring `<meta property="og:url">`).
//      - `persistMessagePreview` predicates its `PATCH` on `body=eq.<expectedBody>` and
//        `link_preview=is.null` so an in-flight worker can never overwrite a concurrent `edit_message`.
//   3. Positive multi-layer SSRF enforcement on EVERY HTML, API, & image hop:
//      - Protocol allowlist (`https:` / `http:` for pages; `https:` ONLY for subresources & APIs;
//        `https:` -> `http:` redirect downgrades blocked).
//      - Port & authority allowlist (default port 443/80 only; userinfo credentials blocked).
//      - Hostname syntax & policy enforcement (no IP literals, no single-label hosts, no internal/
//        reserved suffixes, never this Supabase host, optional `LINK_PREVIEW_ALLOWED_HOSTS` closed
//        allowlist & `LINK_PREVIEW_BLOCKED_HOSTS` blocklist).
//      - Pre-hop & post-header DNS `A` + `AAAA` Global Unicast verification (defeating 0-TTL DNS
//        rebinding and blocking RFC 1918, loopback, link-local / IMDS 169.254.0.0/16, CGNAT
//        100.64.0.0/10, non-`2000::/3` IPv6, IPv4-mapped IPv6, Teredo, 6to4/NAT64 private embeds).
//      - Fail-closed per-user quota (`consume_link_unfurl_quota`) + in-isolate flight coalescing.

export const FETCH_TIMEOUT_MS = 5_000;
export const IMAGE_FETCH_TIMEOUT_MS = 3_500;
export const OEMBED_FETCH_TIMEOUT_MS = 3_500;
export const MAX_REDIRECTS = 4;
export const MAX_HTML_BYTES = 512 * 1024;
export const MAX_OEMBED_BYTES = 64 * 1024;
export const MAX_IMAGE_BYTES = 2 * 1024 * 1024;
export const MIN_PREVIEW_IMAGE_DIMENSION = 64;
export const MAX_URL_LENGTH = 2_048;
export const MAX_TITLE_LENGTH = 200;
export const MAX_DESCRIPTION_LENGTH = 400;
export const MAX_SITE_NAME_LENGTH = 80;
export const MAX_DOMAIN_LENGTH = 253;
export const READY_CACHE_TTL_SECONDS = 24 * 60 * 60;
export const EMPTY_CACHE_TTL_SECONDS = 60 * 60;
export const RATE_LIMIT_PER_MINUTE = 20;
const LINK_PREVIEWS_BUCKET = "link-previews";

const ALLOWED_PAGE_PROTOCOLS = new Set(["https:", "http:"]);
const ALLOWED_HTML_MIME_TYPES = new Set(["text/html", "application/xhtml+xml"]);
const REDIRECT_STATUSES = new Set([301, 302, 303, 307, 308]);
const BLOCKED_HOST_SUFFIXES = [
  ".localhost",
  ".local",
  ".internal",
  ".home.arpa",
  ".lan",
  ".corp",
  ".intranet",
  ".onion",
  ".invalid",
];
export const LINK_BOT_USER_AGENT =
  "MetoChatLinkPreview/1.0 (compatible; Twitterbot/1.0; +https://metochat.app)";
const UTF8_ENCODER = new TextEncoder();
const inFlightUnfurls = new Map<string, Promise<LinkPreviewPayload | null>>();

/**
 * Optional curated host preset (`LINK_PREVIEW_ALLOWED_HOSTS="@curated"` or `"@curated,metochat.app"`)
 * for restricted enterprise deployments. When `LINK_PREVIEW_ALLOWED_HOSTS` is unset or `"*"`,
 * `unfurl-link` operates in public Global-Unicast web mode (`["*"]`), enforcing full DNS `A`/`AAAA`
 * Global Unicast + scheme/port/authority/magic-byte SSRF protections on every hop across all public
 * websites and CDNs.
 */
export const CURATED_ALLOWED_HOST_PATTERNS: ReadonlyArray<string> = [
  "github.com",
  "*.github.com",
  "githubusercontent.com",
  "*.githubusercontent.com",
  "githubassets.com",
  "*.githubassets.com",
  "ctfassets.net",
  "*.ctfassets.net",
  "gitlab.com",
  "*.gitlab.com",
  "bitbucket.org",
  "*.bitbucket.org",
  "kotlinlang.org",
  "*.kotlinlang.org",
  "jetbrains.com",
  "*.jetbrains.com",
  "android.com",
  "*.android.com",
  "apple.com",
  "*.apple.com",
  "google.com",
  "*.google.com",
  "youtube.com",
  "*.youtube.com",
  "youtu.be",
  "ytimg.com",
  "*.ytimg.com",
  "wikipedia.org",
  "*.wikipedia.org",
  "wikimedia.org",
  "*.wikimedia.org",
  "stackoverflow.com",
  "*.stackoverflow.com",
  "stackexchange.com",
  "*.stackexchange.com",
  "npmjs.com",
  "*.npmjs.com",
  "pypi.org",
  "*.pypi.org",
  "crates.io",
  "docs.rs",
  "supabase.com",
  "*.supabase.com",
  "vercel.com",
  "*.vercel.com",
  "medium.com",
  "*.medium.com",
  "substack.com",
  "*.substack.com",
  "dev.to",
  "news.ycombinator.com",
  "reddit.com",
  "*.reddit.com",
  "redd.it",
  "*.redd.it",
  "redditmedia.com",
  "*.redditmedia.com",
  "x.com",
  "*.x.com",
  "twitter.com",
  "*.twitter.com",
  "fxtwitter.com",
  "*.fxtwitter.com",
  "twimg.com",
  "*.twimg.com",
  "instagram.com",
  "*.instagram.com",
  "cdninstagram.com",
  "*.cdninstagram.com",
  "linkedin.com",
  "*.linkedin.com",
  "spotify.com",
  "*.spotify.com",
  "scdn.co",
  "*.scdn.co",
  "spotifycdn.com",
  "*.spotifycdn.com",
  "vimeo.com",
  "*.vimeo.com",
  "vimeocdn.com",
  "*.vimeocdn.com",
  "tiktok.com",
  "*.tiktok.com",
  "tiktokcdn.com",
  "*.tiktokcdn.com",
  "tiktokcdn-us.com",
  "*.tiktokcdn-us.com",
  "soundcloud.com",
  "*.soundcloud.com",
  "sndcdn.com",
  "*.sndcdn.com",
  "twitch.tv",
  "*.twitch.tv",
  "figma.com",
  "*.figma.com",
  "notion.so",
  "*.notion.so",
  "notion.site",
  "*.notion.site",
  "bbc.com",
  "*.bbc.com",
  "bbc.co.uk",
  "*.bbc.co.uk",
  "nytimes.com",
  "*.nytimes.com",
  "reuters.com",
  "*.reuters.com",
  "theguardian.com",
  "*.theguardian.com",
  "techcrunch.com",
  "*.techcrunch.com",
  "theverge.com",
  "*.theverge.com",
  "arstechnica.com",
  "*.arstechnica.com",
  "aa.com.tr",
  "*.aa.com.tr",
  "trthaber.com",
  "*.trthaber.com",
  "ntv.com.tr",
  "*.ntv.com.tr",
  "example.com",
  "*.example.com",
  "example.org",
  "*.example.org",
];

export const DEFAULT_ALLOWED_HOST_PATTERNS: ReadonlyArray<string> = CURATED_ALLOWED_HOST_PATTERNS;

export interface LinkPreviewPayload {
  url: string;
  domain: string;
  title?: string;
  description?: string;
  site_name?: string;
  image_url?: string;
  image_width?: number;
  image_height?: number;
}

interface ResolvedPreviewImage {
  url: string;
  width?: number;
  height?: number;
}

export interface SniffedImageFormat {
  mimeType: "image/jpeg" | "image/png" | "image/webp" | "image/gif";
  extension: "jpg" | "png" | "webp" | "gif";
  width?: number;
  height?: number;
}

export interface UnfurlConfig {
  supabaseUrl: string;
  serviceRoleKey: string;
  anonKey: string;
  webhookSecret: string | null;
  allowedHostPatterns: string[];
  blockedHostPatterns?: string[];
  selfHostname: string;
}

export interface DnsResolver {
  resolveA(hostname: string): Promise<string[]>;
  resolveAaaa(hostname: string): Promise<string[]>;
}

export interface UnfurlDependencies {
  fetchFn: typeof fetch;
  dns: DnsResolver;
}

interface StoredMessageRow {
  id: string;
  conversation_id: string;
  sender_id: string;
  kind: string;
  body: string | null;
  deleted_at: string | null;
  link_preview: LinkPreviewPayload | null;
  link_preview_suppressed: boolean;
}

interface CacheRow {
  url_hash: string;
  normalized_url: string;
  status: "ready" | "empty";
  preview: LinkPreviewPayload | null;
  expires_at: string;
}

export type SsrfRejectionReason =
  | "invalid_url"
  | "url_too_long"
  | "userinfo_not_allowed"
  | "scheme_not_allowlisted"
  | "port_not_allowlisted"
  | "ip_literal_not_allowed"
  | "internal_host_not_allowed"
  | "host_not_allowlisted"
  | "host_blocked"
  | "dns_resolution_failed"
  | "non_public_ip_blocked"
  | "protocol_downgrade_blocked"
  | "too_many_redirects"
  | "content_type_not_allowlisted";

export class SsrfBlockedError extends Error {
  readonly reason: SsrfRejectionReason;
  constructor(reason: SsrfRejectionReason, detail?: string) {
    super(detail ? `${reason}: ${detail}` : reason);
    this.name = "SsrfBlockedError";
    this.reason = reason;
  }
}

export const defaultDnsResolver: DnsResolver = {
  async resolveA(hostname: string): Promise<string[]> {
    try {
      return await Deno.resolveDns(hostname, "A");
    } catch {
      return [];
    }
  },
  async resolveAaaa(hostname: string): Promise<string[]> {
    try {
      return await Deno.resolveDns(hostname, "AAAA");
    } catch {
      return [];
    }
  },
};

export function parseAllowedHostPatterns(raw: string | undefined | null): string[] {
  const trimmed = raw?.trim() ?? "";
  if (trimmed.length === 0 || trimmed === "*") {
    return ["*"];
  }
  const additive = trimmed.startsWith("+") || trimmed.toLowerCase().startsWith("@curated");
  const source = trimmed.replace(/^@curated\b/i, "").replace(/^[+,]+/, "");
  const parsed = source
    .split(",")
    .map((entry) => entry.trim().toLowerCase().replace(/^\+/, "").replace(/\.+$/, ""))
    .filter((entry) => entry.length > 0);
  if (additive) {
    return Array.from(new Set([...CURATED_ALLOWED_HOST_PATTERNS, ...parsed]));
  }
  return parsed.length > 0 ? parsed : ["*"];
}

export function parseBlockedHostPatterns(raw: string | undefined | null): string[] {
  const trimmed = raw?.trim() ?? "";
  if (trimmed.length === 0) return [];
  return trimmed
    .split(",")
    .map((entry) => entry.trim().toLowerCase().replace(/\.+$/, ""))
    .filter((entry) => entry.length > 0);
}

export function isHostInAllowlist(hostname: string, patterns: string[]): boolean {
  const host = hostname.toLowerCase().replace(/\.+$/, "");
  if (patterns.includes("*")) return true;
  for (const pattern of patterns) {
    if (pattern === host) return true;
    if (pattern.startsWith("*.") && pattern.length > 2) {
      const suffix = pattern.slice(1);
      if (host.endsWith(suffix) && host.length > suffix.length) {
        return true;
      }
    }
  }
  return false;
}

export function parseIpv4(raw: string): number | null {
  const parts = raw.trim().split(".");
  if (parts.length !== 4) return null;
  let value = 0;
  for (const part of parts) {
    if (!/^(?:0|[1-9][0-9]{0,2})$/.test(part)) return null;
    const octet = Number(part);
    if (!Number.isInteger(octet) || octet < 0 || octet > 255) return null;
    value = ((value << 8) | octet) >>> 0;
  }
  return value >>> 0;
}

function inCidr4(ip: number, base: number, prefixBits: number): boolean {
  const mask = prefixBits === 0 ? 0 : (~((1 << (32 - prefixBits)) - 1)) >>> 0;
  return ((ip & mask) >>> 0) === ((base & mask) >>> 0);
}

const RESERVED_IPV4_CIDRS: ReadonlyArray<readonly [number, number]> = [
  [0x00000000, 8],
  [0x0a000000, 8],
  [0x64400000, 10],
  [0x7f000000, 8],
  [0xa9fe0000, 16],
  [0xac100000, 12],
  [0xc0000000, 24],
  [0xc0000200, 24],
  [0xc0586300, 24],
  [0xc0a80000, 16],
  [0xc6120000, 15],
  [0xc6336400, 24],
  [0xcb007100, 24],
  [0xe0000000, 4],
  [0xf0000000, 4],
];

export function isGlobalUnicastIpv4(ip: number): boolean {
  for (const [base, bits] of RESERVED_IPV4_CIDRS) {
    if (inCidr4(ip, base, bits)) return false;
  }
  return true;
}

export function parseIpv6(raw: string): bigint | null {
  const input = raw.trim().toLowerCase();
  if (input.length === 0 || input.includes("%")) return null;

  const doubleColonParts = input.split("::");
  if (doubleColonParts.length > 2) return null;

  const expandGroups = (segment: string, allowTrailingIpv4: boolean): number[] | null => {
    if (segment.length === 0) return [];
    const tokens = segment.split(":");
    const groups: number[] = [];
    for (let i = 0; i < tokens.length; i++) {
      const token = tokens[i];
      if (allowTrailingIpv4 && i === tokens.length - 1 && token.includes(".")) {
        const v4 = parseIpv4(token);
        if (v4 === null) return null;
        groups.push((v4 >>> 16) & 0xffff, v4 & 0xffff);
      } else {
        if (!/^[0-9a-f]{1,4}$/.test(token)) return null;
        groups.push(parseInt(token, 16));
      }
    }
    return groups;
  };

  let hextets: number[];
  if (doubleColonParts.length === 1) {
    const groups = expandGroups(doubleColonParts[0], true);
    if (!groups || groups.length !== 8) return null;
    hextets = groups;
  } else {
    const left = expandGroups(doubleColonParts[0], false);
    const right = expandGroups(doubleColonParts[1], true);
    if (!left || !right) return null;
    const missing = 8 - (left.length + right.length);
    if (missing < 1) return null;
    hextets = [...left, ...new Array<number>(missing).fill(0), ...right];
  }

  let result = 0n;
  for (const group of hextets) {
    result = (result << 16n) | BigInt(group);
  }
  return result;
}

function inCidr6(ip: bigint, base: bigint, prefixBits: number): boolean {
  if (prefixBits === 0) return true;
  const shift = BigInt(128 - prefixBits);
  return (ip >> shift) === (base >> shift);
}

export function isGlobalUnicastIpv6(ip: bigint): boolean {
  if (inCidr6(ip, 0x0064ff9bn << 96n, 96) || inCidr6(ip, 0x0064ff9b0001n << 80n, 48)) {
    const embeddedV4 = Number(ip & 0xffffffffn) >>> 0;
    return isGlobalUnicastIpv4(embeddedV4);
  }
  if ((ip >> 125n) !== 0b001n) {
    return false;
  }
  if (inCidr6(ip, 0x20010000n << 96n, 32)) return false;
  if (inCidr6(ip, 0x200100020000n << 80n, 48)) return false;
  if (inCidr6(ip, 0x20010010n << 96n, 28)) return false;
  if (inCidr6(ip, 0x20010020n << 96n, 28)) return false;
  if (inCidr6(ip, 0x20010db8n << 96n, 32)) return false;
  if ((ip >> 112n) === 0x2002n) {
    const embeddedV4 = Number((ip >> 80n) & 0xffffffffn) >>> 0;
    return isGlobalUnicastIpv4(embeddedV4);
  }
  return true;
}

export function isIpLiteralOrNumericHost(hostname: string): boolean {
  const trimmed = hostname.trim();
  if (trimmed.startsWith("[") || trimmed.endsWith("]")) return true;
  if (parseIpv4(trimmed) !== null) return true;
  if (parseIpv6(trimmed) !== null) return true;
  if (/^(?:0x[0-9a-f]+|[0-9]+)$/i.test(trimmed)) return true;
  if (/^[0-9x.]+$/i.test(trimmed)) return true;
  return false;
}

function readBigEndianU32(bytes: Uint8Array, offset: number): number {
  return (
    ((bytes[offset] << 24) |
      (bytes[offset + 1] << 16) |
      (bytes[offset + 2] << 8) |
      bytes[offset + 3]) >>> 0
  );
}

function readRasterDimensions(
  bytes: Uint8Array,
  mimeType: SniffedImageFormat["mimeType"],
): { width: number; height: number } | null {
  if (mimeType === "image/png") {
    if (
      bytes.byteLength >= 24 &&
      bytes[12] === 0x49 &&
      bytes[13] === 0x48 &&
      bytes[14] === 0x44 &&
      bytes[15] === 0x52
    ) {
      const width = readBigEndianU32(bytes, 16);
      const height = readBigEndianU32(bytes, 20);
      return width > 0 && height > 0 ? { width, height } : null;
    }
    return null;
  }

  if (mimeType === "image/gif") {
    if (bytes.byteLength >= 10) {
      const width = bytes[6] | (bytes[7] << 8);
      const height = bytes[8] | (bytes[9] << 8);
      return width > 0 && height > 0 ? { width, height } : null;
    }
    return null;
  }

  if (mimeType === "image/webp") {
    if (bytes.byteLength < 30) return null;
    const chunk = String.fromCharCode(bytes[12], bytes[13], bytes[14], bytes[15]);
    if (chunk === "VP8 " && bytes[23] === 0x9d && bytes[24] === 0x01 && bytes[25] === 0x2a) {
      const width = (bytes[26] | (bytes[27] << 8)) & 0x3fff;
      const height = (bytes[28] | (bytes[29] << 8)) & 0x3fff;
      return width > 0 && height > 0 ? { width, height } : null;
    }
    if (chunk === "VP8L" && bytes[20] === 0x2f) {
      const packed = readBigEndianU32(
        new Uint8Array([bytes[24], bytes[23], bytes[22], bytes[21]]),
        0,
      );
      const width = (packed & 0x3fff) + 1;
      const height = ((packed >>> 14) & 0x3fff) + 1;
      return width > 0 && height > 0 ? { width, height } : null;
    }
    if (chunk === "VP8X") {
      const width = 1 + (bytes[24] | (bytes[25] << 8) | (bytes[26] << 16));
      const height = 1 + (bytes[27] | (bytes[28] << 8) | (bytes[29] << 16));
      return width > 0 && height > 0 ? { width, height } : null;
    }
    return null;
  }

  // JPEG SOF0..SOF15 marker scan:
  let offset = 2;
  while (offset + 4 < bytes.byteLength) {
    if (bytes[offset] !== 0xff) {
      offset++;
      continue;
    }
    while (offset < bytes.byteLength && bytes[offset] === 0xff) {
      offset++;
    }
    if (offset >= bytes.byteLength) break;
    const marker = bytes[offset++];
    if (marker === 0xd9 || marker === 0xda) break;
    if (marker === 0x01 || (marker >= 0xd0 && marker <= 0xd7)) continue;
    if (offset + 1 >= bytes.byteLength) break;
    const segmentLength = (bytes[offset] << 8) | bytes[offset + 1];
    if (segmentLength < 2) break;
    const isSof = (marker >= 0xc0 && marker <= 0xc3) ||
      (marker >= 0xc5 && marker <= 0xc7) ||
      (marker >= 0xc9 && marker <= 0xcb) ||
      (marker >= 0xcd && marker <= 0xcf);
    if (isSof && offset + 6 < bytes.byteLength) {
      const height = (bytes[offset + 3] << 8) | bytes[offset + 4];
      const width = (bytes[offset + 5] << 8) | bytes[offset + 6];
      return width > 0 && height > 0 ? { width, height } : null;
    }
    offset += segmentLength;
  }
  return null;
}

/**
 * Verifies raster image magic bytes (`JPEG`, `PNG`, `WebP`, `GIF`), rejecting scriptable SVGs, HTML
 * polyglots, mislabelled binary payloads, and sub-64px tracking pixels / tiny favicons.
 */
export function sniffSafeRasterImage(bytes: Uint8Array): SniffedImageFormat | null {
  if (bytes.byteLength < 12) return null;
  let base: SniffedImageFormat | null = null;
  // JPEG: FF D8 FF
  if (bytes[0] === 0xff && bytes[1] === 0xd8 && bytes[2] === 0xff) {
    base = { mimeType: "image/jpeg", extension: "jpg" };
  } else if (
    // PNG: 89 50 4E 47 0D 0A 1A 0A
    bytes[0] === 0x89 &&
    bytes[1] === 0x50 &&
    bytes[2] === 0x4e &&
    bytes[3] === 0x47 &&
    bytes[4] === 0x0d &&
    bytes[5] === 0x0a &&
    bytes[6] === 0x1a &&
    bytes[7] === 0x0a
  ) {
    base = { mimeType: "image/png", extension: "png" };
  } else if (
    // GIF87a / GIF89a: 47 49 46 38 (37|39) 61
    bytes[0] === 0x47 &&
    bytes[1] === 0x49 &&
    bytes[2] === 0x46 &&
    bytes[3] === 0x38 &&
    (bytes[4] === 0x37 || bytes[4] === 0x39) &&
    bytes[5] === 0x61
  ) {
    base = { mimeType: "image/gif", extension: "gif" };
  } else if (
    // WebP: RIFF....WEBP
    bytes[0] === 0x52 &&
    bytes[1] === 0x49 &&
    bytes[2] === 0x46 &&
    bytes[3] === 0x46 &&
    bytes[8] === 0x57 &&
    bytes[9] === 0x45 &&
    bytes[10] === 0x42 &&
    bytes[11] === 0x50
  ) {
    base = { mimeType: "image/webp", extension: "webp" };
  }

  if (!base) return null;
  const dims = readRasterDimensions(bytes, base.mimeType);
  if (!dims) return base;
  if (dims.width < MIN_PREVIEW_IMAGE_DIMENSION || dims.height < MIN_PREVIEW_IMAGE_DIMENSION) {
    return null;
  }
  return { ...base, width: dims.width, height: dims.height };
}

export function validateUrlSyntaxAndHost(
  rawUrl: string,
  options: {
    requireHttps: boolean;
    allowedHostPatterns: string[];
    blockedHostPatterns?: string[];
    selfHostname: string;
  },
): URL {
  if (!rawUrl || typeof rawUrl !== "string") {
    throw new SsrfBlockedError("invalid_url");
  }
  const trimmed = rawUrl.trim();
  if (trimmed.length === 0 || trimmed.length > MAX_URL_LENGTH) {
    throw new SsrfBlockedError("url_too_long");
  }
  if (/[\u0000-\u001F\u007F\s]/.test(trimmed)) {
    throw new SsrfBlockedError("invalid_url");
  }

  let parsed: URL;
  try {
    parsed = new URL(trimmed);
  } catch {
    throw new SsrfBlockedError("invalid_url");
  }

  if (options.requireHttps) {
    if (parsed.protocol !== "https:") {
      throw new SsrfBlockedError("scheme_not_allowlisted", parsed.protocol);
    }
  } else if (!ALLOWED_PAGE_PROTOCOLS.has(parsed.protocol)) {
    throw new SsrfBlockedError("scheme_not_allowlisted", parsed.protocol);
  }

  if (parsed.username !== "" || parsed.password !== "") {
    throw new SsrfBlockedError("userinfo_not_allowed");
  }

  if (parsed.port !== "") {
    const defaultPort = parsed.protocol === "https:" ? "443" : "80";
    if (parsed.port !== defaultPort) {
      throw new SsrfBlockedError("port_not_allowlisted", parsed.port);
    }
    parsed.port = "";
  }

  const host = parsed.hostname.toLowerCase().replace(/\.+$/, "");
  if (!host || host.length > MAX_DOMAIN_LENGTH) {
    throw new SsrfBlockedError("invalid_url");
  }
  if (isIpLiteralOrNumericHost(host)) {
    throw new SsrfBlockedError("ip_literal_not_allowed", host);
  }
  if (
    !host.includes(".") ||
    host === "localhost" ||
    host === "metadata.google.internal" ||
    (options.selfHostname && host === options.selfHostname.toLowerCase()) ||
    BLOCKED_HOST_SUFFIXES.some((suffix) => host.endsWith(suffix))
  ) {
    throw new SsrfBlockedError("internal_host_not_allowed", host);
  }

  const labels = host.split(".");
  const tld = labels[labels.length - 1] ?? "";
  if (
    labels.some((label) =>
      label.length === 0 || label.length > 63 || !/^[a-z0-9](?:[a-z0-9-]*[a-z0-9])?$/.test(label)
    ) ||
    !/^(?:[a-z]{2,63}|xn--[a-z0-9-]{2,59})$/.test(tld)
  ) {
    throw new SsrfBlockedError("invalid_url", host);
  }

  if (options.blockedHostPatterns && options.blockedHostPatterns.length > 0) {
    if (isHostInAllowlist(host, options.blockedHostPatterns)) {
      throw new SsrfBlockedError("host_blocked", host);
    }
  }

  if (!isHostInAllowlist(host, options.allowedHostPatterns)) {
    throw new SsrfBlockedError("host_not_allowlisted", host);
  }

  parsed.hash = "";
  return parsed;
}

export async function verifyHostnameResolvesStrictlyPublic(
  hostname: string,
  dns: DnsResolver,
): Promise<string[]> {
  const [v4List, v6List] = await Promise.all([
    dns.resolveA(hostname),
    dns.resolveAaaa(hostname),
  ]);
  if (v4List.length === 0 && v6List.length === 0) {
    throw new SsrfBlockedError("dns_resolution_failed", hostname);
  }

  const verified: string[] = [];
  for (const addr of v4List) {
    const parsed = parseIpv4(addr);
    if (parsed === null || !isGlobalUnicastIpv4(parsed)) {
      throw new SsrfBlockedError("non_public_ip_blocked", addr);
    }
    verified.push(addr);
  }
  for (const addr of v6List) {
    const parsed = parseIpv6(addr);
    if (parsed === null || !isGlobalUnicastIpv6(parsed)) {
      throw new SsrfBlockedError("non_public_ip_blocked", addr);
    }
    verified.push(addr);
  }
  return verified;
}

export function extractFirstHttpUrl(text: string | null | undefined): string | null {
  if (!text) return null;
  const match = /(?:^|[^a-zA-Z0-9])(https?:\/\/[^\s<>"]+)/i.exec(text);
  if (!match || !match[1]) return null;
  let candidate = match[1];
  while (candidate.length > 0) {
    const stripped = candidate.replace(/[.,!?;:'`\]}>]+$/, "");
    if (stripped.endsWith(")")) {
      const opens = (stripped.match(/\(/g) ?? []).length;
      const closes = (stripped.match(/\)/g) ?? []).length;
      if (closes > opens) {
        candidate = stripped.slice(0, -1);
        continue;
      }
    }
    candidate = stripped;
    break;
  }
  if (
    candidate.length < 8 ||
    candidate.length > MAX_URL_LENGTH ||
    !/^https?:\/\/[^/?#\s@]+(?:\/.*|\?.*|#.*)?$/i.test(candidate)
  ) {
    return null;
  }
  return candidate;
}

export function extractDisplayDomain(url: URL): string {
  const host = url.hostname.toLowerCase().replace(/\.+$/, "");
  return host.startsWith("www.") && host.length > 4 ? host.slice(4) : host;
}

const NAMED_HTML_ENTITIES: Record<string, string> = {
  amp: "&",
  lt: "<",
  gt: ">",
  quot: '"',
  apos: "'",
  nbsp: " ",
  ndash: "–",
  mdash: "—",
  hellip: "…",
  rsquo: "’",
  lsquo: "‘",
  rdquo: "”",
  ldquo: "“",
  bull: "•",
  middot: "·",
  copy: "©",
  reg: "®",
  trade: "™",
};

export function decodeHtmlEntities(raw: string): string {
  return raw.replace(/&(#x[0-9a-fA-F]{1,6}|#[0-9]{1,7}|[a-zA-Z]{2,16});/g, (full, entity: string) => {
    if (entity.startsWith("#x") || entity.startsWith("#X")) {
      const code = parseInt(entity.slice(2), 16);
      return isSafeCodePoint(code) ? String.fromCodePoint(code) : "";
    }
    if (entity.startsWith("#")) {
      const code = parseInt(entity.slice(1), 10);
      return isSafeCodePoint(code) ? String.fromCodePoint(code) : "";
    }
    return NAMED_HTML_ENTITIES[entity.toLowerCase()] ?? full;
  });
}

function isSafeCodePoint(code: number): boolean {
  return Number.isInteger(code) && code >= 0x20 && code <= 0x10ffff && !(code >= 0xd800 && code <= 0xdfff);
}

export function sanitizePlainMetadata(raw: string | undefined | null, maxLength: number): string | undefined {
  if (!raw) return undefined;
  const decoded = decodeHtmlEntities(raw.replace(/<[^>]*>/g, " "))
    .replace(/[\u200B-\u200F\u202A-\u202E\u2066-\u2069\uFEFF]/g, "")
    .replace(/\s+/g, " ")
    .replace(/[\u0000-\u001F\u007F-\u009F]/g, "")
    .trim();
  if (decoded.length === 0) return undefined;
  if (decoded.length <= maxLength) return decoded;
  return `${decoded.slice(0, maxLength - 1).trimEnd()}…`;
}

const BOT_WALL_EXACT_TITLES = new Set([
  "just a moment...",
  "just a moment…",
  "attention required! | cloudflare",
  "cloudflare",
  "ddos-guard",
  "access denied",
  "403 forbidden",
  "security check",
  "verify you are human",
  "are you a robot?",
  "bot verification",
  "- youtube",
]);

const BOT_WALL_PREFIXES = [
  "just a moment",
  "attention required!",
  "checking your browser",
  "checking if the site connection is secure",
  "enable javascript and cookies to continue",
  "please wait... | cloudflare",
];

/**
 * Detects WAF / bot-challenge interstitials and unhydrated SPA shell titles so `unfurl-link`
 * returns `null` rather than caching broken cards for 24 hours.
 */
export function isBotChallengeOrEmptyShellTitle(title: string | undefined): boolean {
  if (!title) return false;
  const normalized = title.trim().toLowerCase();
  if (BOT_WALL_EXACT_TITLES.has(normalized)) return true;
  return BOT_WALL_PREFIXES.some((prefix) => normalized.startsWith(prefix));
}

function parseTagAttributes(tagHtml: string): Record<string, string> {
  const attrs: Record<string, string> = {};
  const attrRegex = /([a-zA-Z_:][-a-zA-Z0-9_:.]*)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`]+))/g;
  let match: RegExpExecArray | null;
  while ((match = attrRegex.exec(tagHtml)) !== null) {
    const key = match[1].toLowerCase();
    const val = match[2] ?? match[3] ?? match[4] ?? "";
    if (!(key in attrs)) {
      attrs[key] = val;
    }
  }
  return attrs;
}

export function parseLinkPreviewHtml(
  html: string,
  finalUrl: URL,
  options: {
    allowedHostPatterns: string[];
    blockedHostPatterns?: string[];
    selfHostname: string;
  },
): LinkPreviewPayload | null {
  const cleanedHtml = html.replace(/<(script|style|noscript|svg|template)\b[^>]*>[\s\S]*?<\/\1>/gi, " ");
  const metaMap = new Map<string, string>();
  const metaTagRegex = /<meta\b[^>]*>/gi;
  let tagMatch: RegExpExecArray | null;
  while ((tagMatch = metaTagRegex.exec(cleanedHtml)) !== null) {
    const attrs = parseTagAttributes(tagMatch[0]);
    const content = attrs.content?.trim();
    if (!content) continue;
    const keys = [attrs.property, attrs.name, attrs.itemprop]
      .filter((k): k is string => Boolean(k))
      .map((k) => k.trim().toLowerCase());
    for (const key of keys) {
      if (!metaMap.has(key)) {
        metaMap.set(key, content);
      }
    }
  }

  const titleTagMatch = /<title\b[^>]*>([\s\S]{0,1024}?)<\/title>/i.exec(cleanedHtml);
  const rawTitle = metaMap.get("og:title") ?? metaMap.get("twitter:title") ?? titleTagMatch?.[1];
  const rawDescription = metaMap.get("og:description") ?? metaMap.get("twitter:description") ??
    metaMap.get("description");
  const rawSiteName = metaMap.get("og:site_name") ?? metaMap.get("application-name");
  const rawImage = metaMap.get("og:image:secure_url") ?? metaMap.get("og:image") ??
    metaMap.get("twitter:image") ?? metaMap.get("twitter:image:src");

  const title = sanitizePlainMetadata(rawTitle, MAX_TITLE_LENGTH);
  if (isBotChallengeOrEmptyShellTitle(title)) {
    return null;
  }
  const description = sanitizePlainMetadata(rawDescription, MAX_DESCRIPTION_LENGTH);
  const siteName = sanitizePlainMetadata(rawSiteName, MAX_SITE_NAME_LENGTH);

  let imageUrl: string | undefined;
  if (rawImage) {
    const decodedImageRef = decodeHtmlEntities(rawImage).trim();
    try {
      const resolved = new URL(decodedImageRef, finalUrl);
      const validatedImage = validateUrlSyntaxAndHost(resolved.toString(), {
        requireHttps: true,
        allowedHostPatterns: options.allowedHostPatterns,
        blockedHostPatterns: options.blockedHostPatterns,
        selfHostname: options.selfHostname,
      });
      imageUrl = validatedImage.toString();
    } catch {
      imageUrl = undefined;
    }
  }

  if (!title && !description && !imageUrl) {
    return null;
  }

  const canonicalUrl = finalUrl.toString();
  const domain = extractDisplayDomain(finalUrl);
  const payload: LinkPreviewPayload = {
    url: canonicalUrl,
    domain,
  };
  if (title) payload.title = title;
  if (description) payload.description = description;
  if (siteName && siteName.toLowerCase() !== domain.toLowerCase()) payload.site_name = siteName;
  if (imageUrl) payload.image_url = imageUrl;
  return payload;
}

export async function fetchImageBytesSafely(
  rawImageUrl: string,
  options: {
    allowedHostPatterns: string[];
    blockedHostPatterns?: string[];
    selfHostname: string;
  },
  deps: UnfurlDependencies = { fetchFn: fetch, dns: defaultDnsResolver },
): Promise<{ bytes: Uint8Array; format: SniffedImageFormat } | null> {
  let currentUrl = validateUrlSyntaxAndHost(rawImageUrl, {
    requireHttps: true,
    allowedHostPatterns: options.allowedHostPatterns,
    blockedHostPatterns: options.blockedHostPatterns,
    selfHostname: options.selfHostname,
  });

  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), IMAGE_FETCH_TIMEOUT_MS);

  try {
    let response: Response | null = null;
    for (let hop = 0; hop <= MAX_REDIRECTS; hop++) {
      await verifyHostnameResolvesStrictlyPublic(currentUrl.hostname, deps.dns);
      response = await deps.fetchFn(currentUrl.toString(), {
        method: "GET",
        redirect: "manual",
        signal: controller.signal,
        headers: {
          "Accept": "image/webp,image/png,image/jpeg,image/gif;q=0.9",
          "User-Agent": LINK_BOT_USER_AGENT,
        },
      });
      if (REDIRECT_STATUSES.has(response.status)) {
        await response.body?.cancel().catch(() => undefined);
        if (hop === MAX_REDIRECTS) return null;
        const location = response.headers.get("location")?.trim();
        if (!location) return null;
        const nextUrl = new URL(location, currentUrl);
        currentUrl = validateUrlSyntaxAndHost(nextUrl.toString(), {
          requireHttps: true,
          allowedHostPatterns: options.allowedHostPatterns,
          blockedHostPatterns: options.blockedHostPatterns,
          selfHostname: options.selfHostname,
        });
        continue;
      }
      break;
    }

    if (!response || response.status < 200 || response.status >= 300 || !response.body) {
      await response?.body?.cancel().catch(() => undefined);
      return null;
    }

    const declaredLength = Number(response.headers.get("content-length") ?? "0");
    if (Number.isFinite(declaredLength) && declaredLength > MAX_IMAGE_BYTES) {
      await response.body.cancel().catch(() => undefined);
      return null;
    }

    await verifyHostnameResolvesStrictlyPublic(currentUrl.hostname, deps.dns);

    const reader = response.body.getReader();
    const parts: Uint8Array[] = [];
    let total = 0;
    try {
      while (true) {
        const { done, value } = await reader.read();
        if (done || !value) break;
        total += value.byteLength;
        if (total > MAX_IMAGE_BYTES) {
          return null;
        }
        parts.push(value);
      }
    } finally {
      await reader.cancel().catch(() => undefined);
    }

    const combined = new Uint8Array(total);
    let offset = 0;
    for (const part of parts) {
      combined.set(part, offset);
      offset += part.byteLength;
    }
    const format = sniffSafeRasterImage(combined);
    if (!format) return null;
    return { bytes: combined, format };
  } catch {
    return null;
  } finally {
    clearTimeout(timer);
  }
}

interface OEmbedProviderSpec {
  endpointUrl: string;
  fallbackSiteName: string;
  preferredThumbnails: string[];
}

const YOUTUBE_VIDEO_ID_PATTERN = /^[A-Za-z0-9_-]{11}$/;

export function extractYouTubeVideoId(url: URL): string | null {
  const host = url.hostname.toLowerCase().replace(/\.+$/, "");
  const segments = url.pathname.split("/").filter(Boolean);

  if (host === "youtu.be") {
    const id = segments[0] ?? "";
    return YOUTUBE_VIDEO_ID_PATTERN.test(id) ? id : null;
  }

  if (host === "youtube.com" || host.endsWith(".youtube.com")) {
    const vParam = url.searchParams.get("v") ?? "";
    if (YOUTUBE_VIDEO_ID_PATTERN.test(vParam)) return vParam;
    if (
      segments.length >= 2 &&
      (segments[0] === "shorts" || segments[0] === "live" || segments[0] === "embed" ||
        segments[0] === "v")
    ) {
      return YOUTUBE_VIDEO_ID_PATTERN.test(segments[1]) ? segments[1] : null;
    }
  }
  return null;
}

function extractTwitterStatusRef(url: URL): { handle: string; statusId: string } | null {
  const host = url.hostname.toLowerCase().replace(/\.+$/, "");
  if (
    host !== "x.com" &&
    !host.endsWith(".x.com") &&
    host !== "twitter.com" &&
    !host.endsWith(".twitter.com")
  ) {
    return null;
  }
  const segments = url.pathname.split("/").filter(Boolean);
  if (segments.length >= 3 && segments[1] === "status" && /^[0-9]{1,25}$/.test(segments[2])) {
    return { handle: segments[0], statusId: segments[2] };
  }
  return null;
}

export function buildCuratedOEmbedSpec(targetUrl: URL): OEmbedProviderSpec | null {
  const host = targetUrl.hostname.toLowerCase().replace(/\.+$/, "");
  const segments = targetUrl.pathname.split("/").filter(Boolean);

  // 1. YouTube (`youtu.be`, `youtube.com/watch`, `/shorts/`, `/live/`, `/playlist`, `music.youtube.com`):
  if (host === "youtu.be" || host === "youtube.com" || host.endsWith(".youtube.com")) {
    const videoId = extractYouTubeVideoId(targetUrl);
    if (videoId) {
      const watchUrl = `https://www.youtube.com/watch?v=${encodeURIComponent(videoId)}`;
      return {
        endpointUrl: `https://www.youtube.com/oembed?format=json&url=${encodeURIComponent(watchUrl)}`,
        fallbackSiteName: "YouTube",
        preferredThumbnails: [`https://i.ytimg.com/vi/${videoId}/maxresdefault.jpg`],
      };
    }
    if (targetUrl.pathname === "/playlist" && targetUrl.searchParams.get("list")) {
      return {
        endpointUrl: `https://www.youtube.com/oembed?format=json&url=${encodeURIComponent(targetUrl.toString())}`,
        fallbackSiteName: "YouTube",
        preferredThumbnails: [],
      };
    }
  }

  // 2. Spotify (`open.spotify.com/track|album|playlist|episode|show|artist/...`):
  if (host === "open.spotify.com" && segments.length >= 2) {
    return {
      endpointUrl: `https://open.spotify.com/oembed?url=${encodeURIComponent(targetUrl.toString())}`,
      fallbackSiteName: "Spotify",
      preferredThumbnails: [],
    };
  }

  // 3. Vimeo (`vimeo.com/<id>`):
  if ((host === "vimeo.com" || host === "player.vimeo.com") && segments.length >= 1) {
    return {
      endpointUrl: `https://vimeo.com/api/oembed.json?url=${encodeURIComponent(targetUrl.toString())}`,
      fallbackSiteName: "Vimeo",
      preferredThumbnails: [],
    };
  }

  // 4. X / Twitter (`x.com/<handle>/status/<id>`, `twitter.com/<handle>/status/<id>`):
  if (extractTwitterStatusRef(targetUrl)) {
    return {
      endpointUrl: `https://publish.twitter.com/oembed?omit_script=true&dnt=true&url=${encodeURIComponent(targetUrl.toString())}`,
      fallbackSiteName: "X",
      preferredThumbnails: [],
    };
  }

  // 5. Reddit (`reddit.com/r/.../comments/...`):
  if (
    (host === "reddit.com" || host.endsWith(".reddit.com")) &&
    segments.includes("comments")
  ) {
    return {
      endpointUrl: `https://www.reddit.com/oembed?url=${encodeURIComponent(targetUrl.toString())}`,
      fallbackSiteName: "Reddit",
      preferredThumbnails: [],
    };
  }

  // 6. TikTok (`tiktok.com/@.../video/...`):
  if ((host === "tiktok.com" || host.endsWith(".tiktok.com")) && segments.includes("video")) {
    return {
      endpointUrl: `https://www.tiktok.com/oembed?url=${encodeURIComponent(targetUrl.toString())}`,
      fallbackSiteName: "TikTok",
      preferredThumbnails: [],
    };
  }

  // 7. SoundCloud (`soundcloud.com/<artist>/<track>`):
  if ((host === "soundcloud.com" || host === "m.soundcloud.com") && segments.length >= 2) {
    return {
      endpointUrl: `https://soundcloud.com/oembed?format=json&url=${encodeURIComponent(targetUrl.toString())}`,
      fallbackSiteName: "SoundCloud",
      preferredThumbnails: [],
    };
  }

  return null;
}

function extractBlockquoteText(rawHtml: string | undefined): string | undefined {
  if (!rawHtml) return undefined;
  const paragraphMatch = /<p\b[^>]*>([\s\S]{1,1200}?)<\/p>/i.exec(rawHtml);
  const candidate = paragraphMatch ? paragraphMatch[1] : rawHtml;
  const withBreaks = candidate.replace(/<br\s*\/?>/gi, " ");
  return sanitizePlainMetadata(withBreaks, MAX_DESCRIPTION_LENGTH);
}

async function resolvePreviewImageCandidates(
  candidateUrls: string[],
  options: {
    allowedHostPatterns: string[];
    blockedHostPatterns?: string[];
    selfHostname: string;
    rehostImage?: (
      bytes: Uint8Array,
      format: SniffedImageFormat,
      imageHash: string,
    ) => Promise<string | null>;
  },
  deps: UnfurlDependencies,
): Promise<ResolvedPreviewImage | undefined> {
  const seen = new Set<string>();
  for (const rawCandidate of candidateUrls) {
    const trimmed = rawCandidate.trim();
    if (!trimmed || seen.has(trimmed)) continue;
    seen.add(trimmed);

    let validated: URL;
    try {
      validated = validateUrlSyntaxAndHost(trimmed, {
        requireHttps: true,
        allowedHostPatterns: options.allowedHostPatterns,
        blockedHostPatterns: options.blockedHostPatterns,
        selfHostname: options.selfHostname,
      });
    } catch {
      continue;
    }

    const originImageUrl = validated.toString();
    if (options.rehostImage) {
      const fetchedImage = await fetchImageBytesSafely(originImageUrl, options, deps);
      if (!fetchedImage) continue;
      const imageHash = await sha256Hex(originImageUrl);
      const hostedUrl = await options.rehostImage(
        fetchedImage.bytes,
        fetchedImage.format,
        imageHash,
      );
      if (hostedUrl) {
        return {
          url: hostedUrl,
          width: fetchedImage.format.width,
          height: fetchedImage.format.height,
        };
      }
    } else {
      try {
        await verifyHostnameResolvesStrictlyPublic(validated.hostname, deps.dns);
        return { url: originImageUrl };
      } catch {
        continue;
      }
    }
  }
  return undefined;
}

async function resolveRichTwitterPreview(
  targetUrl: URL,
  options: {
    allowedHostPatterns: string[];
    blockedHostPatterns?: string[];
    selfHostname: string;
    rehostImage?: (
      bytes: Uint8Array,
      format: SniffedImageFormat,
      imageHash: string,
    ) => Promise<string | null>;
  },
  deps: UnfurlDependencies,
): Promise<LinkPreviewPayload | null> {
  const ref = extractTwitterStatusRef(targetUrl);
  if (!ref) return null;

  let apiEndpoint: URL;
  try {
    apiEndpoint = validateUrlSyntaxAndHost(
      `https://api.fxtwitter.com/${encodeURIComponent(ref.handle)}/status/${encodeURIComponent(ref.statusId)}`,
      {
        requireHttps: true,
        allowedHostPatterns: options.allowedHostPatterns,
        blockedHostPatterns: options.blockedHostPatterns,
        selfHostname: options.selfHostname,
      },
    );
  } catch {
    return null;
  }

  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), OEMBED_FETCH_TIMEOUT_MS);
  try {
    await verifyHostnameResolvesStrictlyPublic(apiEndpoint.hostname, deps.dns);
    const response = await deps.fetchFn(apiEndpoint.toString(), {
      method: "GET",
      redirect: "manual",
      signal: controller.signal,
      headers: {
        "Accept": "application/json",
        "User-Agent": LINK_BOT_USER_AGENT,
      },
    });
    if (response.status < 200 || response.status >= 300 || !response.body) {
      await response.body?.cancel().catch(() => undefined);
      return null;
    }

    await verifyHostnameResolvesStrictlyPublic(apiEndpoint.hostname, deps.dns);
    const rawJsonText = await readHtmlHeadBounded(response, MAX_OEMBED_BYTES);
    const parsed = JSON.parse(rawJsonText) as Record<string, unknown>;
    const tweet = (parsed.tweet && typeof parsed.tweet === "object")
      ? parsed.tweet as Record<string, unknown>
      : null;
    if (!tweet) return null;

    const authorObj = (tweet.author && typeof tweet.author === "object")
      ? tweet.author as Record<string, unknown>
      : null;
    const authorName = asNonEmptyString(authorObj?.name);
    const screenName = asNonEmptyString(authorObj?.screen_name);
    const tweetText = asNonEmptyString(tweet.text);

    const mediaObj = (tweet.media && typeof tweet.media === "object")
      ? tweet.media as Record<string, unknown>
      : null;
    const mediaCandidates: string[] = [];
    const collectMediaUrls = (items: unknown) => {
      if (!Array.isArray(items)) return;
      for (const item of items) {
        if (item && typeof item === "object") {
          const rec = item as Record<string, unknown>;
          const thumb = asNonEmptyString(rec.thumbnail_url);
          const direct = asNonEmptyString(rec.url);
          const type = asNonEmptyString(rec.type);
          if (thumb) mediaCandidates.push(thumb);
          if (direct && (type === "photo" || type === "image" || !type)) {
            mediaCandidates.push(direct);
          }
        }
      }
    };
    collectMediaUrls(mediaObj?.photos);
    collectMediaUrls(mediaObj?.videos);
    collectMediaUrls(mediaObj?.all);

    const title = sanitizePlainMetadata(
      authorName && screenName
        ? `${authorName} (@${screenName})`
        : (authorName ?? (screenName ? `@${screenName}` : undefined)),
      MAX_TITLE_LENGTH,
    );
    const description = sanitizePlainMetadata(tweetText, MAX_DESCRIPTION_LENGTH);
    const resolvedImage = await resolvePreviewImageCandidates(mediaCandidates, options, deps);

    if (!title && !description && !resolvedImage) {
      return null;
    }

    const domain = extractDisplayDomain(targetUrl);
    const payload: LinkPreviewPayload = {
      url: targetUrl.toString(),
      domain,
      site_name: "X",
    };
    if (title) payload.title = title;
    if (description) payload.description = description;
    if (resolvedImage) {
      payload.image_url = resolvedImage.url;
      if (resolvedImage.width) payload.image_width = resolvedImage.width;
      if (resolvedImage.height) payload.image_height = resolvedImage.height;
    }
    return payload;
  } catch {
    return null;
  } finally {
    clearTimeout(timer);
  }
}

async function resolveCuratedOEmbedPreview(
  targetUrl: URL,
  options: {
    allowedHostPatterns: string[];
    blockedHostPatterns?: string[];
    selfHostname: string;
    rehostImage?: (
      bytes: Uint8Array,
      format: SniffedImageFormat,
      imageHash: string,
    ) => Promise<string | null>;
  },
  deps: UnfurlDependencies,
): Promise<LinkPreviewPayload | null> {
  // Prefer rich media + text resolution on X / Twitter with seamless `publish.twitter.com` fallback.
  if (extractTwitterStatusRef(targetUrl)) {
    const richTweet = await resolveRichTwitterPreview(targetUrl, options, deps);
    if (richTweet) return richTweet;
  }

  const spec = buildCuratedOEmbedSpec(targetUrl);
  if (!spec) return null;

  let endpoint: URL;
  try {
    endpoint = validateUrlSyntaxAndHost(spec.endpointUrl, {
      requireHttps: true,
      allowedHostPatterns: options.allowedHostPatterns,
      blockedHostPatterns: options.blockedHostPatterns,
      selfHostname: options.selfHostname,
    });
  } catch {
    return null;
  }

  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), OEMBED_FETCH_TIMEOUT_MS);
  try {
    await verifyHostnameResolvesStrictlyPublic(endpoint.hostname, deps.dns);
    const response = await deps.fetchFn(endpoint.toString(), {
      method: "GET",
      redirect: "manual",
      signal: controller.signal,
      headers: {
        "Accept": "application/json",
        "Accept-Language": "en-US,en;q=0.9",
        "User-Agent": LINK_BOT_USER_AGENT,
      },
    });
    if (response.status < 200 || response.status >= 300 || !response.body) {
      await response.body?.cancel().catch(() => undefined);
      return null;
    }

    await verifyHostnameResolvesStrictlyPublic(endpoint.hostname, deps.dns);
    const rawJsonText = await readHtmlHeadBounded(response, MAX_OEMBED_BYTES);
    let data: Record<string, unknown>;
    try {
      data = JSON.parse(rawJsonText) as Record<string, unknown>;
    } catch {
      return null;
    }

    const rawTitle = asNonEmptyString(data.title);
    const rawAuthor = asNonEmptyString(data.author_name);
    const rawProvider = asNonEmptyString(data.provider_name) ?? spec.fallbackSiteName;
    const rawThumb = asNonEmptyString(data.thumbnail_url);
    const htmlExcerpt = extractBlockquoteText(asNonEmptyString(data.html) ?? undefined);

    const title = sanitizePlainMetadata(
      rawTitle ?? (rawAuthor ? `${rawProvider} — ${rawAuthor}` : undefined),
      MAX_TITLE_LENGTH,
    );
    const description = sanitizePlainMetadata(
      rawTitle ? (rawAuthor ?? htmlExcerpt) : (htmlExcerpt ?? rawAuthor),
      MAX_DESCRIPTION_LENGTH,
    );
    const siteName = sanitizePlainMetadata(rawProvider, MAX_SITE_NAME_LENGTH);

    const thumbCandidates = [
      ...spec.preferredThumbnails,
      ...(rawThumb ? [decodeHtmlEntities(rawThumb)] : []),
    ];
    const resolvedImage = await resolvePreviewImageCandidates(thumbCandidates, options, deps);

    if (!title && !description && !resolvedImage) {
      return null;
    }

    const domain = extractDisplayDomain(targetUrl);
    const payload: LinkPreviewPayload = {
      url: targetUrl.toString(),
      domain,
    };
    if (title) payload.title = title;
    if (description && description !== title) payload.description = description;
    if (siteName && siteName.toLowerCase() !== domain.toLowerCase()) {
      payload.site_name = siteName;
    }
    if (resolvedImage) {
      payload.image_url = resolvedImage.url;
      if (resolvedImage.width) payload.image_width = resolvedImage.width;
      if (resolvedImage.height) payload.image_height = resolvedImage.height;
    }
    return payload;
  } catch {
    return null;
  } finally {
    clearTimeout(timer);
  }
}

export async function unfurlUrlSafely(
  rawUrl: string,
  options: {
    allowedHostPatterns: string[];
    blockedHostPatterns?: string[];
    selfHostname: string;
    rehostImage?: (
      bytes: Uint8Array,
      format: SniffedImageFormat,
      imageHash: string,
    ) => Promise<string | null>;
  },
  deps: UnfurlDependencies = { fetchFn: fetch, dns: defaultDnsResolver },
): Promise<LinkPreviewPayload | null> {
  let currentUrl = validateUrlSyntaxAndHost(rawUrl, {
    requireHttps: false,
    allowedHostPatterns: options.allowedHostPatterns,
    blockedHostPatterns: options.blockedHostPatterns,
    selfHostname: options.selfHostname,
  });

  // Fast path: curated first-party oEmbed & rich media endpoints resolve SPA platforms
  // deterministically without cloud-IP SPA/consent walls.
  const directOEmbed = await resolveCuratedOEmbedPreview(currentUrl, options, deps);
  if (directOEmbed) {
    return directOEmbed;
  }

  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), FETCH_TIMEOUT_MS);

  try {
    let response: Response | null = null;
    for (let hop = 0; hop <= MAX_REDIRECTS; hop++) {
      await verifyHostnameResolvesStrictlyPublic(currentUrl.hostname, deps.dns);

      response = await deps.fetchFn(currentUrl.toString(), {
        method: "GET",
        redirect: "manual",
        signal: controller.signal,
        headers: {
          "Accept": "text/html,application/xhtml+xml;q=0.9,*/*;q=0.1",
          "Accept-Language": "en-US,en;q=0.9",
          "User-Agent": LINK_BOT_USER_AGENT,
        },
      });

      if (REDIRECT_STATUSES.has(response.status)) {
        await response.body?.cancel().catch(() => undefined);
        if (hop === MAX_REDIRECTS) {
          throw new SsrfBlockedError("too_many_redirects");
        }
        const location = response.headers.get("location")?.trim();
        if (!location) {
          return null;
        }
        let nextCandidate: URL;
        try {
          nextCandidate = new URL(location, currentUrl);
        } catch {
          throw new SsrfBlockedError("invalid_url");
        }
        if (currentUrl.protocol === "https:" && nextCandidate.protocol === "http:") {
          throw new SsrfBlockedError("protocol_downgrade_blocked");
        }
        currentUrl = validateUrlSyntaxAndHost(nextCandidate.toString(), {
          requireHttps: false,
          allowedHostPatterns: options.allowedHostPatterns,
          blockedHostPatterns: options.blockedHostPatterns,
          selfHostname: options.selfHostname,
        });
        const redirectedOEmbed = await resolveCuratedOEmbedPreview(currentUrl, options, deps);
        if (redirectedOEmbed) {
          return redirectedOEmbed;
        }
        continue;
      }
      break;
    }

    if (!response || response.status < 200 || response.status >= 300) {
      await response?.body?.cancel().catch(() => undefined);
      return null;
    }

    const rawContentType = (response.headers.get("content-type") ?? "").split(";")[0].trim()
      .toLowerCase();
    if (!ALLOWED_HTML_MIME_TYPES.has(rawContentType)) {
      await response.body?.cancel().catch(() => undefined);
      throw new SsrfBlockedError("content_type_not_allowlisted", rawContentType || "empty");
    }

    await verifyHostnameResolvesStrictlyPublic(currentUrl.hostname, deps.dns);

    const html = await readHtmlHeadBounded(response, MAX_HTML_BYTES);
    const preview = parseLinkPreviewHtml(html, currentUrl, options);
    if (preview?.image_url) {
      const hosted = await resolvePreviewImageCandidates([preview.image_url], options, deps);
      if (hosted) {
        preview.image_url = hosted.url;
        if (hosted.width) preview.image_width = hosted.width;
        if (hosted.height) preview.image_height = hosted.height;
      } else {
        delete preview.image_url;
      }
      if (!preview.title && !preview.description && !preview.image_url) {
        return null;
      }
    }
    return preview;
  } finally {
    clearTimeout(timer);
  }
}

async function readHtmlHeadBounded(response: Response, maxBytes: number): Promise<string> {
  if (!response.body) return "";
  const reader = response.body.getReader();
  let totalBytes = 0;
  const decoder = new TextDecoder("utf-8", { fatal: false });
  let decodedSoFar = "";

  try {
    while (totalBytes < maxBytes) {
      const { done, value } = await reader.read();
      if (done || !value) break;
      const remaining = maxBytes - totalBytes;
      const slice = value.byteLength > remaining ? value.subarray(0, remaining) : value;
      totalBytes += slice.byteLength;
      decodedSoFar += decoder.decode(slice, { stream: true });
      if (/<\/head\s*>/i.test(decodedSoFar)) {
        break;
      }
    }
  } finally {
    await reader.cancel().catch(() => undefined);
  }

  decodedSoFar += decoder.decode();
  return decodedSoFar;
}

export async function sha256Hex(value: string): Promise<string> {
  const digest = await crypto.subtle.digest("SHA-256", UTF8_ENCODER.encode(value));
  return Array.from(new Uint8Array(digest))
    .map((byte) => byte.toString(16).padStart(2, "0"))
    .join("");
}

function readConfig(): UnfurlConfig {
  const supabaseUrl = (Deno.env.get("SUPABASE_URL") ?? "").replace(/\/+$/, "");
  const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  const anonKey = Deno.env.get("SUPABASE_ANON_KEY") ?? serviceRoleKey;
  if (!supabaseUrl || !serviceRoleKey) {
    throw new Error("SUPABASE_URL and SUPABASE_SERVICE_ROLE_KEY are required");
  }
  let selfHostname = "";
  try {
    selfHostname = new URL(supabaseUrl).hostname.toLowerCase();
  } catch {
    selfHostname = "";
  }
  return {
    supabaseUrl,
    serviceRoleKey,
    anonKey,
    webhookSecret: Deno.env.get("PUSH_WEBHOOK_SECRET") ?? null,
    allowedHostPatterns: parseAllowedHostPatterns(Deno.env.get("LINK_PREVIEW_ALLOWED_HOSTS")),
    blockedHostPatterns: parseBlockedHostPatterns(Deno.env.get("LINK_PREVIEW_BLOCKED_HOSTS")),
    selfHostname,
  };
}

// The first-release product has no server-readable conversation content. Keep the reviewed
// parser/SSRF helpers for historical tests, but the deployed HTTP entry point must reject even
// an old authenticated client or webhook BEFORE reading its URL/message id, service credentials,
// cache, or external network. Re-enabling requires an explicit protocol/privacy design change.
function legacyUnfurlIsDisabled(): boolean {
  return true;
}

export async function handleRequest(
  request: Request,
  deps: UnfurlDependencies = { fetchFn: fetch, dns: defaultDnsResolver },
): Promise<Response> {
  if (request.method !== "POST") {
    return json({ error: "Method not allowed" }, 405);
  }
  if (legacyUnfurlIsDisabled()) {
    return json({ error: "Legacy link unfurl is disabled for MLS-only conversations" }, 410);
  }

  let config: UnfurlConfig;
  try {
    config = readConfig();
  } catch (error) {
    console.error(`unfurl-link is not configured: ${error}`);
    return json({ error: "Not configured" }, 500);
  }

  let body: Record<string, unknown> = {};
  try {
    const raw = await request.text();
    if (raw.trim().length > 0) {
      body = JSON.parse(raw) as Record<string, unknown>;
    }
  } catch {
    return json({ error: "Invalid JSON" }, 400);
  }

  const webhookHeader = request.headers.get("x-metochat-push-secret");
  const isWebhookAuthorized = Boolean(
    config.webhookSecret && webhookHeader && webhookHeader === config.webhookSecret,
  );

  let authenticatedUserId: string | null = null;
  if (!isWebhookAuthorized) {
    const authHeader = request.headers.get("authorization") ?? "";
    const bearer = authHeader.toLowerCase().startsWith("bearer ")
      ? authHeader.slice(7).trim()
      : "";
    if (!bearer) {
      return json({ error: "Unauthorized" }, 401);
    }
    authenticatedUserId = await verifyUserBearerToken(config, bearer);
    if (!authenticatedUserId) {
      return json({ error: "Unauthorized" }, 401);
    }
  }

  const messageId = asNonEmptyString(body.message_id);
  const requestedUrl = asNonEmptyString(body.url);
  const conversationId = asNonEmptyString(body.conversation_id);

  if (!messageId && !requestedUrl) {
    return json({ error: "Either message_id or url is required" }, 400);
  }

  try {
    if (messageId) {
      if (!isUuid(messageId)) {
        return json({ error: "Invalid message_id" }, 400);
      }
      return await handleMessageUnfurl(config, messageId, authenticatedUserId, deps);
    }

    // URL-only requests must name a conversation. An old client must not send the text or
    // links of a pending or active MLS conversation to a third-party unfurl worker.
    if (!conversationId || !isUuid(conversationId) || !authenticatedUserId) {
      return json({ error: "Valid conversation_id required" }, 400);
    }
    const member = await isConversationParticipant(config, conversationId, authenticatedUserId);
    if (!member) {
      return json({ error: "Forbidden" }, 403);
    }
    if (await isMlsConversationProtected(config, conversationId, deps.fetchFn)) {
      return json({ status: "ignored", reason: "mls_required", link_preview: null }, 200);
    }

    const preview = await resolveOrFetchPreview(
      config,
      requestedUrl!,
      authenticatedUserId,
      deps,
    );
    return json({ status: preview ? "ready" : "empty", link_preview: preview });
  } catch (error) {
    if (error instanceof SsrfBlockedError) {
      return json({ status: "blocked", reason: error.reason, link_preview: null }, 200);
    }
    console.warn(`unfurl-link failed safely: ${error}`);
    return json({ status: "empty", link_preview: null }, 200);
  }
}

async function handleMessageUnfurl(
  config: UnfurlConfig,
  messageId: string,
  authenticatedUserId: string | null,
  deps: UnfurlDependencies,
): Promise<Response> {
  const message = await fetchMessageById(config, messageId);
  if (!message) {
    return json({ status: "ignored", reason: "message_not_found", link_preview: null }, 200);
  }

  if (authenticatedUserId) {
    const participant = await isConversationParticipant(
      config,
      message.conversation_id,
      authenticatedUserId,
    );
    if (!participant) {
      return json({ error: "Forbidden" }, 403);
    }
  }

  if (await isMlsConversationProtected(config, message.conversation_id, deps.fetchFn)) {
    return json({ status: "ignored", reason: "mls_required", link_preview: null }, 200);
  }

  if (
    message.deleted_at !== null ||
    message.kind !== "text" ||
    message.link_preview_suppressed ||
    message.body === null
  ) {
    return json({ status: "ignored", link_preview: null }, 200);
  }

  if (message.link_preview) {
    return json({ status: "ready", link_preview: message.link_preview }, 200);
  }

  const originalBody = message.body;
  const targetUrl = extractFirstHttpUrl(originalBody);
  if (!targetUrl) {
    return json({ status: "empty", link_preview: null }, 200);
  }

  const quotaOwner = authenticatedUserId ?? message.sender_id;
  const preview = await resolveOrFetchPreview(config, targetUrl, quotaOwner, deps);
  if (preview) {
    const persisted = await persistMessagePreview(config, message.id, originalBody, preview);
    if (!persisted) {
      return json({ status: "ignored", reason: "message_modified", link_preview: null }, 200);
    }
  }
  return json({ status: preview ? "ready" : "empty", link_preview: preview }, 200);
}

async function resolveOrFetchPreview(
  config: UnfurlConfig,
  rawUrl: string,
  quotaUserId: string | null,
  deps: UnfurlDependencies,
): Promise<LinkPreviewPayload | null> {
  const validated = validateUrlSyntaxAndHost(rawUrl, {
    requireHttps: false,
    allowedHostPatterns: config.allowedHostPatterns,
    blockedHostPatterns: config.blockedHostPatterns,
    selfHostname: config.selfHostname,
  });
  const exactHash = await sha256Hex(rawUrl.trim());
  const normalizedUrl = validated.toString();
  const normalizedHash = normalizedUrl === rawUrl.trim() ? exactHash : await sha256Hex(normalizedUrl);

  const cached = await readFreshCacheEntry(config, [exactHash, normalizedHash]);
  if (cached) {
    return cached.status === "ready" ? cached.preview : null;
  }

  // Coalesce concurrent requests within this isolate (e.g. `pg_net` + client fallback).
  const active = inFlightUnfurls.get(normalizedHash);
  if (active) {
    return await active;
  }

  if (quotaUserId) {
    const allowed = await consumeUnfurlQuota(config, quotaUserId, deps.fetchFn);
    if (!allowed) {
      return null;
    }
  }

  const work = (async (): Promise<LinkPreviewPayload | null> => {
    let preview: LinkPreviewPayload | null = null;
    try {
      preview = await unfurlUrlSafely(
        normalizedUrl,
        {
          allowedHostPatterns: config.allowedHostPatterns,
          blockedHostPatterns: config.blockedHostPatterns,
          selfHostname: config.selfHostname,
          rehostImage: (bytes, format, imageHash) =>
            uploadCachedThumbnail(config, bytes, format, imageHash, deps.fetchFn),
        },
        deps,
      );
    } catch (error) {
      if (error instanceof SsrfBlockedError) {
        throw error;
      }
      preview = null;
    }

    await writeCacheEntry(config, exactHash, rawUrl.trim(), preview, deps.fetchFn);
    if (normalizedHash !== exactHash) {
      await writeCacheEntry(config, normalizedHash, normalizedUrl, preview, deps.fetchFn);
    }
    return preview;
  })();

  inFlightUnfurls.set(normalizedHash, work);
  try {
    return await work;
  } finally {
    inFlightUnfurls.delete(normalizedHash);
  }
}

async function uploadCachedThumbnail(
  config: UnfurlConfig,
  bytes: Uint8Array,
  format: SniffedImageFormat,
  imageHash: string,
  fetchFn: typeof fetch,
): Promise<string | null> {
  const objectName = `${imageHash}.${format.extension}`;
  const uploadUrl = `${config.supabaseUrl}/storage/v1/object/${LINK_PREVIEWS_BUCKET}/${objectName}`;
  const response = await fetchFn(uploadUrl, {
    method: "POST",
    headers: {
      apikey: config.serviceRoleKey,
      Authorization: `Bearer ${config.serviceRoleKey}`,
      "Content-Type": format.mimeType,
      "Cache-Control": "public, max-age=86400, immutable",
      "x-upsert": "true",
    },
    body: bytes as unknown as BodyInit,
  });
  if (!response.ok) return null;
  return `${config.supabaseUrl}/storage/v1/object/public/${LINK_PREVIEWS_BUCKET}/${objectName}`;
}

async function verifyUserBearerToken(config: UnfurlConfig, token: string): Promise<string | null> {
  const response = await fetch(`${config.supabaseUrl}/auth/v1/user`, {
    headers: {
      apikey: config.anonKey,
      Authorization: `Bearer ${token}`,
    },
  });
  if (!response.ok) return null;
  const user = await response.json() as { id?: unknown };
  return asNonEmptyString(user.id);
}

/** Only the service-role worker can ask whether MLS blocks legacy server-side URL unfurling. */
export async function isMlsConversationProtected(
  config: UnfurlConfig,
  conversationId: string,
  fetchFn: typeof fetch = fetch,
): Promise<boolean> {
  const response = await fetchFn(`${config.supabaseUrl}/rest/v1/rpc/is_mls_conversation_protected`, {
    method: "POST",
    headers: {
      apikey: config.serviceRoleKey,
      Authorization: `Bearer ${config.serviceRoleKey}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify({ p_conversation_id: conversationId }),
  });
  if (!response.ok) throw new Error("MLS protection status unavailable");
  const protectedConversation: unknown = await response.json();
  if (typeof protectedConversation !== "boolean") throw new Error("Invalid MLS protection status response");
  return protectedConversation;
}

async function isConversationParticipant(
  config: UnfurlConfig,
  conversationId: string,
  userId: string,
): Promise<boolean> {
  const params = new URLSearchParams({
    conversation_id: `eq.${conversationId}`,
    user_id: `eq.${userId}`,
    select: "user_id",
    limit: "1",
  });
  const response = await fetch(
    `${config.supabaseUrl}/rest/v1/conversation_participants?${params.toString()}`,
    {
      headers: {
        apikey: config.serviceRoleKey,
        Authorization: `Bearer ${config.serviceRoleKey}`,
      },
    },
  );
  if (!response.ok) return false;
  const rows = await response.json() as unknown[];
  return rows.length > 0;
}

async function fetchMessageById(
  config: UnfurlConfig,
  messageId: string,
): Promise<StoredMessageRow | null> {
  const params = new URLSearchParams({
    id: `eq.${messageId}`,
    select: "id,conversation_id,sender_id,kind,body,deleted_at,link_preview,link_preview_suppressed",
    limit: "1",
  });
  const response = await fetch(`${config.supabaseUrl}/rest/v1/messages?${params.toString()}`, {
    headers: {
      apikey: config.serviceRoleKey,
      Authorization: `Bearer ${config.serviceRoleKey}`,
    },
  });
  if (!response.ok) return null;
  const rows = await response.json() as StoredMessageRow[];
  return rows[0] ?? null;
}

/**
 * Atomically writes `link_preview` ONLY if the row is still an active non-suppressed `text`
 * message whose `body` matches `expectedBody` and whose `link_preview` is still `null` (G-03).
 * A concurrent `edit_message` or `delete_message_for_everyone` causes 0 rows to match cleanly.
 */
export async function persistMessagePreview(
  config: UnfurlConfig,
  messageId: string,
  expectedBody: string,
  preview: LinkPreviewPayload,
  fetchFn: typeof fetch = fetch,
): Promise<boolean> {
  const params = new URLSearchParams({
    id: `eq.${messageId}`,
    deleted_at: "is.null",
    kind: "eq.text",
    link_preview_suppressed: "eq.false",
    link_preview: "is.null",
    body: `eq.${expectedBody}`,
    select: "id",
  });
  const response = await fetchFn(`${config.supabaseUrl}/rest/v1/messages?${params.toString()}`, {
    method: "PATCH",
    headers: {
      apikey: config.serviceRoleKey,
      Authorization: `Bearer ${config.serviceRoleKey}`,
      "Content-Type": "application/json",
      Prefer: "return=representation",
    },
    body: JSON.stringify({
      link_preview: preview,
      updated_at: new Date().toISOString(),
    }),
  });
  if (!response.ok) return false;
  const updatedRows = await response.json() as unknown[];
  return Array.isArray(updatedRows) && updatedRows.length > 0;
}

async function readFreshCacheEntry(
  config: UnfurlConfig,
  hashes: string[],
): Promise<CacheRow | null> {
  const unique = Array.from(new Set(hashes)).slice(0, 2);
  if (unique.length === 0) return null;
  const params = new URLSearchParams({
    url_hash: `in.(${unique.join(",")})`,
    expires_at: `gt.${new Date().toISOString()}`,
    select: "url_hash,normalized_url,status,preview,expires_at",
    limit: "1",
  });
  const response = await fetch(
    `${config.supabaseUrl}/rest/v1/link_preview_cache?${params.toString()}`,
    {
      headers: {
        apikey: config.serviceRoleKey,
        Authorization: `Bearer ${config.serviceRoleKey}`,
      },
    },
  );
  if (!response.ok) return null;
  const rows = await response.json() as CacheRow[];
  return rows[0] ?? null;
}

async function writeCacheEntry(
  config: UnfurlConfig,
  urlHash: string,
  normalizedUrl: string,
  preview: LinkPreviewPayload | null,
  fetchFn: typeof fetch = fetch,
): Promise<void> {
  if (normalizedUrl.length < 8 || normalizedUrl.length > MAX_URL_LENGTH) return;
  const ttlSeconds = preview ? READY_CACHE_TTL_SECONDS : EMPTY_CACHE_TTL_SECONDS;
  const now = new Date();
  const expiresAt = new Date(now.getTime() + ttlSeconds * 1_000).toISOString();
  await fetchFn(`${config.supabaseUrl}/rest/v1/link_preview_cache?on_conflict=url_hash`, {
    method: "POST",
    headers: {
      apikey: config.serviceRoleKey,
      Authorization: `Bearer ${config.serviceRoleKey}`,
      "Content-Type": "application/json",
      Prefer: "resolution=merge-duplicates,return=minimal",
    },
    body: JSON.stringify({
      url_hash: urlHash,
      normalized_url: normalizedUrl,
      status: preview ? "ready" : "empty",
      preview,
      fetched_at: now.toISOString(),
      expires_at: expiresAt,
    }),
  }).catch(() => undefined);
}

export async function consumeUnfurlQuota(
  config: UnfurlConfig,
  userId: string,
  fetchFn: typeof fetch = fetch,
): Promise<boolean> {
  const response = await fetchFn(`${config.supabaseUrl}/rest/v1/rpc/consume_link_unfurl_quota`, {
    method: "POST",
    headers: {
      apikey: config.serviceRoleKey,
      Authorization: `Bearer ${config.serviceRoleKey}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify({
      p_user_id: userId,
      p_limit: RATE_LIMIT_PER_MINUTE,
    }),
  });
  // Fail closed (`false`) if quota check cannot be verified (review F-04).
  if (!response.ok) return false;
  const allowed = await response.json();
  return allowed === true;
}

function isUuid(value: string): boolean {
  return /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(value);
}

function asNonEmptyString(value: unknown): string | null {
  return typeof value === "string" && value.trim().length > 0 ? value.trim() : null;
}

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

if (import.meta.main) {
  Deno.serve((request: Request) => handleRequest(request));
}
