/* MetoChat native MLS ABI: v1 enrollment, v2 session, epoch rotation, successor Welcome and
 * existing-group membership Commit operations. Android Keystore/JNI, iOS Keychain/C interop and
 * Desktop OS-vault/JNI hosts are wired in source. The membership path has NOT been compiled or
 * run on a platform; independent identity verification, group UI writes and product execution
 * remain incomplete. Never ship this incomplete engine. Serialize every operation per handle;
 * do not use an unguarded handle concurrently.
 */
#ifndef METOCHAT_MLS_NATIVE_H
#define METOCHAT_MLS_NATIVE_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct MetochatMlsHandle MetochatMlsHandle;

typedef struct MetochatMlsBuffer {
    uint8_t *data;
    size_t length;
} MetochatMlsBuffer;

enum {
    METOCHAT_MLS_OK = 0,
    METOCHAT_MLS_INVALID_INPUT = 1,
    METOCHAT_MLS_MISSING_OR_ALREADY_EXISTS = 2,
    METOCHAT_MLS_LOCKED_OR_INCOMPLETE = 3,
    METOCHAT_MLS_WRONG_OWNER_OR_INSTALLATION = 4,
    METOCHAT_MLS_CIPHER_UNAVAILABLE = 5,
    METOCHAT_MLS_INTERNAL_FAILURE = 6,
    METOCHAT_MLS_UNTRUSTED_ROSTER = 7,
    METOCHAT_MLS_CONFLICT = 8,
    METOCHAT_MLS_STALE_EPOCH = 9,
    METOCHAT_MLS_OUT_OF_ORDER = 10,
    METOCHAT_MLS_REJECTED_WIRE = 11,
    METOCHAT_MLS_NO_GROUP = 12
};

/* ABI version only: neither number indicates the MLS wire/key profile version. */
uint32_t metochat_mls_v1_abi_version(void);
uint32_t metochat_mls_v2_abi_version(void);

/* `path` is a 1..4096-byte UTF-8 app-private file path, `owner` is the authenticated
 * account's 16 raw UUID bytes, `device` is the current registered installation ID (8..128
 * ASCII letters, digits, '_' or '-'), `key` is a 32-byte OS-vault-protected random DB key.
 * Inputs must remain readable and `out` writable for the duration of the call. Neither the
 * key nor any private KeyPackage material is returned. All other lengths are rejected.
 * `create` only creates a missing file; `open` only opens an existing bound identity.
 * NEVER use create as an automatic fallback after open fails. Only one serialized caller may
 * use the returned handle, which must be closed exactly once. Do not pass invalid pointers.
 */
int32_t metochat_mls_v1_create(const uint8_t *path, size_t path_len,
                               const uint8_t *owner, size_t owner_len,
                               const uint8_t *device, size_t device_len,
                               const uint8_t *key, size_t key_len,
                               MetochatMlsHandle **out);
int32_t metochat_mls_v1_open(const uint8_t *path, size_t path_len,
                             const uint8_t *owner, size_t owner_len,
                             const uint8_t *device, size_t device_len,
                             const uint8_t *key, size_t key_len,
                             MetochatMlsHandle **out);
int32_t metochat_mls_v1_close(MetochatMlsHandle *handle);

/* Ed25519 MLS signature PUBLIC key; caller owns the 32-byte output. */
int32_t metochat_mls_v1_signature_key(const MetochatMlsHandle *handle,
                                      uint8_t *out_key, size_t out_len);

/* Observe an entire first-contact directory for ONE target user, but NEVER mark it verified.
 * `user_id` is 16 raw UUID bytes; `revision` must be positive. `roster` contains a 2-byte
 * BE device count (1..256) then, for every entry: 1-byte ASCII device ID length (8..128),
 * device ID bytes, and 32 raw Ed25519 public-key bytes. No trailing bytes are allowed.
 * On success `out_observation` is: 0 first observed UNVERIFIED; 1 unchanged UNVERIFIED;
 * 2 changed key/device set; 3 revision rollback. Only the first two commit a revision.
 * A changed/rollback result MUST stop MLS send/join; no status independently authenticates
 * a first-contact server response. Never build the roster by dropping devices without keys.
 */
int32_t metochat_mls_v1_observe_directory(const MetochatMlsHandle *handle,
                                           const uint8_t *user_id, size_t user_id_len,
                                           int64_t revision, const uint8_t *roster,
                                           size_t roster_len, uint32_t *out_observation);

