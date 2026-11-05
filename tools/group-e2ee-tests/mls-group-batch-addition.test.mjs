import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createMlsDb } from "./mls-test-fixture.mjs";

// Isolated REAL migration/RPCs with opaque placeholder wires, not an MLS signature test.
const db = await createMlsDb({ withGroupAdditions: true, withPendingState: true });
const migration = await readFile(new URL(
  "../../supabase/migrations/20270103120000_mls_atomic_group_multi_add.sql", import.meta.url), "utf8");
const atomicClaims = await readFile(new URL(
  "../../supabase/migrations/20270104120000_mls_atomic_epoch_package_claims.sql", import.meta.url), "utf8");
const alice = "11111111-1111-1111-1111-111111111111";
const bob = "22222222-2222-2222-2222-222222222222";
const carol = "33333333-3333-3333-3333-333333333333";
const dave = "44444444-4444-4444-4444-444444444444";
const group = "55555555-5555-5555-5555-555555555555";
const bootstrap = "66666666-6666-6666-6666-666666666666";
const addition = "77777777-7777-7777-7777-777777777777";
const rival = "88888888-8888-8888-8888-888888888888";
const aliceSession = "11111111-aaaa-aaaa-aaaa-111111111111";
const bobSession = "22222222-bbbb-bbbb-bbbb-222222222222";
const carolSession = "33333333-cccc-cccc-cccc-333333333333";
const carolTabletSession = "33333333-eeee-eeee-eeee-333333333333";
const daveSession = "44444444-dddd-dddd-dddd-444444444444";
const aliceDevice = "alice-phone-01";
const bobDevice = "bob-phone-01";
const carolDevice = "carol-phone-01";
const carolTabletDevice = "carol-tablet-02";
const daveDevice = "dave-phone-01";
const groupId = Buffer.alloc(32, 4).toString("base64");
const key = (n) => Buffer.alloc(32, n).toString("base64");
const wire = (n) => Buffer.alloc(64, n).toString("base64");
const expiresAt = new Date(Date.now() + 2 * 86400_000).toISOString();
const as = async (user, session) => {
  await db.query("select set_config('request.jwt.claim.sub',$1,false)", [user]);
  await db.query("select set_config('request.jwt.claim.session_id',$1,false)", [session]);
};
const fails = (promise, code) => assert.rejects(promise, (error) => {
  assert.equal(error.code, code, error.message);
  return true;
});
const roster = async () => (await db.query("select current_mls_wire_roster($1) as roster", [group])).rows[0].roster;
const state = async () => (await db.query("select * from get_mls_conversation_state($1)", [group])).rows[0];
const plan = (targets) => db.query("select * from plan_mls_group_additions($1,$2,$3::uuid[])",
  [aliceDevice, group, targets]);
const apply = (id, revision, targets, toRoster) => db.query(
  "select add_mls_group_members($1,$2,$3,1::bigint,$4,$5::uuid[],$6::jsonb) as done",
  [aliceDevice, group, id, revision, targets, JSON.stringify(toRoster)]);
const publishPackage = (device, ref) => db.query("select publish_mls_key_packages($1,$2::jsonb)",
  [device, JSON.stringify([{ package_ref: ref, key_package: wire(33), expires_at: expiresAt }])]);

