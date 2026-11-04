/* Android/Desktop JNI transport for the SQLCipher-only MetoChat MLS library.
 *
 * JNI copies all inputs before a native call; no Java array is pinned while OpenMLS/SQLCipher
 * executes. Results are copied into Java-owned arrays and freed with the matching C ABI
 * function on every path. Only non-secret numeric error codes cross the exception boundary.
 * This file never creates an identity implicitly and never interprets an MLS wire.
 */
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <stdio.h>
#include <string.h>

#include "metochat_mls_native.h"

#define MAX_PATH 4096
#define MAX_DEVICE 128
#define MAX_ROSTER (2 + 256 * (1 + MAX_DEVICE + 32))
#define MAX_REQUEST (2 * 1024 * 1024)
#define MAX_RESULT (16 * 1024 * 1024)

static void wipe(void *pointer, size_t length) {
    volatile uint8_t *bytes = (volatile uint8_t *)pointer;
    while (length-- != 0) *bytes++ = 0;
}

static void fail(JNIEnv *env, const char *type, const char *message) {
    if ((*env)->ExceptionCheck(env)) return;
    jclass klass = (*env)->FindClass(env, type);
    if (klass != NULL) {
        (*env)->ThrowNew(env, klass, message);
        (*env)->DeleteLocalRef(env, klass);
    }
}

static void fail_status(JNIEnv *env, int32_t status) {
    char message[48];
    snprintf(message, sizeof(message), "MLS native status %d", (int)status);
    fail(env, status == METOCHAT_MLS_INVALID_INPUT ? "java/lang/IllegalArgumentException"
        : "java/lang/IllegalStateException", message);
}

static uint8_t *read_array(JNIEnv *env, jbyteArray input, size_t minimum, size_t maximum,
                           size_t *length) {
    if (input == NULL) {
        fail(env, "java/lang/IllegalArgumentException", "Missing MLS input");
        return NULL;
    }
    jsize size = (*env)->GetArrayLength(env, input);
    if (size < 0 || (size_t)size < minimum || (size_t)size > maximum) {
        fail(env, "java/lang/IllegalArgumentException", "Invalid MLS input length");
        return NULL;
    }
    uint8_t *bytes = malloc(size == 0 ? 1u : (size_t)size);
    if (bytes == NULL) {
        fail(env, "java/lang/OutOfMemoryError", "MLS native allocation failed");
        return NULL;
    }
    if (size > 0) (*env)->GetByteArrayRegion(env, input, 0, size, (jbyte *)bytes);
    if ((*env)->ExceptionCheck(env)) {
        wipe(bytes, (size_t)size);
        free(bytes);
        return NULL;
    }
    *length = (size_t)size;
    return bytes;
}

static jbyteArray copy_output(JNIEnv *env, MetochatMlsBuffer output, int private_buffer) {
    if (output.length > MAX_RESULT || (output.data == NULL && output.length != 0)) {
        if (output.data != NULL) {
            if (private_buffer) metochat_mls_v2_free_private_buffer(output.data, output.length);
            else metochat_mls_v1_free_buffer(output.data, output.length);
        }
        fail(env, "java/lang/IllegalStateException", "Invalid MLS native result length");
        return NULL;
    }
    jbyteArray result = (*env)->NewByteArray(env, (jsize)output.length);
    if (result != NULL && output.length > 0) {
        (*env)->SetByteArrayRegion(env, result, 0, (jsize)output.length, (const jbyte *)output.data);
    }
    if (output.data != NULL) {
        int32_t released = private_buffer
            ? metochat_mls_v2_free_private_buffer(output.data, output.length)
            : metochat_mls_v1_free_buffer(output.data, output.length);
        if (released != METOCHAT_MLS_OK) {
            fail_status(env, released);
            return NULL;
        }
    }
    return result;
}

static MetochatMlsHandle *from_long(jlong raw) {
    return (MetochatMlsHandle *)(intptr_t)raw;
}

