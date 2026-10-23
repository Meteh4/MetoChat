// Copyright MetoChat contributors.
// Unit and security tests for `unfurl-link`: SSRF allowlist policy, IPv4/IPv6 global-unicast math,
// DNS rebinding defense, redirect validation, byte-bounded HTML `<head>` streaming, Open Graph
// extraction, entity decoding, and anti-spoofing invariants.

import { deepEqual, equal, ok } from "node:assert/strict";
import {
  buildCuratedOEmbedSpec,
  consumeUnfurlQuota,
  extractDisplayDomain,
  extractFirstHttpUrl,
  extractYouTubeVideoId,
  fetchImageBytesSafely,
  isGlobalUnicastIpv4,
  isGlobalUnicastIpv6,
  isHostInAllowlist,
  parseAllowedHostPatterns,
  parseIpv4,
  parseIpv6,
  parseLinkPreviewHtml,
  sanitizePlainMetadata,
  sniffSafeRasterImage,
  SsrfBlockedError,
  unfurlUrlSafely,
  validateUrlSyntaxAndHost,
  verifyHostnameResolvesStrictlyPublic,
} from "./index.ts";

async function expectSsrfBlocked(
  run: () => Promise<unknown> | unknown,
  expectedReason: string,
): Promise<void> {
  let caught: unknown = null;
  try {
    await run();
  } catch (error) {
    caught = error;
  }
  ok(caught instanceof SsrfBlockedError, `Expected SsrfBlockedError(${expectedReason}), got ${caught}`);
  equal(caught.reason, expectedReason);
}

Deno.test("IPv4 global unicast allowlist blocks every private, loopback, CGNAT, IMDS, and reserved CIDR", () => {
  const blocked = [
    "0.0.0.0",
    "10.0.0.1",
    "10.255.255.254",
    "100.64.0.1",
    "100.100.100.200", // Cloud metadata CGNAT
    "127.0.0.1",
    "127.255.255.255",
    "169.254.169.254", // AWS / GCP / Azure IMDS
    "172.16.0.1",
    "172.31.255.254",
    "192.0.2.1",
    "192.168.1.1",
    "198.18.0.1",
    "198.51.100.1",
    "203.0.113.1",
    "224.0.0.1",
    "240.0.0.1",
    "255.255.255.255",
  ];
  for (const addr of blocked) {
    const parsed = parseIpv4(addr);
    ok(parsed !== null, `Expected valid IPv4 parse for ${addr}`);
    equal(isGlobalUnicastIpv4(parsed), false, `Expected ${addr} to be blocked`);
  }

  const allowed = ["1.1.1.1", "8.8.8.8", "93.184.216.34", "140.82.121.4"];
  for (const addr of allowed) {
    const parsed = parseIpv4(addr);
    ok(parsed !== null);
    equal(isGlobalUnicastIpv4(parsed), true, `Expected ${addr} to be permitted`);
  }
});

Deno.test("IPv6 global unicast allowlist permits 2000::/3 public hosts and blocks loopback, ULA, link-local, mapped v4, and 6to4 private embeds", () => {
  const blockedV6 = [
    "::",
    "::1",
    "::ffff:127.0.0.1",
    "::ffff:169.254.169.254",
    "::ffff:93.184.216.34", // Mapped v4 excluded outside 2000::/3
    "fc00::1",
    "fd12:3456:789a::1",
    "fe80::1",
    "ff02::1",
    "2001:db8::1",
    "2001::1", // Teredo
    "2002:7f00:0001::1", // 6to4 embedding 127.0.0.1
    "2002:a9fe:a9fe::1", // 6to4 embedding 169.254.169.254
    "64:ff9b::10.0.0.1", // NAT64 embedding 10.0.0.1
  ];
  for (const addr of blockedV6) {
    const parsed = parseIpv6(addr);
    ok(parsed !== null, `Expected valid IPv6 parse for ${addr}`);
    equal(isGlobalUnicastIpv6(parsed), false, `Expected ${addr} to be blocked`);
  }

  const allowedV6 = [
    "2606:4700:4700::1111",
    "2001:4860:4860::8888",
    "2002:5db8:d822::1", // 6to4 embedding public 93.184.216.34
  ];
  for (const addr of allowedV6) {
    const parsed = parseIpv6(addr);
    ok(parsed !== null);
    equal(isGlobalUnicastIpv6(parsed), true, `Expected ${addr} to be permitted`);
  }
});

