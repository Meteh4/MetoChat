// Run with: node --experimental-strip-types --test scripts/tests/ios-apns-wire.test.mjs
// Pure APNs payload tests: no credentials, device tokens or Apple network request.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { apnsPayload } from '../../supabase/functions/_shared/apns.ts';

const notification = {
  title: 'A chat',
  body: 'Someone: New message',
  data: { type: 'message', conversation_id: 'a-chat', sender_name: 'Someone' },
  collapseKey: 'conversation:a-chat',
  badge: 2,
  sealedMessage: {
    recipient_id: 'user-1',
    client_id: 'client-1',
    ciphertext: 'opaque-message',
    nonce: 'opaque-nonce',
    sender_key_id: 'opaque-fingerprint',
    signature: null,
    group_epoch: null,
  },
};

test('message and mention alerts wake the iOS extension with ciphertext only', () => {
  for (const type of ['message', 'mention']) {
    const payload = apnsPayload({ ...notification, data: { ...notification.data, type } });
    assert.equal(payload.aps['mutable-content'], 1);
    assert.equal(payload.sealed_message.ciphertext, notification.sealedMessage.ciphertext);
    assert.equal(payload.aps.alert.body, notification.body);
    assert.ok(Buffer.byteLength(JSON.stringify(payload), 'utf8') <= 4096);
    assert.equal(JSON.stringify(payload).includes('private plaintext'), false);
  }
});

test('oversized or preview-disabled message still has its original generic alert', () => {
  const huge = { ...notification, sealedMessage: { ...notification.sealedMessage, ciphertext: 'x'.repeat(4096) } };
  const large = apnsPayload(huge);
  assert.equal(large.sealed_message, undefined);
  assert.equal(large.aps.alert.body, notification.body);
  assert.equal(large.aps['mutable-content'], 1);
  const disabled = apnsPayload({ ...notification, sealedMessage: undefined });
  assert.equal(disabled.sealed_message, undefined);
});

test('non-message and silent pushes are not passed to the service extension', () => {
  const social = apnsPayload({ ...notification, data: { type: 'friend_request' } });
  assert.equal(social.aps['mutable-content'], undefined);
  assert.equal(social.sealed_message, undefined);
  const silent = apnsPayload({ ...notification, silent: true, data: { type: 'conversation_read' } });
  assert.deepEqual(silent, { aps: { 'content-available': 1, badge: 2 }, type: 'conversation_read' });
});
