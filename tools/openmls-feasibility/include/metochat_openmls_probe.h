/* Disposable OpenMLS native-loader probe. NOT a MetoChat messaging or key-management API.
 * ABI version 1; the MLS wire protocol is not versioned by this header.
 * No app target may link this experiment as its E2EE implementation.
 */
#ifndef METOCHAT_OPENMLS_PROBE_H
#define METOCHAT_OPENMLS_PROBE_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

enum {
    METOCHAT_OPENMLS_PROBE_SUCCESS = 0,
    METOCHAT_OPENMLS_PROBE_INVALID_ARGUMENT = 1,
    METOCHAT_OPENMLS_PROBE_PROTOCOL_FAILED = 2,
    METOCHAT_OPENMLS_PROBE_INTERNAL_PANIC = 3
};

/* Returns ABI version 1, not a supported app/protocol version. */
uint32_t metochat_openmls_probe_abi_version(void);

/* Input: 1..16384 readable bytes for the duration of this call. NULL is invalid.
 * Returns a status code above. It does not expose a durable session or ciphertext.
 * The caller is responsible for a valid pointer; arbitrary pointers cannot be checked.
 */
int32_t metochat_openmls_probe_round_trip(const uint8_t *plaintext, size_t plaintext_len);

#ifdef __cplusplus
}
#endif

#endif /* METOCHAT_OPENMLS_PROBE_H */