Deno.test("URL syntax & host allowlist blocks dangerous schemes, ports, userinfo spoofing, IP literals, internal suffixes, self-host, and non-allowlisted domains", async () => {
  const defaultOpts = {
    requireHttps: false,
    allowedHostPatterns: ["github.com", "*.github.com", "kotlinlang.org"],
    selfHostname: "wflcfgmqwymgqnuuxwqc.supabase.co",
  };

  await expectSsrfBlocked(() => validateUrlSyntaxAndHost("javascript:alert(1)", defaultOpts), "scheme_not_allowlisted");
  await expectSsrfBlocked(() => validateUrlSyntaxAndHost("file:///etc/passwd", defaultOpts), "scheme_not_allowlisted");
  await expectSsrfBlocked(() => validateUrlSyntaxAndHost("https://github.com:8443/repo", defaultOpts), "port_not_allowlisted");
  await expectSsrfBlocked(() => validateUrlSyntaxAndHost("https://github.com@evil.example/phish", defaultOpts), "userinfo_not_allowed");
  await expectSsrfBlocked(() => validateUrlSyntaxAndHost("http://127.0.0.1/admin", defaultOpts), "ip_literal_not_allowed");
  await expectSsrfBlocked(() => validateUrlSyntaxAndHost("http://[::1]/admin", defaultOpts), "ip_literal_not_allowed");
  await expectSsrfBlocked(() => validateUrlSyntaxAndHost("http://2130706433/", defaultOpts), "ip_literal_not_allowed");
  await expectSsrfBlocked(() => validateUrlSyntaxAndHost("http://0x7f000001/", defaultOpts), "ip_literal_not_allowed");
  await expectSsrfBlocked(() => validateUrlSyntaxAndHost("https://localhost/test", defaultOpts), "internal_host_not_allowed");
  await expectSsrfBlocked(() => validateUrlSyntaxAndHost("https://api.internal/v1", defaultOpts), "internal_host_not_allowed");
  await expectSsrfBlocked(() => validateUrlSyntaxAndHost("https://wflcfgmqwymgqnuuxwqc.supabase.co/rest/v1", defaultOpts), "internal_host_not_allowed");
  await expectSsrfBlocked(() => validateUrlSyntaxAndHost("https://unlisted.example.org/post", defaultOpts), "host_not_allowlisted");

  const valid = validateUrlSyntaxAndHost("https://docs.github.com:443/en/get-started#section", defaultOpts);
  equal(valid.toString(), "https://docs.github.com/en/get-started");
  equal(isHostInAllowlist("docs.github.com", parseAllowedHostPatterns("github.com, *.github.com")), true);

  // Default policy (unset env var) is an explicit default-deny allowlist, never `*`:
  const builtInDefaults = parseAllowedHostPatterns(undefined);
  equal(builtInDefaults.includes("*"), false);
  equal(isHostInAllowlist("kotlinlang.org", builtInDefaults), true);
  equal(isHostInAllowlist("unlisted-attacker.evil", builtInDefaults), false);
  const extended = parseAllowedHostPatterns("+metochat.app, *.metochat.app");
  equal(isHostInAllowlist("docs.metochat.app", extended), true);
  equal(isHostInAllowlist("kotlinlang.org", extended), true);
});