static jlong open_store(JNIEnv *env, jint create, jbyteArray path, jbyteArray owner,
                        jbyteArray device, jbyteArray key) {
    size_t path_size = 0, owner_size = 0, device_size = 0, key_size = 0;
    uint8_t *path_bytes = NULL, *owner_bytes = NULL, *device_bytes = NULL, *key_bytes = NULL;
    MetochatMlsHandle *handle = NULL;
    int32_t status = METOCHAT_MLS_INVALID_INPUT;
    path_bytes = read_array(env, path, 1, MAX_PATH, &path_size);
    if (path_bytes == NULL) goto end;
    owner_bytes = read_array(env, owner, 16, 16, &owner_size);
    if (owner_bytes == NULL) goto end;
    device_bytes = read_array(env, device, 8, MAX_DEVICE, &device_size);
    if (device_bytes == NULL) goto end;
    key_bytes = read_array(env, key, 32, 32, &key_size);
    if (key_bytes == NULL) goto end;
    status = create
        ? metochat_mls_v1_create(path_bytes, path_size, owner_bytes, owner_size,
                                 device_bytes, device_size, key_bytes, key_size, &handle)
        : metochat_mls_v1_open(path_bytes, path_size, owner_bytes, owner_size,
                               device_bytes, device_size, key_bytes, key_size, &handle);
    if (status != METOCHAT_MLS_OK) fail_status(env, status);
end:
    if (key_bytes != NULL) { wipe(key_bytes, key_size); free(key_bytes); }
    if (device_bytes != NULL) free(device_bytes);
    if (owner_bytes != NULL) free(owner_bytes);
    if (path_bytes != NULL) free(path_bytes);
    if ((*env)->ExceptionCheck(env) || status != METOCHAT_MLS_OK) {
        if (handle != NULL) metochat_mls_v1_close(handle);
        return 0;
    }
    return (jlong)(intptr_t)handle;
}

JNIEXPORT jint JNICALL Java_com_metoly_metochat_core_data_e2ee_MlsNativeJni_abiVersion(
    JNIEnv *env, jobject self) {
    (void)env; (void)self;
    return (jint)metochat_mls_v2_abi_version();
}

JNIEXPORT jint JNICALL Java_com_metoly_metochat_core_data_e2ee_MlsNativeJni_operationSetVersion(
    JNIEnv *env, jobject self) {
    (void)env; (void)self;
    return (jint)metochat_mls_v2_operation_set_version();
}

JNIEXPORT jlong JNICALL Java_com_metoly_metochat_core_data_e2ee_MlsNativeJni_create(
    JNIEnv *env, jobject self, jbyteArray path, jbyteArray owner,
    jbyteArray device, jbyteArray key) {
    (void)self;
    return open_store(env, 1, path, owner, device, key);
}

JNIEXPORT jlong JNICALL Java_com_metoly_metochat_core_data_e2ee_MlsNativeJni_open(
    JNIEnv *env, jobject self, jbyteArray path, jbyteArray owner,
    jbyteArray device, jbyteArray key) {
    (void)self;
    return open_store(env, 0, path, owner, device, key);
}

JNIEXPORT void JNICALL Java_com_metoly_metochat_core_data_e2ee_MlsNativeJni_close(
    JNIEnv *env, jobject self, jlong handle) {
    (void)self;
    if (from_long(handle) == NULL) {
        fail(env, "java/lang/IllegalArgumentException", "Missing MLS handle");
        return;
    }
    int32_t status = metochat_mls_v1_close(from_long(handle));
    if (status != METOCHAT_MLS_OK) fail_status(env, status);
}

JNIEXPORT jbyteArray JNICALL Java_com_metoly_metochat_core_data_e2ee_MlsNativeJni_signatureKey(
    JNIEnv *env, jobject self, jlong handle) {
    (void)self;
    if (from_long(handle) == NULL) {
        fail(env, "java/lang/IllegalArgumentException", "Missing MLS handle");
        return NULL;
    }
    uint8_t public_key[32] = {0};
    int32_t status = metochat_mls_v1_signature_key(from_long(handle), public_key, 32);
    if (status != METOCHAT_MLS_OK) { fail_status(env, status); return NULL; }
    jbyteArray result = (*env)->NewByteArray(env, 32);
    if (result != NULL) (*env)->SetByteArrayRegion(env, result, 0, 32, (const jbyte *)public_key);
    return result;
}

