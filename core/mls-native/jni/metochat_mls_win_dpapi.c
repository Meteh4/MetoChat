/* Windows Desktop ONLY: wrap the SQLCipher key with CurrentUser DPAPI.
 * No PowerShell process, command-line secrets, password-derived fallback or plaintext file.
 */
#include <jni.h>
#include <windows.h>
#include <wincrypt.h>
#include <stdint.h>
#include <stdlib.h>

static void failure(JNIEnv *env, const char *message) {
    if ((*env)->ExceptionCheck(env)) return;
    jclass klass = (*env)->FindClass(env, "java/lang/IllegalStateException");
    if (klass != NULL) {
        (*env)->ThrowNew(env, klass, message);
        (*env)->DeleteLocalRef(env, klass);
    }
}

static jbyteArray transform(JNIEnv *env, jbyteArray input, jbyteArray context, int protect) {
    if (input == NULL || context == NULL) {
        failure(env, "Missing MLS DPAPI input"); return NULL;
    }
    jsize length = (*env)->GetArrayLength(env, input);
    jsize entropy_length = (*env)->GetArrayLength(env, context);
    if ((protect && length != 32) || (!protect && (length < 32 || length > 4096)) ||
        entropy_length < 16 || entropy_length > 256) {
        failure(env, "Invalid MLS DPAPI input"); return NULL;
    }
    BYTE *bytes = (BYTE *)malloc((size_t)length);
    BYTE entropy[256];
    if (bytes == NULL) { failure(env, "MLS DPAPI allocation failed"); return NULL; }
    (*env)->GetByteArrayRegion(env, input, 0, length, (jbyte *)bytes);
    (*env)->GetByteArrayRegion(env, context, 0, entropy_length, (jbyte *)entropy);
    if ((*env)->ExceptionCheck(env)) {
        SecureZeroMemory(bytes, (size_t)length);
        SecureZeroMemory(entropy, sizeof(entropy));
        free(bytes);
        return NULL;
    }
    DATA_BLOB data = {(DWORD)length, bytes};
    DATA_BLOB salt = {(DWORD)entropy_length, entropy};
    DATA_BLOB output = {0, NULL};
    BOOL ok = protect
        ? CryptProtectData(&data, L"MetoChat MLS database key", &salt, NULL, NULL,
                           CRYPTPROTECT_UI_FORBIDDEN, &output)
        : CryptUnprotectData(&data, NULL, &salt, NULL, NULL,
                             CRYPTPROTECT_UI_FORBIDDEN, &output);
    SecureZeroMemory(bytes, (size_t)length);
    SecureZeroMemory(entropy, sizeof(entropy));
    free(bytes);
    jbyteArray result = NULL;
    if (!ok || output.cbData > 4096 || output.cbData < 32 || (!protect && output.cbData != 32)) {
        failure(env, "MLS DPAPI key is unavailable or invalid");
    } else {
        result = (*env)->NewByteArray(env, (jsize)output.cbData);
        if (result != NULL) (*env)->SetByteArrayRegion(env, result, 0, (jsize)output.cbData,
                                                       (const jbyte *)output.pbData);
    }
    if (output.pbData != NULL) {
        SecureZeroMemory(output.pbData, output.cbData);
        LocalFree(output.pbData);
    }
    return result;
}

JNIEXPORT jbyteArray JNICALL Java_com_metoly_metochat_core_data_e2ee_DesktopMlsWindowsDpapi_protect(
    JNIEnv *env, jobject self, jbyteArray input, jbyteArray context) {
    (void)self;
    return transform(env, input, context, 1);
}

JNIEXPORT jbyteArray JNICALL Java_com_metoly_metochat_core_data_e2ee_DesktopMlsWindowsDpapi_unprotect(
    JNIEnv *env, jobject self, jbyteArray input, jbyteArray context) {
    (void)self;
    return transform(env, input, context, 0);
}
