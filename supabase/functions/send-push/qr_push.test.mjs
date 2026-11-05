// Run with: node --experimental-strip-types --test supabase/functions/send-push/qr_push.test.mjs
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
  is_encrypted: true,
  created_at: new Date().toISOString(),
  deleted_at: null,
};

test('sealed push never exposes text, location, or bundled sticker id', () => {
  const alert = messageNotification({
    message: row,
    conversation: { id: row.conversation_id, kind: 'direct', title: null },
    sender: null,
    previewEnabled: true,
  });
  assert.equal(alert.body, 'New message');
  assert.equal(alert.preview, 'New message');
  assert.equal(messagePreview({ ...row, kind: 'location' }, true), 'Location');
  assert.equal(messageNotification({ ...{
    message: { ...row, kind: 'sticker', body: 'private-sticker-id' },
    conversation: { id: row.conversation_id, kind: 'direct', title: null },
    sender: null,
    previewEnabled: true,
  } }).bundledStickerId, null);
});

test('queued plaintext event cannot reach a provider, sealed event retains QR-era handler', async () => {
  const file = process.env.QR_PUSH_BUNDLE;
  assert.ok(file, 'Bundle the Edge function to an ignored .cache path and set QR_PUSH_BUNDLE');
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
    const data = table === 'messages' ? [globalThis.testRow] : [];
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
    globalThis.testRow = { ...row, is_encrypted: false };
    assert.deepEqual(await (await handler(request())).json(), { ignored: 'unencrypted_message' });
    assert.equal(calls.length, 1, 'a plaintext event must not look up participants, providers or keys');
    globalThis.testRow = row;
    assert.deepEqual(await (await handler(request())).json(), { delivered: 0, reason: 'nobody_to_notify' });
    assert.deepEqual(calls.map((url) => new URL(url).pathname), [
      '/rest/v1/messages', '/rest/v1/messages', '/rest/v1/conversations', '/rest/v1/conversation_participants',
    ]);
  } finally {
    delete globalThis.testRow;
    globalThis.Deno = previousDeno;
    globalThis.fetch = previousFetch;
  }
});
