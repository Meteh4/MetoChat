/* macOS C caller for the feature-gated, scratch SQLCipher/OpenMLS store probe. Not an app. */
#define _DARWIN_C_SOURCE 1
#include "metochat_openmls_store_probe.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

int main(void) {
    char directory[] = "/tmp/metochat-mls-store-XXXXXX";
    if (mkdtemp(directory) == NULL) {
        fputs("Could not create scratch directory\n", stderr);
        return 1;
    }
    char path[sizeof(directory) + 32];
    if (snprintf(path, sizeof(path), "%s/device.sqlite", directory) < 0) {
        rmdir(directory);
        return 1;
    }
    const uint8_t owner[16] = {0x31};
    const uint8_t wrong_owner[16] = {0x32};
    const uint8_t key[32] = {0x62};
    const uint8_t wrong_key[32] = {0x63};
    const size_t path_len = strlen(path);
    int result = 1;
    if (metochat_openmls_store_probe_abi_version() != 1 ||
        metochat_openmls_store_probe_reopen((const uint8_t *)path, path_len,
            owner, sizeof(owner), key, sizeof(key)) != METOCHAT_STORE_PROBE_FAILED ||
        metochat_openmls_store_probe_create((const uint8_t *)path, path_len,
            owner, sizeof(owner), key, sizeof(key)) != METOCHAT_STORE_PROBE_SUCCESS ||
        metochat_openmls_store_probe_create((const uint8_t *)path, path_len,
            owner, sizeof(owner), key, sizeof(key)) != METOCHAT_STORE_PROBE_FAILED ||
        metochat_openmls_store_probe_reopen((const uint8_t *)path, path_len,
            owner, sizeof(owner), wrong_key, sizeof(wrong_key)) != METOCHAT_STORE_PROBE_FAILED ||
        metochat_openmls_store_probe_reopen((const uint8_t *)path, path_len,
            wrong_owner, sizeof(wrong_owner), key, sizeof(key)) != METOCHAT_STORE_PROBE_FAILED ||
        metochat_openmls_store_probe_reopen((const uint8_t *)path, path_len,
            owner, sizeof(owner), key, sizeof(key)) != METOCHAT_STORE_PROBE_SUCCESS ||
        metochat_openmls_store_probe_reopen(NULL, path_len,
            owner, sizeof(owner), key, sizeof(key)) != METOCHAT_STORE_PROBE_INVALID_ARGUMENT) {
        fputs("OpenMLS store probe C boundary failed\n", stderr);
        goto cleanup;
    }
    FILE *file = fopen(path, "rb");
    if (file == NULL) {
        fputs("The encrypted scratch file is missing\n", stderr);
        goto cleanup;
    }
    char header[16];
    const size_t read = fread(header, 1, sizeof(header), file);
    fclose(file);
    if (read != sizeof(header) || memcmp(header, "SQLite format 3\0", sizeof(header)) == 0) {
        fputs("The scratch file looks like plaintext SQLite\n", stderr);
        goto cleanup;
    }
    puts("OpenMLS encrypted store C host smoke passed");
    result = 0;
cleanup:
    unlink(path);
    rmdir(directory);
    return result;
}