/* `expiry`/`now` are UTC Unix seconds, expiry must be 60 seconds..30 days ahead of now.
 * Count must be 1..25. Signing, private KeyPackage material and the retry queue commit
 * atomically before this returns. An unsuccessful call publishes nothing.
 */
int32_t metochat_mls_v1_generate_packages(const MetochatMlsHandle *handle,
                                           size_t count, int64_t expiry, int64_t now);

/* Unpublished, unexpired packages only, sorted by local insertion order (up to 100).
 * On success, `out` contains a library-owned binary buffer:
 *   4-byte big-endian count; then for each package:
 *   32-byte reference, 8-byte big-endian signed expiry seconds, 4-byte big-endian wire
 *   length, followed by exactly that many MLS KeyPackage wire bytes.
 * For an empty queue `out` is {NULL,0}. Base64-encode the ref/wire for the existing RPC.
 * Free every non-null result with `metochat_mls_v1_free_buffer(data,length)` exactly once,
 * using the unmodified pair. Never free it using another runtime's allocator.
 */
int32_t metochat_mls_v1_unpublished_packages(const MetochatMlsHandle *handle,
                                              int64_t now, MetochatMlsBuffer *out);

/* Only acknowledge after the server confirms publication of this exact reference. A missing
 * or previously acknowledged reference fails rather than hiding an unconfirmed package.
 */
int32_t metochat_mls_v1_mark_published(const MetochatMlsHandle *handle,
                                       const uint8_t *reference, size_t reference_len);
/* Atomically mark 1..25 references (32 bytes each) from one confirmed RPC batch. A bad
 * reference rolls back the whole acknowledgement rather than hiding a retryable package.
 */
int32_t metochat_mls_v1_mark_published_batch(const MetochatMlsHandle *handle,
                                             const uint8_t *references, size_t count);
int32_t metochat_mls_v1_free_buffer(uint8_t *data, size_t length);