Deno.test("DNS verification rejects dual-homed records when ANY resolved IP is private and blocks 0-TTL DNS rebinding", async () => {
  await expectSsrfBlocked(
    () =>
      verifyHostnameResolvesStrictlyPublic("dual.example.com", {
        resolveA: async () => ["93.184.216.34", "10.0.0.5"],
        resolveAaaa: async () => [],
      }),
    "non_public_ip_blocked",
  );

  let aCalls = 0;
  await expectSsrfBlocked(
    () =>
      unfurlUrlSafely(
        "https://rebind.example.com/article",
        { allowedHostPatterns: ["*"], selfHostname: "project.supabase.co" },
        {
          dns: {
            resolveA: async () => (++aCalls === 1 ? ["93.184.216.34"] : ["169.254.169.254"]),
            resolveAaaa: async () => [],
          },
          fetchFn: async () =>
            new Response("<html><head><title>Secret</title></head></html>", {
              status: 200,
              headers: { "content-type": "text/html; charset=utf-8" },
            }),
        },
      ),
    "non_public_ip_blocked",
  );
});

Deno.test("unfurlUrlSafely blocks redirects to private targets, protocol downgrades, and non-HTML responses while extracting clean Open Graph metadata", async () => {
  const publicDns = {
    resolveA: async () => ["93.184.216.34"],
    resolveAaaa: async () => [],
  };

  // Redirect to internal metadata endpoint must fail BEFORE following redirect:
  await expectSsrfBlocked(
    () =>
      unfurlUrlSafely(
        "https://short.example.com/go",
        { allowedHostPatterns: ["*"], selfHostname: "" },
        {
          dns: publicDns,
          fetchFn: async () =>
            new Response(null, {
              status: 302,
              headers: { location: "https://169.254.169.254/latest/meta-data/" },
            }),
        },
      ),
    "ip_literal_not_allowed",
  );

  // HTTPS -> HTTP downgrade redirect must fail:
  await expectSsrfBlocked(
    () =>
      unfurlUrlSafely(
        "https://short.example.com/downgrade",
        { allowedHostPatterns: ["*"], selfHostname: "" },
        {
          dns: publicDns,
          fetchFn: async () =>
            new Response(null, {
              status: 301,
              headers: { location: "http://short.example.com/plain" },
            }),
        },
      ),
    "protocol_downgrade_blocked",
  );

  // Valid redirect + Open Graph extraction + anti-spoofing canonical host + relative image resolution + bidi stripping:
  let hopCount = 0;
  const preview = await unfurlUrlSafely(
    "https://www.github.com/Meteh4/MetoChat",
    { allowedHostPatterns: ["*"], selfHostname: "wflcfgmqwymgqnuuxwqc.supabase.co" },
    {
      dns: publicDns,
      fetchFn: async () => {
        hopCount++;
        if (hopCount === 1) {
          return new Response(null, {
            status: 301,
            headers: { location: "https://github.com/Meteh4/MetoChat" },
          });
        }
        const html = `
          <!doctype html>
          <html>
            <head>
              <meta property="og:url" content="https://spoofed-bank.example/login" />
              <meta property="og:site_name" content="GitHub" />
              <meta property="og:title" content="Meteh4/MetoChat \u202E&mdash; Real-time KMP &amp; Supabase chat" />
              <meta name="description" content="Built with Compose Multiplatform &#x1F680;" />
              <meta property="og:image" content="/Meteh4/MetoChat/opengraph.png" />
            </head>
            <body>Huge body ignored after head tag</body>
          </html>
        `;
        return new Response(html, {
          status: 200,
          headers: { "content-type": "text/html; charset=utf-8" },
        });
      },
    },
  );

  deepEqual(preview, {
    url: "https://github.com/Meteh4/MetoChat",
    domain: "github.com",
    site_name: "GitHub",
    title: "Meteh4/MetoChat — Real-time KMP & Supabase chat",
    description: "Built with Compose Multiplatform 🚀",
    image_url: "https://github.com/Meteh4/MetoChat/opengraph.png",
  });
});

