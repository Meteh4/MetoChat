// Copyright MetoChat contributors.
// unfurl-link: Server-side Open Graph / HTML metadata unfurl worker with strict SSRF allowlist
// enforcement (ADR 0045).
//
// Security model:
//   - Clients NEVER fetch HTML directly (preventing client IP disclosure, tracking pixels, and
//     inconsistent parser surface across Android/iOS/Desktop).
//   - Clients NEVER write `public.messages.link_preview` directly (preventing forged phishing
//     cards whose title/domain claims another brand).
//   - Every target URL, redirect hop, and candidate `og:image` URL is checked against a positive
//     SSRF policy before any socket reads response bytes:
//       1. Protocol allowlist (`https:` and `http:` for pages; `https:` ONLY for `image_url`,
//          with `https:` -> `http:` redirect downgrade blocked).
//       2. Port allowlist (standard default port only: 443 for `https:`, 80 for `http:`).
//       3. Hostname validation (no userinfo credentials, no IPv4/IPv6/hex/octal/integer literals,
//          no single-label names, no internal/special-use TLDs, never this Supabase project host)
//          plus host allowlist matching (`LINK_PREVIEW_ALLOWED_HOSTS`, wildcard `*` by default).
//       4. DNS resolution (`A` + `AAAA`) before EVERY hop and re-verified after response headers,
//          requiring at least one address and requiring EVERY resolved address to belong to IANA
//          Global Unicast public address space (blocking RFC1918, loopback, link-local/IMDS
//          169.254.0.0/16, CGNAT 100.64.0.0/10, multicast, ULA, IPv4-mapped IPv6, Teredo, 6to4
//          private embeds, NAT64 private embeds, documentation/benchmark ranges).
//       5. Content-Type allowlist (`text/html`, `application/xhtml+xml`), 4 s timeout, max 3
//          manual redirects, streaming read capped at 256 KiB with early stop at `</head>`.

export const FETCH_TIMEOUT_MS = 4_000;
export const MAX_REDIRECTS = 3;
export const MAX_HTML_BYTES = 256 * 1024;
export const MAX_URL_LENGTH = 2_048;
export const MAX_TITLE_LENGTH = 200;
export const MAX_DESCRIPTION_LENGTH = 400;
export const MAX_SITE_NAME_LENGTH = 80;
export const MAX_DOMAIN_LENGTH = 253;
export const READY_CACHE_TTL_SECONDS = 24 * 60 * 60;
export const EMPTY_CACHE_TTL_SECONDS = 60 * 60;
export const RATE_LIMIT_PER_MINUTE = 20;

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
const LINK_BOT_USER_AGENT = "MetoChatLinkPreview/1.0 (+https://metochat.app)";
const UTF8_ENCODER = new TextEncoder();

export interface LinkPreviewPayload {
  url: string;
  domain: string;
  title?: string;
  description?: string;
  site_name?: string;
  image_url?: string;
}

export interface UnfurlConfig {
  supabaseUrl: string;
  serviceRoleKey: string;
  anonKey: string;
  webhookSecret: string | null;
  allowedHostPatterns: string[];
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
  if (!raw || raw.trim().length === 0 || raw.trim() === "*") return ["*"];
  const parsed = raw
    .split(",")
    .map((entry) => entry.trim().toLowerCase().replace(/\.+$/, ""))
    .filter((entry) => entry.length > 0);
  return parsed.length > 0 ? parsed : ["*"];
}

export function isHostInAllowlist(hostname: string, patterns: string[]): boolean {
  const host = hostname.toLowerCase().replace(/\.+$/, "");
  if (patterns.includes("*")) return true;
  for (const pattern of patterns) {
    if (pattern === host) return true;
    if (pattern.startsWith("*.") && pattern.length > 2) {
      const suffix = pattern.slice(1); // e.g. ".github.com"
      if (host.endsWith(suffix) && host.length > suffix.length) {
        return true;
      }
    }
  }
  return false;
}

