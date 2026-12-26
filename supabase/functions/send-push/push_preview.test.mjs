// Run with: node --experimental-strip-types --test supabase/functions/send-push/push_preview.test.mjs
// The Edge entry is bundled into .cache or /tmp with esbuild for this test; no network is used.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { pathToFileURL } from 'node:url';
import { messageNotification, messagePreview } from '../_shared/content.ts';

const row = {
  id: '00000000-0000-4000-8000-000000000010',
  conversation_id: '00000000-0000-4000-8000-000000000011',
  sender_id: '00000000-0000-4000-8000-000000000012',
  kind: 'text',
  body: 'private sentence',
  location_label: 'private location',
  created_at: new Date().toISOString(),
  deleted_at: null,
};

test('previews on show the text; previews off only say what kind of message it is', () => {
  const direct = { id: row.conversation_id, kind: 'direct', title: null };
  const on = messageNotification({ message: row, conversation: direct, sender: null, previewEnabled: true });
  assert.equal(on.body, 'private sentence');
  assert.equal(on.preview, 'private sentence');

  const off = messageNotification({ message: row, conversation: direct, sender: null, previewEnabled: false });
  assert.equal(off.body, 'New message');
  assert.equal(off.preview, 'New message');

  // A location's name is its preview while previews are on.
  assert.equal(messagePreview({ ...row, kind: 'location', body: null }, true), 'private location');
  assert.equal(messagePreview({ ...row, kind: 'location', body: null }, false), 'Location');

  // A bundled sticker names its id while previews are on, and only the kind while they are off.
  const sticker = { ...row, kind: 'sticker', body: 'private-sticker-id' };
  assert.equal(messageNotification({ message: sticker, conversation: direct, sender: null, previewEnabled: true }).bundledStickerId, 'private-sticker-id');
  assert.equal(messageNotification({ message: sticker, conversation: direct, sender: null, previewEnabled: false }).bundledStickerId, null);
});

test('a plaintext message event reaches participant resolution', async () => {
  const file = process.env.SEND_PUSH_BUNDLE;
  assert.ok(file, 'Bundle the Edge function to an ignored .cache path and set SEND_PUSH_BUNDLE');
  const previousDeno = globalThis.Deno;
  const previousFetch = globalThis.fetch;
  const calls = [];
  let handler;
  globalThis.Deno = {
    env: { get: (name) => ({
      SUPABASE_URL: 'https://example.test',
      SUPABASE_SERVICE_ROLE_KEY: 'test-service-role',
      PUSH_WEBHOOK_SECRET: 'test-webhook',
    })[name] },
    serve: (fn) => { handler = fn; },
  };
  globalThis.fetch = async (url) => {
    calls.push(String(url));
    const table = new URL(String(url)).pathname.split('/').at(-1);
    const data = table === 'messages' ? [row] : [];
    return new Response(JSON.stringify(data), { status: 200 });
  };
  try {
    await import(pathToFileURL(file).href);
    assert.equal(typeof handler, 'function');
    const request = () => new Request('https://example.test/functions/v1/send-push', {
      method: 'POST',
      headers: { 'x-metochat-push-secret': 'test-webhook', 'content-type': 'application/json' },
      body: JSON.stringify({ type: 'message', message_id: row.id, conversation_id: row.conversation_id }),
    });
    assert.deepEqual(await (await handler(request())).json(), { delivered: 0, reason: 'nobody_to_notify' });
    assert.deepEqual(calls.map((url) => new URL(url).pathname), [
      '/rest/v1/messages', '/rest/v1/conversations', '/rest/v1/conversation_participants',
    ]);
  } finally {
    globalThis.Deno = previousDeno;
    globalThis.fetch = previousFetch;
  }
});