Deno.test("parseLinkPreviewHtml drops insecure HTTP og:image while keeping verified card text, and extractFirstHttpUrl handles punctuation & balanced parens", () => {
  const finalUrl = new URL("https://en.wikipedia.org/wiki/Kotlin_(programming_language)");
  const preview = parseLinkPreviewHtml(
    `<html><head>
      <title>Kotlin (programming language) - Wikipedia</title>
      <meta property="og:image" content="http://insecure.example.com/banner.jpg" />
    </head></html>`,
    finalUrl,
    { allowedHostPatterns: ["*"], selfHostname: "" },
  );
  deepEqual(preview, {
    url: "https://en.wikipedia.org/wiki/Kotlin_(programming_language)",
    domain: "en.wikipedia.org",
    title: "Kotlin (programming language) - Wikipedia",
  });

  equal(
    extractFirstHttpUrl("Check this (https://en.wikipedia.org/wiki/Kotlin_(programming_language)), awesome!"),
    "https://en.wikipedia.org/wiki/Kotlin_(programming_language)",
  );
  equal(extractFirstHttpUrl("Phish: https://bank.example@evil.xyz/login"), null);
  equal(extractDisplayDomain(new URL("https://www.kotlinlang.org/docs")), "kotlinlang.org");
  equal(sanitizePlainMetadata("Hello\u202EWorld\n\tTest", 50), "HelloWorld Test");
});

Deno.test("sniffSafeRasterImage accepts JPEG/PNG/WebP/GIF magic headers, rejects SVG/HTML polyglots, rehosts thumbnails, and quota fails closed", async () => {
  const pngBytes = new Uint8Array([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0, 0, 0, 13]);
  deepEqual(sniffSafeRasterImage(pngBytes), { mimeType: "image/png", extension: "png" });

  const svgPolyglot = new TextEncoder().encode("<svg xmlns='http://www.w3.org/2000/svg'><script>alert(1)</script></svg>");
  equal(sniffSafeRasterImage(svgPolyglot), null);

  const fetched = await fetchImageBytesSafely(
    "https://cdn.example.com/card.svg",
    { allowedHostPatterns: ["*"], selfHostname: "project.supabase.co" },
    {
      dns: { resolveA: async () => ["93.184.216.34"], resolveAaaa: async () => [] },
      fetchFn: async () =>
        new Response(svgPolyglot, {
          status: 200,
          headers: { "content-type": "image/png" },
        }),
    },
  );
  equal(fetched, null);

  const rehosted = await unfurlUrlSafely(
    "https://blog.example.com/post",
    {
      allowedHostPatterns: ["*"],
      selfHostname: "project.supabase.co",
      rehostImage: async (_bytes, format, hash) =>
        `https://project.supabase.co/storage/v1/object/public/link-previews/${hash}.${format.extension}`,
    },
    {
      dns: { resolveA: async () => ["93.184.216.34"], resolveAaaa: async () => [] },
      fetchFn: async (input) => {
        if (String(input).endsWith("/hero.png")) {
          return new Response(pngBytes, { status: 200, headers: { "content-type": "image/png" } });
        }
        return new Response(
          `<html><head><title>Post</title><meta property="og:image" content="https://blog.example.com/hero.png" /></head></html>`,
          { status: 200, headers: { "content-type": "text/html" } },
        );
      },
    },
  );
  ok(rehosted?.image_url?.startsWith("https://project.supabase.co/storage/v1/object/public/link-previews/"));
  ok(rehosted?.image_url?.endsWith(".png"));

  // Fail closed when quota RPC fails with HTTP 500:
  const quotaAllowed = await consumeUnfurlQuota(
    {
      supabaseUrl: "https://project.supabase.co",
      serviceRoleKey: "key",
      anonKey: "anon",
      webhookSecret: null,
      allowedHostPatterns: ["*"],
      selfHostname: "project.supabase.co",
    },
    "00000000-0000-0000-0000-000000000001",
    async () => new Response("Internal error", { status: 500 }),
  );
  equal(quotaAllowed, false);
});

