/* Manual macOS C caller for the disposable OpenMLS ABI probe; not an app client. */
#include "metochat_openmls_probe.h"

#include <stdio.h>

int main(void) {
    const uint8_t payload[] = {0x00, 0x41, 0xff, 0x42, 0x00};
    if (metochat_openmls_probe_abi_version() != 1) {
        fputs("OpenMLS probe ABI version mismatch\n", stderr);
        return 1;
    }
    if (metochat_openmls_probe_round_trip(payload, sizeof(payload)) !=
        METOCHAT_OPENMLS_PROBE_SUCCESS) {
        fputs("OpenMLS probe round trip failed\n", stderr);
        return 1;
    }
    if (metochat_openmls_probe_round_trip(NULL, sizeof(payload)) !=
        METOCHAT_OPENMLS_PROBE_INVALID_ARGUMENT) {
        fputs("OpenMLS probe accepted a null pointer\n", stderr);
        return 1;
    }
    puts("OpenMLS probe C host smoke passed");
    return 0;
}