/* v2 session operations use the SAME live v1 owner/installation-bound handle and its mandatory
 * SQLCipher/OpenMLS connection. The handle MUST NOT be shared concurrently. Every UTF-8 JSON
 * request is an object with an EXACT lowercase hyphenated UUID `owner_id` equal to the handle's
 * owner, `operation` (see below), and the operation's fields. Unknown fields are rejected.
 * UUIDs are 36-byte lowercase strings, group/keypackage references and wires are canonical
 * padded standard Base64, and `created_at_us` is a positive UTC Unix microsecond timestamp.
 * A recipient roster entry is {"user_id":"uuid","revision":positive long,
 * "device_id":"ASCII device ID","signature_key":"base64 32 bytes",
 * "credential_identity":"metochat:mls:v1:uuid:device-id"}. A null/missing key is invalid,
 * never omitted. Roster order matches the directory's stable (user,device) order.
 *
 * Commands (other fields named as in the KMP/Supabase DTO, snake_case):
 *   verify_directory: roster. This is ONLY first-observed pin equality, never human verification.
 *   own_device_code: no fields; the owner's native signer code for out-of-band comparison.
 *   group_device_codes: conversation_id; the CURRENT signed/locally pinned complete tree,
 *     or a typed failure on a pending Commit, wrong owner, unavailable/changed group or vault.
 *   local_comparison_snapshot: conversation_id; returns {group_id,epoch,
 *     membership_revision,own_device_id,roster,checked}. `roster` is the complete signed
 *     tree in standard wire-recipient form; `checked` is an equal-length boolean array in
 *     the SAME order. Current installation is always false. A relay state must be compared
 *     separately; neither this result nor the relay grants permission to send.
 *   compare_group_device_code: conversation_id, user_id, device_id, code. Requires an explicit
 *     comparison with that other installation's OWN native device code over a trusted channel;
 *     a mismatched code revokes any old local receipt. A server/chat-delivered code is NOT proof.
 *   revoke_group_device_code: conversation_id, user_id, device_id. Never clears the MLS pin.
 *   prepare_initial: conversation_id, bootstrap_id, membership_revision, roster, claimed[].
 *     claimed[] is in roster-without-own-device order; each element is
 *     {package_ref,key_package,expires_at,signature_key,credential_identity,revision}.
 *   load_initial: conversation_id. accept_initial: welcome, with all fields from the received
 *     Welcome DTO (including recipient package_ref and timestamps).
 *   accept_epoch_welcome: welcome, with ALL fields of MlsEpochWelcomeDto (including own
 *     package_ref, both rosters/epochs/revisions, delivery_order and timestamps). Only a fresh
 *     installation without a bound group may join. First-observed pins, private KeyPackage,
 *     signed successor tree, group and cursor commit atomically; this does not grant send trust.
 *   unacked_epoch_welcomes: no other fields; returns [{conversation_id,commit_id}].
 *   mark_epoch_welcome_acknowledged: conversation_id,commit_id, ONLY after a server ACK.
 *   has_group: conversation_id.
 *   reserve_group_title: conversation_id (random v4 UUID), client_id (different random v4
 *     UUID), title (canonical Base64 UTF-8, 1..64 non-control characters), member_ids[]
 *     (1..99 distinct canonical UUIDs excluding owner). Transactionally stores a per-group
 *     pending title + member set in owner-bound SQLCipher BEFORE any group-creation RPC. Another
 *     call with the same title/members returns its original IDs; distinct groups may coexist
 *     (maximum 100). No title or member list goes to the relay before its MLS-bound send.
 *   pending_group_title: compatibility read; returns the first reservation or null.
 *   pending_group_titles: no other fields; returns ALL validated pending reservations in
 *     insertion order as an array. A corrupt or oversized native list fails closed.
 *   complete_group_title: conversation_id; true ONLY if the exact reserved client ID has a
 *     server-ACKed, locally authenticated own MLS TitleChanged event with the reserved name
 *     AND the immutable send-time server administrator bit set in SQLCipher. An exact ACK with
 *     a false admin bit returns false, preserving the pending intent and old history.
 *     A Kotlin/network acknowledgment by itself cannot erase the private retry state.
 *   renew_rejected_group_title: conversation_id,rejected_client_id,new_client_id (fresh v4 UUID).
 *     In one SQLCipher transaction, reopen the exact old native ACK and canonical title,
 *     require its historical admin bit FALSE, then change ONLY the pending intent's client ID.
 *     A missing/unconfirmed/authorized/different old wire cannot be renewed. The old outbox,
 *     MLS sender ratchet and sealed history remain untouched. This does NOT authorize a send;
 *     the host must independently verify the current device roster and role before any new wire.
 *   prepare_rotation: conversation_id,commit_id,enabled,group_id,from_epoch,
 *     membership_revision. Only unchanged, already pinned roster; previous group state and exact
 *     Commit wire are persisted together before returning. No membership edit/Welcome support.
 *   load_rotation: commit_id. pending_rotations / unacked_rotations: no other fields.
 *   apply_rotation: row, with fields of MlsEpochCommitEventDto (including created_at).
 *     Verifies/merges previous-epoch signed Commit or exact own pending Commit and cursor in
 *     the SAME SQLCipher transaction. The relay's ACK is never cryptographic evidence.
 *   mark_rotation_acknowledged / mark_rotation_activated: conversation_id,commit_id.
 *     Only after exact native-merge / exact server state respectively; neither grants send trust.
 *   reserve_membership: conversation_id,commit_id,enabled,group_id,from_epoch,
 *     from_membership_revision,to_membership_revision,to_roster. Persist before claiming ANY
 *     new device package. Returns {ownerId,intent:{conversation_id,commit_id,group_id,
 *     from_epoch,from_membership_revision,to_membership_revision,to_roster}}.
 *   pending_memberships: no other fields; lists reserved and staged-but-not-activated intents.
 *   prepare_membership: conversation_id,claimed[]. Claimed rows are ordered by NEW member
 *     credential, not the complete target roster; no new device means an empty array. Validates
 *     package signatures, signer credentials, full old/new MLS trees and stores one immutable
 *     pending Commit plus optional Welcome in SQLCipher BEFORE returning bytes for publication.
 *   load_prepared_membership: conversation_id; returns the exact pending native attempt or null.
 *   apply_membership: row, with fields of MlsEpochCommitEventDto (including created_at).
 *     Existing members validate a signed Commit against their previous tree or merge their own
 *     exact staged wire. Pins, historical roster ledger and shared delivery cursor commit as
 *     one SQLCipher transaction. No server-provided key earns independent identity assurance.
 *   unacked_memberships: no other fields; returns [{conversation_id,commit_id}].
 *   mark_membership_acknowledged / mark_membership_activated: conversation_id,commit_id.
 *     Mark only after authenticated native processing + matching server ACK/activation.
 *   prepare_content: conversation_id,client_id,content (Base64 bound-v2 plaintext),
 *     enabled,group_id,epoch,membership_revision,roster[] (complete live signer roster).
 *     Native compares every untrusted roster row to its signed current tree inside the SAME
 *     SQLCipher ratchet transaction, BEFORE generating any application wire. The host MUST
 *     independently check the live server state and verify-before-send; a matching roster or
 *     `enabled` flag alone is NOT independent identity verification or send authorization.
 *   prepared_for_content: conversation_id,client_id,content. load_content: client_id.
 *   pending: no other fields. acknowledge: client_id,message_id,created_at_us,
 *     sender_was_group_admin (server-captured boolean, NEVER an MLS identity receipt).
 *   cursor: conversation_id. stage / complete: row, with fields from the application DTO,
 *     replacing created_at ISO text with created_at_us (and retaining delivery_order and
 *     sender_was_group_admin). A changed role bit for the same wire is a replay conflict.
 *     Host MUST validate staged bound-v2 content and row identity before complete.
 *   history: conversation_id, before_created_at_us, before_message_id, limit (1..100);
 *     both `before` fields must either be present or null.
 *   indexed_group_title: conversation_id; returns the most recent visible, authorized title's
 *     exact reopened native history row, or null. SQLCipher v12 stores only opaque message IDs
 *     and timestamps in its index; the title itself stays inside authenticated MLS content.
 *     A corrupt index/row fails rather than falling back to a relay or Room group name.
 *     save_draft: conversation_id,
 *     content (Base64). read_draft / clear_draft: conversation_id.
 *
 * Output: one library-owned UTF-8 JSON buffer, even when the result is JSON null or [].
 * `reserve_group_title` / `pending_group_title` / `renew_rejected_group_title` yield
 * {conversation_id,client_id,member_ids:[uuid],title:"Base64 UTF-8"} or null for pending;
 * `pending_group_titles` yields a bounded array of those objects. `complete_group_title`
 * yields a boolean. These private results are NEVER sent to the
 * Supabase relay or Room.
 * `prepare_initial` / `load_initial` yield {ownerId,prepared:MlsPreparedWelcomeDto} or null;
 * `prepare_rotation` / `load_rotation` yield {ownerId,prepared:MlsPreparedEpochCommitDto}
 * or null; `pending_rotations` yields an array of these. `unacked_rotations` yields an array of
 * {conversation_id,commit_id}. `apply_rotation` returns {applied:true,already_stored:boolean}.
 * `prepare_content` / `prepared_for_content` / `load_content` yield
 * {ownerId,prepared:MlsPreparedWireDto} or null; `pending` yields an array of these.
 * `stage`, `complete` and `history` yield object(s) with message_id, conversation_id,
 * client_id, sender_id, sender_device_id, group_id, epoch, created_at_us, Base64 content
 * and sender_was_group_admin from the owner-bound SQLCipher inbox/outbox snapshot.
 * `indexed_group_title` yields the same authenticated opened-row format or null; `cursor`
 * yields {delivery_order,message_id} or null. Draft read returns Base64 or null.
 * `verify_directory` returns {matches_first_observed,independently_verified:false} and DOES
 * NOT mean a human verified the identity. `own_device_code` returns {user_id,device_id,
 * comparison_code,independently_checked:false,is_current_installation:true};
 * `group_device_codes` returns an array of those records for each signed tree member, with
 * checked=true ONLY for an exact locally confirmed non-self signer. The code has eight five-digit
 * groups (128 SHA-256 bits, domain-separated over account, device ID and Ed25519 public key).
 * `compare_group_device_code` returns {matched:boolean}; `revoke_group_device_code` returns true.
 * A local receipt is NOT a send permit. Group/roster/last server state are still checked.
 * Errors leave `out` {NULL,0}. A failed/unknown prepare MUST load the exact committed attempt;
 * NEVER re-encrypt with a new ID or silently fall back to plaintext. Cap: request <=2 MiB,
 * response <=16 MiB. No OS key, private signing key or private KeyPackage exits this ABI.
 *
 * Inputs/outputs must be valid, non-overlapping memory for the duration of each call. Passing
 * invalid pointers/handles, reusing a closed handle or freeing twice is undefined behavior.
 * Every non-null v2 result MUST be released exactly once with v2_free_private_buffer, never
 * v1_free_buffer. This clears returned bytes; it cannot promise to erase host copies or
 * temporary JSON deserialization allocations. Do not log plaintext request/response bodies.
 */
int32_t metochat_mls_v2_execute(const MetochatMlsHandle *handle,
                                const uint8_t *request, size_t request_len,
                                MetochatMlsBuffer *out);
int32_t metochat_mls_v2_free_private_buffer(uint8_t *data, size_t length);

#ifdef __cplusplus
}
#endif

#endif /* METOCHAT_MLS_NATIVE_H */