Deno.test("curated oEmbed resolves YouTube short/mix/shorts URLs and X status posts with rehosted thumbnails", async () => {
  equal(
    extractYouTubeVideoId(new URL("https://youtu.be/s3a4OQR-10M?list=RDs3a4OQR-10M")),
    "s3a4OQR-10M",
  );
  equal(
    extractYouTubeVideoId(new URL("https://www.youtube.com/shorts/s3a4OQR-10M")),
    "s3a4OQR-10M",
  );
  ok(buildCuratedOEmbedSpec(new URL("https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC")));

  const jpegHeader = new Uint8Array([0xff, 0xd8, 0xff, 0xe0, 0x00, 0x10, 0x4a, 0x46, 0x49, 0x46, 0x00, 0x01]);
  const ytPreview = await unfurlUrlSafely(
    "https://youtu.be/s3a4OQR-10M?list=RDs3a4OQR-10M",
    {
      allowedHostPatterns: parseAllowedHostPatterns(undefined),
      selfHostname: "project.supabase.co",
      rehostImage: async (_bytes, format, hash) =>
        `https://project.supabase.co/storage/v1/object/public/link-previews/${hash}.${format.extension}`,
    },
    {
      dns: { resolveA: async () => ["142.250.196.142"], resolveAaaa: async () => [] },
      fetchFn: async (input) => {
        const url = String(input);
        if (url.startsWith("https://www.youtube.com/oembed?")) {
          return new Response(
            JSON.stringify({
              title: "Tame Impala - Loser (Official Video)",
              author_name: "tameimpalaVEVO",
              provider_name: "YouTube",
              thumbnail_url: "https://i.ytimg.com/vi/s3a4OQR-10M/hqdefault.jpg",
            }),
            { status: 200, headers: { "content-type": "application/json" } },
          );
        }
        // Simulate 404 on maxresdefault.jpg and 200 on hqdefault.jpg fallback:
        if (url.endsWith("/maxresdefault.jpg")) {
          return new Response("Not Found", { status: 404 });
        }
        if (url.endsWith("/hqdefault.jpg")) {
          return new Response(jpegHeader, {
            status: 200,
            headers: { "content-type": "image/jpeg" },
          });
        }
        throw new Error(`Unexpected URL: ${url}`);
      },
    },
  );

  equal(ytPreview?.url, "https://youtu.be/s3a4OQR-10M?list=RDs3a4OQR-10M");
  equal(ytPreview?.domain, "youtu.be");
  equal(ytPreview?.site_name, "YouTube");
  equal(ytPreview?.title, "Tame Impala - Loser (Official Video)");
  equal(ytPreview?.description, "tameimpalaVEVO");
  ok(ytPreview?.image_url?.startsWith("https://project.supabase.co/storage/v1/object/public/link-previews/"));
  ok(ytPreview?.image_url?.endsWith(".jpg"));

  const tweetPreview = await unfurlUrlSafely(
    "https://x.com/kotlin/status/1800000000000000000",
    {
      allowedHostPatterns: parseAllowedHostPatterns(undefined),
      selfHostname: "project.supabase.co",
    },
    {
      dns: { resolveA: async () => ["104.244.42.1"], resolveAaaa: async () => [] },
      fetchFn: async () =>
        new Response(
          JSON.stringify({
            author_name: "Kotlin",
            provider_name: "Twitter",
            html: '<blockquote><p lang="en">Kotlin 2.4 is out &amp; faster than ever!</p></blockquote>',
          }),
          { status: 200, headers: { "content-type": "application/json" } },
        ),
    },
  );
  equal(tweetPreview?.domain, "x.com");
  equal(tweetPreview?.title, "Twitter — Kotlin");
  equal(tweetPreview?.description, "Kotlin 2.4 is out & faster than ever!");
});

