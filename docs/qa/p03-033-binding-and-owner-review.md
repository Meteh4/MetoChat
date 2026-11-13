# P03-033 binding and authenticated-boundary review

Date: 2026-11-09
Branch: `arena/39eca1a8-metochat`
Status: source-level review completed; closure still awaits execution of the post-fix focused JVM test on the owner toolchain.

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

A local attempt to run the focused JVM test was blocked before Gradle startup because this sandbox has no Java installation (`JAVA_HOME is not set and no 'java' command could be found in PATH`). The earlier owner run predates the guard changes recorded in this review, so it is not reused as post-fix execution evidence. The generated binding inspection and targeted Python/source assertions passed; targeted `git diff --check` also passed.

Required next evidence before changing the P03-033 checkbox:

```bash
./gradlew :core:data:jvmTest \
  --tests 'com.metoly.metochat.core.data.e2ee.MlsGroupStateDeletionTest' \
  --tests 'com.metoly.metochat.core.data.paging.KeysetPagerTest' \
  --console=plain
```

No Supabase command, migration, deployment, destructive operation, synthetic owner, plaintext/file fallback, or connected-device action was used for this review.