/**
 * Strictly parses a dotted-quad IPv4 address into an unsigned 32-bit integer, or returns `null` if
 * not a canonical 4-octet decimal IPv4 literal.
 */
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
  [0x00000000, 8], // 0.0.0.0/8 "This network"
  [0x0a000000, 8], // 10.0.0.0/8 Private-Use (RFC 1918)
  [0x64400000, 10], // 100.64.0.0/10 Shared CGNAT / Tailscale / cloud metadata (RFC 6598)
  [0x7f000000, 8], // 127.0.0.0/8 Loopback
  [0xa9fe0000, 16], // 169.254.0.0/16 Link-local / Cloud IMDS (AWS/GCP/Azure)
  [0xac100000, 12], // 172.16.0.0/12 Private-Use (RFC 1918)
  [0xc0000000, 24], // 192.0.0.0/24 IETF Protocol Assignments
  [0xc0000200, 24], // 192.0.2.0/24 TEST-NET-1
  [0xc0586300, 24], // 192.88.99.0/24 6to4 Relay Anycast
  [0xc0a80000, 16], // 192.168.0.0/16 Private-Use (RFC 1918)
  [0xc6120000, 15], // 198.18.0.0/15 Benchmarking
  [0xc6336400, 24], // 198.51.100.0/24 TEST-NET-2
  [0xcb007100, 24], // 203.0.113.0/24 TEST-NET-3
  [0xe0000000, 4], // 224.0.0.0/4 Multicast
  [0xf0000000, 4], // 240.0.0.0/4 Reserved for Future Use + Broadcast 255.255.255.255
];

export function isGlobalUnicastIpv4(ip: number): boolean {
  for (const [base, bits] of RESERVED_IPV4_CIDRS) {
    if (inCidr4(ip, base, bits)) return false;
  }
  return true;
}

/**
 * Parses an IPv6 address string (without surrounding `[` `]`) into an unsigned 128-bit `bigint`,
 * including compressed `::` notation and trailing dotted-quad IPv4 forms.
 */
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

/**
 * Positive Global Unicast IPv6 allowlist:
 *   1. MUST lie inside IANA Global Unicast `2000::/3` (automatically excluding `::/128`, `::1`,
 *      `::ffff:0:0/96` IPv4-mapped IPv6, `100::/64` discard, `fc00::/7` ULA, `fe80::/10`
 *      link-local, and `ff00::/8` multicast).
 *   2. Rejects non-routable / special IANA allocations inside `2000::/3` (`2001::/32` Teredo,
 *      `2001:2::/48` benchmarking, `2001:10::/28` ORCHID, `2001:20::/28` ORCHIDv2,
 *      `2001:db8::/32` documentation, `2620:4f:8000::/48` Direct Delegation AS112).
 *   3. Validates embedded IPv4 addresses inside `2002::/16` (6to4) and `64:ff9b::/96` /
 *      `64:ff9b:1::/48` (NAT64) so `2002:7f00:0001::1` (`127.0.0.1`) cannot bypass IPv4 checks.
 */
