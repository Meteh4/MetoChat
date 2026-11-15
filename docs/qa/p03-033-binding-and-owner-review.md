# P03-033 binding and authenticated-boundary review

Date: 2026-11-09
Branch: `arena/39eca1a8-metochat`
Status: source-level review completed and post-fix focused JVM validation passed on the owner Mac.

## Generated Kotlin binding inspection

The regenerated output at `native/mls-core/bindings/kotlin/uniffi/metochat_mls_core/metochat_mls_core.kt` was inspected directly against `native/mls-core/src/receive.rs`:

| Native declaration | Generated Kotlin/FFI result | Review |
| --- | --- | --- |
| `MlsNativeReceiveProcessor::new(Arc<dyn MlsStorageBackendBridge>, String)` | `MlsNativeReceiveProcessor(MlsStorageBackendBridge, kotlin.String)` | Matches the owner/device-bound backend and constructor argument order. |
| `delete_group_state(String, Vec<u8>) -> Result<(), MlsNativeReceiveError>` | `deleteGroupState(kotlin.String, kotlin.ByteArray)` with `@Throws(MlsNativeReceiveException::class)` | Matches the Unit-returning error ABI. |
| `delete_group_state` UniFFI method | `uniffi_metochat_mls_core_fn_method_mlsnativereceiveprocessor_delete_group_state(ptr, RustBuffer, RustBuffer, status): Unit` | Symbol, pointer, string buffer, byte-array buffer, and error status are present in the expected order. |
| `MlsNativeReceiveError` | Seven generated variants: `InvalidInput`, `ProviderUnavailable`, `GroupUnavailable`, `MessageInvalid`, `UnsupportedContent`, `OperationUnavailable`, `InternalFailure` | Variant set and ordinal converter mapping match the Rust enum. |
| `MlsNativeReceiveResult` | Eight fields in the same order: operation id, plaintext, authenticated data, epoch, serialized group state, pre-state digest, post-state digest, content digest | Record shape and Kotlin scalar/byte-array mapping match. |

`StagedReceive` remains a private Rust implementation type and is not exposed as a Kotlin public binding type. Generated-binding formatting remains unclaimed because `ktlint` was unavailable during the owner generation run.

## Authenticated owner/device negative-path review

The review found and corrected two fail-closed gaps in the coordinator boundary:

- Native deletion is now skipped unless the Kotlin deletion marker is successfully written and read back while the same owner and owner-generation snapshot remains current.
- Owner ID changes and same-account owner-generation changes are checked before and after metadata suspension, before native deletion, and in the final result. A transition cannot redirect an old deletion request into the new owner namespace.
- Revocation now requires the supplied device ID to match the authenticated current installation. Metadata prefix-read failure aborts the sweep instead of being treated as an empty known-group list.
- Registration, deletion, revocation, identity lookup, metadata failures, and stale-device inputs all fail closed. The durable negative marker is retained when physical native deletion or a later retry cannot complete.
- The Android adapter/factory and native processor remain owner/device-bound: the adapter checks the current owner and identity before native calls, the storage callback refuses a retained owner mismatch, and Rust validates the bound device ID and local-device argument.

Additional negative-path coverage was added to `MlsGroupStateDeletionTest` for metadata write failure, owner ID transition, owner-generation transition, metadata sweep-read failure, device identity failure, and a stale/foreign device ID. Existing coverage also exercises provider failure, durable tombstone ordering, revoked-device stale registration, and restart-time known-group sweeping.

## Validation boundary

The sandbox could not run Gradle because it has no Java installation (`JAVA_HOME is not set and no 'java' command could be found in PATH`). The owner then reran the focused JVM command on macOS after these guard and test changes:

```text
BUILD SUCCESSFUL in 34s
26 actionable tasks: 11 executed, 15 up-to-date
```

Warnings were non-fatal and no selected test failed. The generated binding inspection, targeted Python/source assertions, targeted `git diff --check`, and the owner JVM validation all passed. This closes the P03-033 implementation-validation evidence gap; it does not claim complete OpenMLS operations, a connected-device deletion run, multi-process locking, physical SQLite erasure, or M03.

No Supabase command, migration, deployment, destructive operation, synthetic owner, plaintext/file fallback, or connected-device action was used for this review.