try {
  await db.exec(migration);
  await db.exec(atomicClaims);
  await db.query("insert into profiles(id) values($1),($2),($3),($4)", [alice, bob, carol, dave]);
  await db.query("insert into auth.sessions(id,user_id) values($1,$2),($3,$4),($5,$6),($7,$8),($9,$10)",
    [aliceSession, alice, bobSession, bob, carolSession, carol,
      carolTabletSession, carol, daveSession, dave]);
  await db.query("insert into device_sessions(user_id,auth_session_id,device_id) values($1,$2,$3),($4,$5,$6),($7,$8,$9),($10,$11,$12),($13,$14,$15)",
    [alice, aliceSession, aliceDevice, bob, bobSession, bobDevice,
      carol, carolSession, carolDevice, carol, carolTabletSession, carolTabletDevice,
      dave, daveSession, daveDevice]);
  await db.query("insert into conversations(id,kind,mls_from_creation) values($1,'group',true)", [group]);
  await db.query("insert into conversation_participants(conversation_id,user_id,role) values($1,$2,'admin'),($1,$3,'member')",
    [group, alice, bob]);
  await as(alice, aliceSession);
  await db.query("select register_mls_device($1,$2)", [aliceDevice, key(1)]);
  await as(bob, bobSession);
  await db.query("select register_mls_device($1,$2)", [bobDevice, key(2)]);
  await publishPackage(bobDevice, key(10));
  await as(alice, aliceSession);
  const before = await roster();
  const revision = (await db.query("select group_sender_key_version as n from conversations where id=$1", [group])).rows[0].n;
  const firstClaim = (await db.query("select * from claim_mls_initial_key_package($1,$2,$3,$4,$5,$6,$7)",
    [aliceDevice, group, bootstrap, bob, bobDevice, before[1].revision, key(2)])).rows[0];
  await db.query("select * from publish_mls_initial_welcome($1,$2,$3,$4,$5,$6::jsonb,$7::jsonb,$8,1::smallint)",
    [aliceDevice, group, bootstrap, groupId, revision, JSON.stringify(before),
      JSON.stringify([{ user_id: bob, device_id: bobDevice, package_ref: firstClaim.package_ref }]), wire(11)]);
  await as(bob, bobSession);
  await db.query("select ack_mls_initial_welcome($1,$2,$3)", [group, bootstrap, bobDevice]);
  await as(alice, aliceSession);
  assert.equal((await db.query("select activate_mls_initial_conversation($1,$2,$3) as active",
    [aliceDevice, group, bootstrap])).rows[0].active, true);

  await db.query("insert into friendships(requester_id,addressee_id,status) values($1,$2,'accepted'),($1,$3,'accepted')",
    [alice, carol, dave]);
  await as(carol, carolSession);
  await db.query("select register_mls_device($1,$2)", [carolDevice, key(3)]);
  await publishPackage(carolDevice, key(13));
  await as(carol, carolTabletSession);
  await db.query("select register_mls_device($1,$2)", [carolTabletDevice, key(5)]);
  await publishPackage(carolTabletDevice, key(15));
  await as(alice, aliceSession);
  await fails(plan([carol, dave]), "ML007", "one unregistered target stops the WHOLE batch");
  assert.deepEqual(await roster(), before);
  await as(dave, daveSession);
  await db.query("select register_mls_device($1,$2)", [daveDevice, key(4)]);
  await as(alice, aliceSession);
  await fails(plan([carol, dave]), "ML005",
    "one enrolled but package-depleted target must not freeze all group participants");
  assert.deepEqual(await roster(), before);
  await as(dave, daveSession);
  await publishPackage(daveDevice, key(14));
  await as(alice, aliceSession);
  await fails(plan([dave, carol]), "ML017", "canonical target order is mandatory");
  await fails(plan([carol, carol]), "ML017", "duplicate accounts never become partial adds");
  await fails(plan([alice, carol]), "ML017", "the author cannot add itself");
  const planned = (await plan([carol, dave])).rows[0];
  assert.equal(planned.to_membership_revision, revision + 2);
  assert.deepEqual(planned.from_roster, before);
  assert.deepEqual(planned.to_roster.map((row) => row.user_id), [alice, bob, carol, carol, dave]);
  assert.deepEqual(planned.to_roster.filter((row) => row.user_id === carol).map((row) => row.device_id),
    [carolDevice, carolTabletDevice], "every installation of each selected account is included");
  assert.deepEqual(await roster(), before, "planning is read-only");
  await as(bob, bobSession);
  await fails(db.query("select add_mls_group_members($1,$2,$3,1::bigint,$4,$5::uuid[],$6::jsonb)",
    [bobDevice, group, addition, revision, [carol, dave], JSON.stringify(planned.to_roster)]), "MC013");
  await as(alice, aliceSession);
  await fails(apply(addition, revision, [carol, dave], planned.to_roster.slice(0, -1)), "ML017");
  assert.equal((await db.query("select count(*)::integer as n from conversation_participants where conversation_id=$1", [group])).rows[0].n, 2);
  // Fail the SECOND insert after Carol's participant/version trigger ran. The entire RPC,
  // including Carol, its revision bump and the addition intent, must roll back together.
  await db.exec(`
    create function public.test_abort_second_addition() returns trigger language plpgsql as $$
    begin
      if new.user_id = '${dave}'::uuid and new.conversation_id = '${group}'::uuid then
        raise exception 'second_target_failed' using errcode = 'ML017';
      end if;
      return new;
    end;
    $$;
    create trigger test_abort_second_addition before insert on public.conversation_participants
    for each row execute function public.test_abort_second_addition();
  `);
  await fails(apply(addition, revision, [carol, dave], planned.to_roster), "ML017");
  assert.equal((await db.query("select count(*)::integer as n from conversation_participants where conversation_id=$1", [group])).rows[0].n, 2);
  assert.equal((await db.query("select count(*)::integer as n from mls_group_addition_intents where conversation_id=$1", [group])).rows[0].n, 0);
  assert.equal((await db.query("select group_sender_key_version as n from conversations where id=$1", [group])).rows[0].n,
    revision);
  assert.deepEqual(await roster(), before, "a failed second insert cannot leave a partial group");
  await db.exec(`
    drop trigger test_abort_second_addition on public.conversation_participants;
    drop function public.test_abort_second_addition();
  `);
  await fails(apply(addition, revision, [dave, carol], planned.to_roster), "ML017");
  assert.equal((await apply(addition, revision, [carol, dave], planned.to_roster)).rows[0].done, true);
  assert.equal((await apply(addition, revision, [carol, dave], planned.to_roster)).rows[0].done, true,
    "a lost response retries the exact two-account Commit, without another participant INSERT");
  await fails(apply(rival, revision, [carol, dave], planned.to_roster), "ML032");
  await fails(db.query("select add_mls_group_member($1,$2,$3,1::bigint,$4,$5,$6::jsonb)",
    [aliceDevice, group, addition, revision, carol, JSON.stringify(planned.to_roster)]), "ML032",
    "the old single-target RPC cannot hijack a batch reservation");
  assert.deepEqual((await state()).roster, before, "only activation changes the MLS session");
  assert.equal((await state()).transition_pending, true);
  assert.deepEqual(await roster(), planned.to_roster);
  assert.equal((await db.query("select group_sender_key_version as n from conversations where id=$1", [group])).rows[0].n,
    revision + 2);
  assert.equal((await db.query("select count(*)::integer as n from messages where conversation_id=$1", [group])).rows[0].n, 0,
    "no old plaintext member-added system event is written");

  const newDevices = planned.to_roster.filter((row) => [carol, dave].includes(row.user_id));
  const claimBatch = (senderDevice = aliceDevice, devices = newDevices) => db.query(
    "select * from claim_mls_epoch_key_packages($1,$2,$3,1::bigint,$4::jsonb)",
    [senderDevice, group, addition, JSON.stringify(devices)]);
  await fails(claimBatch(aliceDevice, newDevices.slice().reverse()), "ML017",
    "an inverted target order cannot silently exchange device packages");
  await fails(claimBatch(aliceDevice, newDevices.slice(1)), "ML017",
    "a missing installation cannot become a partial group Commit");
  await as(bob, bobSession);
  await fails(claimBatch(bobDevice), "ML032", "a rival member cannot take the author's packages");
  await as(alice, aliceSession);
  assert.equal((await db.query("select count(*)::integer as n from mls_key_packages where claimed_commit_id=$1",
    [addition])).rows[0].n, 0);

  // The last target becomes unavailable AFTER participants were atomically added. Neither of
  // Carol's earlier packages may remain claimed by this failed multi-target RPC.
  await db.query("update mls_key_packages set expires_at=now()-interval '2 seconds' where package_ref=$1", [key(14)]);
  await fails(claimBatch(), "ML009", "one depleted installation rolls every earlier claim back");
  assert.equal((await db.query("select count(*)::integer as n from mls_key_packages where claimed_commit_id=$1",
    [addition])).rows[0].n, 0);
  await as(dave, daveSession);
  await publishPackage(daveDevice, key(16));
  await as(alice, aliceSession);
  const claimedBatch = (await claimBatch()).rows;
  assert.deepEqual(claimedBatch.map((row) => row.package_ref), [key(13), key(15), key(16)]);
  assert.deepEqual((await claimBatch()).rows, claimedBatch,
    "lost response returns the same complete public package set and Commit ID");
  const targets = newDevices.map((item, index) => ({
    user_id: item.user_id, device_id: item.device_id, package_ref: claimedBatch[index].package_ref,
  }));
  const published = (await db.query(
    "select * from publish_mls_epoch_commit($1,$2,$3,1::bigint,$4,$5,$6::jsonb,$7,$8::jsonb,$9,1::smallint)",
    [aliceDevice, group, addition, groupId, revision + 2, JSON.stringify(planned.to_roster),
      wire(18), JSON.stringify(targets), wire(19)])).rows[0];
  assert.equal(published.welcome_recipients.length, 3);
  await db.query("select ack_mls_epoch_commit($1,$2,$3)", [group, addition, aliceDevice]);
  await as(carol, carolSession);
  await db.query("select ack_mls_epoch_welcome($1,$2,$3)", [group, addition, carolDevice]);
  await fails(db.query("select activate_mls_epoch_commit($1,$2,$3)",
    [carolDevice, group, addition]), "ML035", "another target's absent Welcome ACK blocks activation");
  await as(carol, carolTabletSession);
  await db.query("select ack_mls_epoch_welcome($1,$2,$3)", [group, addition, carolTabletDevice]);
  await fails(db.query("select activate_mls_epoch_commit($1,$2,$3)",
    [carolTabletDevice, group, addition]), "ML035");
  await as(dave, daveSession);
  await db.query("select ack_mls_epoch_welcome($1,$2,$3)", [group, addition, daveDevice]);
  assert.equal((await db.query("select activate_mls_epoch_commit($1,$2,$3) as active",
    [daveDevice, group, addition])).rows[0].active, true,
  "the final joined target finishes without the author or retained Bob coming online again");
  await as(bob, bobSession);
  assert.deepEqual((await db.query("select * from get_mls_pending_commit_inbox($1)",
    [bobDevice])).rows.map((row) => row.commit_id), [addition]);
  await db.query("select ack_mls_epoch_commit($1,$2,$3)", [group, addition, bobDevice]);
  await as(dave, daveSession);
  assert.deepEqual((await state()).roster, planned.to_roster);
  assert.equal((await state()).epoch, 2);
  assert.equal((await state()).transition_pending, false);
  console.log("MLS batch group addition SQL: atomic participants, exact Commit/Welcome/ACK and no plaintext event OK");
} finally {
  await db.close();
}
