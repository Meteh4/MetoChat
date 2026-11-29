# MLS FFI crossing inventory

**Boxes:** P03-088 (and the P03-087 boundary it sits on). **Written:** 2026-11-23. **Status:** `[ ]` open, PARTIAL.
**Measurement:** `tools/verify-mls-ffi-crossing-inventory.py`.

Every value that crosses the UniFFI boundary of `native/mls-core`, classified by what it is. The gate
fails when an export, callback, record field or crossing type appears that is not listed here, so a new
crossing has to be classified before it can land.

Classes: **id** (identifier or opaque GroupId), **cfg** (scalar config/epoch/count), **public** (public MLS
wire or credential material: commits, Welcomes, KeyPackages, ratchet trees, bindings, signatures),
**cipher** (MLS ciphertext), **plain** (application plaintext, the product's own content), **digest**
(SHA-256 fingerprint or hash), **marker** (34-byte provider fence: version, phase, 32-byte digest),
**handle** (opaque object), **error** (payload-free enum), **provider** (OpenMLS provider record, may
contain private keys and epoch secrets).

## Exported methods (Rust → host)

| Entry point | Returns | Crossing classes |
|---|---|---|
| `MlsCoreBootstrap::initialize` | `Result<Arc<Self>, MlsCoreInitializationError>` | cfg in; handle, error out |
| `MlsCoreBootstrap::abi_version` | `Result<u32, MlsCoreInitializationError>` | cfg, error out |
| `MlsNativeReceiveProcessor::new` | `Result<Arc<Self>, MlsNativeReceiveError>` | storage callback handle, id in; handle out |
| `MlsNativeReceiveProcessor::prepare_application_message` | `Result<MlsNativeReceiveResult, MlsNativeReceiveError>` | id, cipher in; plain, marker, digest out |
| `MlsNativeReceiveProcessor::commit_application_message` | `Result<(), MlsNativeReceiveError>` | id in |
| `MlsNativeReceiveProcessor::delete_past_epoch_secrets` | `Result<(), MlsNativeReceiveError>` | id in |
| `MlsNativeReceiveProcessor::delete_group_state` | `Result<(), MlsNativeReceiveError>` | id in |
| `MlsNativeReceiveProcessor::discard_application_message` | `Result<(), MlsNativeReceiveError>` | id in |
| `MlsRecoveryStateReader::new` | `Arc<Self>` | recovery callback handle in; handle out |
| `MlsRecoveryStateReader::read_state` | `Result<Option<MlsRecoveryStateSnapshot>, MlsRecoveryStateError>` | id in; marker, digest out |
| `MlsRecoveryStateReader::check_available` | `Result<(), MlsRecoveryStateError>` | id in |
| `MlsNativeOutgoingProcessor::new` | `Result<Arc<Self>, MlsNativeOutgoingError>` | storage callback handle, id in; handle out |
| `MlsNativeOutgoingProcessor::provision_device` | `Result<Vec<u8>, MlsNativeOutgoingError>` | id, cfg in; public out (signing public key, fingerprint, binding, binding signature, possession proof, KeyPackage) |
| `MlsNativeOutgoingProcessor::ensure_group` | `Result<Vec<u8>, MlsNativeOutgoingError>` | id, public in; public out (lifecycle frame) |
| `MlsNativeOutgoingProcessor::self_update_group` | `Result<Vec<u8>, MlsNativeOutgoingError>` | id in; public out |
| `MlsNativeOutgoingProcessor::readd_fork_group` | `Result<Vec<u8>, MlsNativeOutgoingError>` | id, public in; public out |
| `MlsNativeOutgoingProcessor::reboot_fork_group` | `Result<Vec<u8>, MlsNativeOutgoingError>` | id, public in; public out |
| `MlsNativeOutgoingProcessor::self_update_count` | `Result<i64, MlsNativeOutgoingError>` | id in; cfg out |
| `MlsNativeOutgoingProcessor::commit_group` | `Result<(), MlsNativeOutgoingError>` | id, cfg, digest in |
| `MlsNativeOutgoingProcessor::discard_group` | `Result<(), MlsNativeOutgoingError>` | id in |
| `MlsNativeOutgoingProcessor::group_epoch_authenticator_fingerprint` | `Result<Vec<u8>, MlsNativeOutgoingError>` | id in; digest out (raw authenticator stays native) |
| `MlsNativeOutgoingProcessor::sign_group_state_echo` | `Result<Vec<u8>, MlsNativeOutgoingError>` | id, cfg, digest in; public out (signed echo) |
| `MlsNativeOutgoingProcessor::verify_group_state_echo` | `Result<bool, MlsNativeOutgoingError>` | id, cfg, digest, public in; cfg out |
| `MlsNativeOutgoingProcessor::group_epoch` | `Result<i64, MlsNativeOutgoingError>` | id in; cfg out |
| `MlsNativeOutgoingProcessor::process_existing_group_commit` | `Result<Vec<u8>, MlsNativeOutgoingError>` | id, cfg, public, digest in; public out |
| `MlsNativeOutgoingProcessor::join_group` | `Result<Vec<u8>, MlsNativeOutgoingError>` | id, cfg, public, digest in; public out |
| `MlsNativeOutgoingProcessor::rejoin_forked_group` | `Result<Vec<u8>, MlsNativeOutgoingError>` | id, cfg, public, digest in; public out |
| `MlsNativeOutgoingProcessor::prepare_application_message` | `Result<MlsNativeOutgoingResult, MlsNativeOutgoingError>` | id, plain in; cipher, public (AAD), marker, digest out |
| `MlsNativeOutgoingProcessor::commit_application_message` | `Result<(), MlsNativeOutgoingError>` | id in |
| `MlsNativeOutgoingProcessor::confirm_application_message` | `Result<bool, MlsNativeOutgoingError>` | id, marker in; cfg out |
| `MlsNativeOutgoingProcessor::discard_application_message` | `Result<(), MlsNativeOutgoingError>` | id in |

## Foreign callbacks (host implements, Rust calls)

| Callback | Returns | Crossing classes |
|---|---|---|
| `MlsStorageBackendBridge::read` | `Result<Option<Vec<u8>>, MlsStorageBridgeError>` | id (label/key) out; **provider** in |
| `MlsStorageBackendBridge::read_list` | `Result<Vec<Vec<u8>>, MlsStorageBridgeError>` | id out; **provider** in |
| `MlsStorageBackendBridge::write` | `Result<(), MlsStorageBridgeError>` | id, **provider** out |
| `MlsStorageBackendBridge::append` | `Result<(), MlsStorageBridgeError>` | id, **provider** out |
| `MlsStorageBackendBridge::delete` | `Result<(), MlsStorageBridgeError>` | id out |
| `MlsStorageBackendBridge::delete_list` | `Result<(), MlsStorageBridgeError>` | id, **provider** out |
| `MlsRecoveryStateBackend::read_state` | `Result<Option<Vec<u8>>, MlsRecoveryStateError>` | id out; marker in |

## Records

| Record | Fields |
|---|---|
| `MlsNativeOutgoingResult` | `operation_id`, `serialized_message`, `authenticated_data`, `epoch`, `serialized_group_state`, `pre_state_digest`, `post_state_digest`, `content_digest` |
| `MlsNativeReceiveResult` | `operation_id`, `plaintext`, `authenticated_data`, `epoch`, `serialized_group_state`, `pre_state_digest`, `post_state_digest`, `content_digest` |
| `MlsRecoveryStateSnapshot` | `serialized_state`, `state_digest` |

Despite the names, `serialized_group_state` and `serialized_state` are the **marker** class: Rust rejects
anything but the 34-byte fence on the way in (`confirm_application_message`, `MlsRecoveryStateReader`),
and `the_outgoing_ffi_record_returns_no_provider_state_bytes` shows that no persisted provider record
appears inside any buffer of a returned `MlsNativeOutgoingResult`.

## What this establishes

No exported method returns a private key, epoch secret, raw epoch authenticator or OpenMLS group-state
record to the host. Returned buffers are public MLS material, ciphertext, the application plaintext the
user is about to read, digests, or fence markers. Rust clears its own copies of FFI-owned secret-adjacent
buffers (`ZeroizingBytes`, explicit `fill(0)`), and `openmls_basic_credential`'s `clonable` feature is
excluded by the `validate.sh` feature audit.

## Residual managed-copy limit

- **Provider records cross by design.** OpenMLS storage is synchronous and lives in the host's protected
  store, so `MlsStorageBackendBridge::write`/`append` hand every provider record — including signature
  private keys, HPKE leaf keys and retained epoch secrets — to Kotlin/Swift, and `read`/`read_list` hand
  them back. The host must route them only to the authenticated vault (`MlsStoragePrimitives`); they are
  not encrypted by Rust before crossing. Sealing them natively would remove this class and is not built.
- **Managed copies cannot be wiped reliably.** UniFFI marshals through a `RustBuffer`, then a JVM
  `ByteArray` (or Swift `Data`). Rust zeroes what it owns; copies made by the generated bindings, the JVM
  garbage collector, or the host's own code are outside its control. Plaintext in `MlsNativeReceiveResult`
  and the provider records above share this limit.
- **Generated Kotlin bindings now carry the fork-recovery exports** (`readdForkGroup`, `rebootForkGroup`,
  `rejoinForkedGroup` — commit `34f26c8`, 2026-11-24), but no JVM/Swift invocation of those methods has
  been inspected for extra copies, and Swift bindings were not regenerated here.

P03-088 stays open until provider records are sealed natively or the residual above is accepted by the
owner, and the generated bindings are reviewed against this inventory.
