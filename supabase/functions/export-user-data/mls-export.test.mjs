import assert from "node:assert/strict";
import { mlsExportBoundary, validateMlsExportPage } from "./mls-export.ts";

const chat = "11111111-1111-1111-1111-111111111111";
const anotherChat = "22222222-2222-2222-2222-222222222222";
const example = (order = 7) => ({
  id: `message-${order}`, conversation_id: chat, sender_id: "alice",
  sender_device_id: "phone-01", client_id: `client-${order}`,
  group_id: "group-id", epoch: 1, membership_revision: 2,
  wire_version: 1, wire: "opaque-mls-wire", roster: [],
  created_at: "2026-10-01T00:00:00Z", delivery_order: order,
  plaintext: "never export this field",
});
const page = (rows, floor = 5, after = null, limit = 200) =>
  validateMlsExportPage(rows, chat, floor, after, limit);

assert.equal(mlsExportBoundary({
  conversation_id: chat, mls_join_delivery_order: 3,
  mls_clear_delivery_order: "5",
}), 5);
assert.throws(() => mlsExportBoundary({
  conversation_id: chat, mls_join_delivery_order: 0,
  mls_clear_delivery_order: 9007199254740992,
}), /too large|Invalid/);
assert.throws(() => mlsExportBoundary({
  conversation_id: chat, mls_join_delivery_order: -1,
  mls_clear_delivery_order: 0,
}), /Invalid/);

const [wire] = page([example()]);
assert.equal(wire.delivery_order, 7);
assert.ok(!("plaintext" in wire), "The archive must use an allowlist, not a raw service-role row");
const [withRoster] = page([{ ...example(), roster: [{
  user_id: "alice", device_id: "phone-01", revision: 1,
  signature_key: "public", credential_identity: "metochat:mls:v1:alice:phone-01",
  private_key: "never export this member field",
}] }]);
assert.ok(!("private_key" in withRoster.roster[0]));
assert.deepEqual(page([example(7), example(9)], 5, 6).map((row) => row.delivery_order), [7, 9]);
assert.deepEqual(page([], 5), []);
assert.throws(() => page([example(5)]), /Invalid/);
assert.throws(() => page([example(7)], 5, 7), /Invalid/);
assert.throws(() => page([example(9), example(8)]), /Invalid/);
assert.throws(() => page([example(7), example(7)]), /Invalid/);
assert.throws(() => page([example(7), example(8)], 5, null, 1), /Invalid/);
assert.throws(() => page([{ ...example(), conversation_id: anotherChat }]), /Invalid/);
assert.throws(() => page([{ ...example(), wire_version: 2 }]), /Invalid/);
assert.throws(() => page([{ ...example(), wire: "" }]), /Invalid/);
assert.throws(() => page([{ ...example(), roster: null }]), /Invalid/);
assert.throws(() => page([{ ...example(), roster: [{ user_id: "alice" }] }]), /Invalid/);
assert.throws(() => page([{ ...example(), delivery_order: 9007199254740992 }]), /too large|Invalid/);
assert.throws(() => page([{ ...example(), delivery_order: -1 }]), /Invalid/);
assert.throws(() => page([null]), /Invalid/);

console.log("MLS export pagination, owner bounds and field-allowlist helper tests passed");
