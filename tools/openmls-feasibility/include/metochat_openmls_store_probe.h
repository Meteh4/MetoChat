/* Isolated SQLCipher/OpenMLS store interop probe, NOT a MetoChat app or messaging API.
 * This header is available only when Rust is built with --features experimental-sqlcipher.
 * The caller supplies scratch file paths and fixture keys; no keystore, device-directory trust,
 * send/receive interface, or key lifecycle is provided. Never use it for real user state.
 */
#ifndef METOCHAT_OPENMLS_STORE_PROBE_H
#define METOCHAT_OPENMLS_STORE_PROBE_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

enum {
    METOCHAT_STORE_PROBE_SUCCESS = 0,
    METOCHAT_STORE_PROBE_INVALID_ARGUMENT = 1,
    METOCHAT_STORE_PROBE_FAILED = 2,
    METOCHAT_STORE_PROBE_INTERNAL_PANIC = 3
};

uint32_t metochat_openmls_store_probe_abi_version(void);

/* Input: 1..4096 UTF-8 bytes for the path (without a NUL byte), and EXACTLY 16 owner bytes
 * and 32 key bytes; all three pointers must be non-NULL and readable for the full call.
 * Only creates a NEW file; an existing or interrupted file is NEVER replaced or migrated.
 * The caller owns the key, must protect it independently, and must not mutate these buffers
 * during the call. No plaintext fallback is permitted on a nonzero return code.
 * Non-NULL invalid pointers cannot be detected: passing one is undefined behavior.
 */
int32_t metochat_openmls_store_probe_create(const uint8_t *path, size_t path_len,
                                            const uint8_t *owner, size_t owner_len,
                                            const uint8_t *key, size_t key_len);

/* Opens ONLY an existing owner/key-bound encrypted file and checks that the scratch signer
 * and group survived the restart. The input pointer/length contract is identical to create.
 */
int32_t metochat_openmls_store_probe_reopen(const uint8_t *path, size_t path_len,
                                            const uint8_t *owner, size_t owner_len,
                                            const uint8_t *key, size_t key_len);

#ifdef __cplusplus
}
#endif

#endif /* METOCHAT_OPENMLS_STORE_PROBE_H */