JNIEXPORT jint JNICALL Java_com_metoly_metochat_core_data_e2ee_MlsNativeJni_observeDirectory(
    JNIEnv *env, jobject self, jlong handle, jbyteArray user, jlong revision,
    jbyteArray roster) {
    (void)self;
    if (from_long(handle) == NULL) {
        fail(env, "java/lang/IllegalArgumentException", "Missing MLS handle");
        return -1;
    }
    size_t user_size = 0, roster_size = 0;
    uint8_t *user_bytes = read_array(env, user, 16, 16, &user_size);
    if (user_bytes == NULL) return -1;
    uint8_t *roster_bytes = read_array(env, roster, 2, MAX_ROSTER, &roster_size);
    if (roster_bytes == NULL) { free(user_bytes); return -1; }
    uint32_t observation = UINT32_MAX;
    int32_t status = metochat_mls_v1_observe_directory(from_long(handle), user_bytes, user_size,
        (int64_t)revision, roster_bytes, roster_size, &observation);
    free(roster_bytes);
    free(user_bytes);
    if (status != METOCHAT_MLS_OK) { fail_status(env, status); return -1; }
    if (observation > 3) {
        fail(env, "java/lang/IllegalStateException", "Invalid MLS directory observation");
        return -1;
    }
    return (jint)observation;
}

JNIEXPORT void JNICALL Java_com_metoly_metochat_core_data_e2ee_MlsNativeJni_generatePackages(
    JNIEnv *env, jobject self, jlong handle, jint count, jlong expiry, jlong now) {
    (void)self;
    if (from_long(handle) == NULL) {
        fail(env, "java/lang/IllegalArgumentException", "Missing MLS handle");
        return;
    }
    int32_t status = metochat_mls_v1_generate_packages(from_long(handle), (size_t)count,
        (int64_t)expiry, (int64_t)now);
    if (status != METOCHAT_MLS_OK) fail_status(env, status);
}

JNIEXPORT jbyteArray JNICALL Java_com_metoly_metochat_core_data_e2ee_MlsNativeJni_unpublishedPackages(
    JNIEnv *env, jobject self, jlong handle, jlong now) {
    (void)self;
    if (from_long(handle) == NULL) {
        fail(env, "java/lang/IllegalArgumentException", "Missing MLS handle");
        return NULL;
    }
    MetochatMlsBuffer output = {NULL, 0};
    int32_t status = metochat_mls_v1_unpublished_packages(from_long(handle), (int64_t)now, &output);
    if (status != METOCHAT_MLS_OK) { fail_status(env, status); return NULL; }
    return copy_output(env, output, 0);
}

JNIEXPORT void JNICALL Java_com_metoly_metochat_core_data_e2ee_MlsNativeJni_markPublishedBatch(
    JNIEnv *env, jobject self, jlong handle, jbyteArray references) {
    (void)self;
    if (from_long(handle) == NULL) {
        fail(env, "java/lang/IllegalArgumentException", "Missing MLS handle");
        return;
    }
    size_t size = 0;
    uint8_t *bytes = read_array(env, references, 32, 25 * 32, &size);
    if (bytes == NULL) return;
    int32_t status = size % 32 == 0
        ? metochat_mls_v1_mark_published_batch(from_long(handle), bytes, size / 32)
        : METOCHAT_MLS_INVALID_INPUT;
    free(bytes);
    if (status != METOCHAT_MLS_OK) fail_status(env, status);
}

JNIEXPORT jbyteArray JNICALL Java_com_metoly_metochat_core_data_e2ee_MlsNativeJni_execute(
    JNIEnv *env, jobject self, jlong handle, jbyteArray request) {
    (void)self;
    if (from_long(handle) == NULL) {
        fail(env, "java/lang/IllegalArgumentException", "Missing MLS handle");
        return NULL;
    }
    size_t length = 0;
    uint8_t *bytes = read_array(env, request, 1, MAX_REQUEST, &length);
    if (bytes == NULL) return NULL;
    MetochatMlsBuffer output = {NULL, 0};
    int32_t status = metochat_mls_v2_execute(from_long(handle), bytes, length, &output);
    wipe(bytes, length);
    free(bytes);
    if (status != METOCHAT_MLS_OK) {
        if (output.data != NULL) metochat_mls_v2_free_private_buffer(output.data, output.length);
        fail_status(env, status);
        return NULL;
    }
    return copy_output(env, output, 1);
}