export function isGlobalUnicastIpv6(ip: bigint): boolean {
  // Check NAT64 prefixes explicitly (outside 2000::/3 so blocked anyway, kept explicit for defense).
  if (inCidr6(ip, 0x0064ff9bn << 96n, 96) || inCidr6(ip, 0x0064ff9b0001n << 80n, 48)) {
    const embeddedV4 = Number(ip & 0xffffffffn) >>> 0;
    return isGlobalUnicastIpv4(embeddedV4);
  }

  // Positive Global Unicast gate: top 3 bits MUST be 001 (`2000::/3`).
  if ((ip >> 125n) !== 0b001n) {
    return false;
  }

  // Special-purpose allocations within 2000::/3 (RFC 6890):
  if (inCidr6(ip, 0x20010000n << 96n, 32)) return false; // Teredo
  if (inCidr6(ip, 0x200100020000n << 80n, 48)) return false; // Benchmarking
  if (inCidr6(ip, 0x20010010n << 96n, 28)) return false; // ORCHID
  if (inCidr6(ip, 0x20010020n << 96n, 28)) return false; // ORCHIDv2
  if (inCidr6(ip, 0x20010db8n << 96n, 32)) return false; // Documentation

  // 6to4 (`2002::/16`) embeds a 32-bit IPv4 address in bits 16..47: require that IPv4 to be public!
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
  // Block single-number / hex / octal IPv4 forms such as `2130706433`, `0x7f000001`, `0177.0.0.1`.
  if (/^(?:0x[0-9a-f]+|[0-9]+)$/i.test(trimmed)) return true;
  if (/^[0-9x.]+$/i.test(trimmed)) return true;
  return false;
}

export function validateUrlSyntaxAndHost(
  rawUrl: string,
  options: {
    requireHttps: boolean;
    allowedHostPatterns: string[];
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
  return candidate.length >= 8 && candidate.length <= MAX_URL_LENGTH ? candidate : null;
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

/**
 * Removes control characters, zero-width spoofing marks, and Unicode directional overrides
 * (RTLO/LRO/RLI/FSI/PDI) so untrusted page titles/descriptions cannot visually spoof domains or text.
 */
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
    selfHostname: string;
  },
): LinkPreviewPayload | null {
  // Strip script, style, noscript, svg, template blocks before scanning tags.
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
        selfHostname: options.selfHostname,
      });
      imageUrl = validatedImage.toString();
    } catch {
      // Drop cleartext HTTP, non-allowlisted, private-host, or malformed subresource URLs safely.
      imageUrl = undefined;
    }
  }

  if (!title && !description && !imageUrl) {
    return null;
  }

  // Anti-spoofing invariant: `url` and `domain` ALWAYS come from `finalUrl` (the verified HTTP
  // destination), NEVER from untrusted `<meta property="og:url">` markup on the page.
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

export async function unfurlUrlSafely(
  rawUrl: string,
  options: {
    allowedHostPatterns: string[];
    selfHostname: string;
  },
  deps: UnfurlDependencies = { fetchFn: fetch, dns: defaultDnsResolver },
): Promise<LinkPreviewPayload | null> {
  let currentUrl = validateUrlSyntaxAndHost(rawUrl, {
    requireHttps: false,
    allowedHostPatterns: options.allowedHostPatterns,
    selfHostname: options.selfHostname,
  });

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
          selfHostname: options.selfHostname,
        });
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

    // Re-verify DNS after response headers arrive to defeat 0-TTL DNS rebinding to internal IPs.
    await verifyHostnameResolvesStrictlyPublic(currentUrl.hostname, deps.dns);

    const html = await readHtmlHeadBounded(response, MAX_HTML_BYTES);
    const preview = parseLinkPreviewHtml(html, currentUrl, options);
    if (preview?.image_url) {
      try {
        const imageHost = new URL(preview.image_url).hostname;
        await verifyHostnameResolvesStrictlyPublic(imageHost, deps.dns);
      } catch {
        delete preview.image_url;
        if (!preview.title && !preview.description) {
          return null;
        }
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
  const chunks: Uint8Array[] = [];
  let totalBytes = 0;
  const decoder = new TextDecoder("utf-8", { fatal: false });
  let decodedSoFar = "";

  try {
    while (totalBytes < maxBytes) {
      const { done, value } = await reader.read();
      if (done || !value) break;
      const remaining = maxBytes - totalBytes;
      const slice = value.byteLength > remaining ? value.subarray(0, remaining) : value;
      chunks.push(slice);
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
    selfHostname,
  };
}

export async function handleRequest(
  request: Request,
  deps: UnfurlDependencies = { fetchFn: fetch, dns: defaultDnsResolver },
): Promise<Response> {
  if (request.method !== "POST") {
    return json({ error: "Method not allowed" }, 405);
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

    if (conversationId && isUuid(conversationId) && authenticatedUserId) {
      const member = await isConversationParticipant(config, conversationId, authenticatedUserId);
      if (!member) {
        return json({ error: "Forbidden" }, 403);
      }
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

  if (
    message.deleted_at !== null ||
    message.kind !== "text" ||
    message.link_preview_suppressed
  ) {
    return json({ status: "ignored", link_preview: null }, 200);
  }

  if (message.link_preview) {
    return json({ status: "ready", link_preview: message.link_preview }, 200);
  }

  const targetUrl = extractFirstHttpUrl(message.body);
  if (!targetUrl) {
    return json({ status: "empty", link_preview: null }, 200);
  }

  const quotaOwner = authenticatedUserId ?? message.sender_id;
  const preview = await resolveOrFetchPreview(config, targetUrl, quotaOwner, deps);
  if (preview) {
    await persistMessagePreview(config, message.id, preview);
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
    selfHostname: config.selfHostname,
  });
  const exactHash = await sha256Hex(rawUrl.trim());
  const normalizedUrl = validated.toString();
  const normalizedHash = normalizedUrl === rawUrl.trim() ? exactHash : await sha256Hex(normalizedUrl);

  const cached = await readFreshCacheEntry(config, [exactHash, normalizedHash]);
  if (cached) {
    return cached.status === "ready" ? cached.preview : null;
  }

  if (quotaUserId) {
    const allowed = await consumeUnfurlQuota(config, quotaUserId);
    if (!allowed) {
      return null;
    }
  }

  let preview: LinkPreviewPayload | null = null;
  try {
    preview = await unfurlUrlSafely(
      normalizedUrl,
      {
        allowedHostPatterns: config.allowedHostPatterns,
        selfHostname: config.selfHostname,
      },
      deps,
    );
  } catch (error) {
    if (error instanceof SsrfBlockedError) {
      throw error;
    }
    preview = null;
  }

  await writeCacheEntry(config, exactHash, rawUrl.trim(), preview);
  if (normalizedHash !== exactHash) {
    await writeCacheEntry(config, normalizedHash, normalizedUrl, preview);
  }
  return preview;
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

async function persistMessagePreview(
  config: UnfurlConfig,
  messageId: string,
  preview: LinkPreviewPayload,
): Promise<void> {
  const params = new URLSearchParams({
    id: `eq.${messageId}`,
    deleted_at: "is.null",
    kind: "eq.text",
    link_preview_suppressed: "eq.false",
  });
  await fetch(`${config.supabaseUrl}/rest/v1/messages?${params.toString()}`, {
    method: "PATCH",
    headers: {
      apikey: config.serviceRoleKey,
      Authorization: `Bearer ${config.serviceRoleKey}`,
      "Content-Type": "application/json",
      Prefer: "return=minimal",
    },
    body: JSON.stringify({
      link_preview: preview,
      updated_at: new Date().toISOString(),
    }),
  });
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
): Promise<void> {
  if (normalizedUrl.length < 8 || normalizedUrl.length > MAX_URL_LENGTH) return;
  const ttlSeconds = preview ? READY_CACHE_TTL_SECONDS : EMPTY_CACHE_TTL_SECONDS;
  const now = new Date();
  const expiresAt = new Date(now.getTime() + ttlSeconds * 1_000).toISOString();
  await fetch(`${config.supabaseUrl}/rest/v1/link_preview_cache?on_conflict=url_hash`, {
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

async function consumeUnfurlQuota(config: UnfurlConfig, userId: string): Promise<boolean> {
  const response = await fetch(`${config.supabaseUrl}/rest/v1/rpc/consume_link_unfurl_quota`, {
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
  if (!response.ok) return true;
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
