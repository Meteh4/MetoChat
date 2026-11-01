/* macOS Desktop ONLY: store the SQLCipher key in the user's unsynchronised login Keychain.
 * This is not compiled into Android or the iOS test app. The per-app service isolates erasure;
 * neither the key nor its password is ever passed through a shell/process command line.
 */
#include <jni.h>
#include <Security/Security.h>
#include <CoreFoundation/CoreFoundation.h>
#include <string.h>

static void wipe(void *memory, size_t size) {
    volatile unsigned char *bytes = (volatile unsigned char *)memory;
    while (size-- != 0) *bytes++ = 0;
}

static void failure(JNIEnv *env, const char *message) {
    if ((*env)->ExceptionCheck(env)) return;
    jclass klass = (*env)->FindClass(env, "java/lang/IllegalStateException");
    if (klass != NULL) {
        (*env)->ThrowNew(env, klass, message);
        (*env)->DeleteLocalRef(env, klass);
    }
}

static CFMutableDictionaryRef query(CFStringRef account) {
    CFMutableDictionaryRef result = CFDictionaryCreateMutable(kCFAllocatorDefault, 0,
        &kCFTypeDictionaryKeyCallBacks, &kCFTypeDictionaryValueCallBacks);
    if (result == NULL) return NULL;
    CFDictionarySetValue(result, kSecClass, kSecClassGenericPassword);
    CFDictionarySetValue(result, kSecAttrService, CFSTR("com.metoly.metochat.mls.native.v1"));
    CFDictionarySetValue(result, kSecAttrSynchronizable, kCFBooleanFalse);
    if (account != NULL) CFDictionarySetValue(result, kSecAttrAccount, account);
    return result;
}

static CFStringRef account_string(JNIEnv *env, jstring value) {
    if (value == NULL) { failure(env, "Missing MLS Keychain account"); return NULL; }
    const char *text = (*env)->GetStringUTFChars(env, value, NULL);
    if (text == NULL) return NULL;
    size_t length = strlen(text);
    int valid = length >= 8 && length <= 165;
    for (size_t index = 0; valid && index < length; index++) {
        char c = text[index];
        valid = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') ||
                (c >= '0' && c <= '9') || c == '.' || c == '-' || c == '_';
    }
    CFStringRef result = valid ? CFStringCreateWithCString(kCFAllocatorDefault, text,
        kCFStringEncodingASCII) : NULL;
    (*env)->ReleaseStringUTFChars(env, value, text);
    if (result == NULL) failure(env, "Invalid MLS Keychain account");
    return result;
}

JNIEXPORT jboolean JNICALL Java_com_metoly_metochat_core_data_e2ee_DesktopMlsMacKeychain_hasAny(
    JNIEnv *env, jobject self) {
    (void)self;
    CFMutableDictionaryRef request = query(NULL);
    if (request == NULL) { failure(env, "MLS Keychain query failed"); return JNI_FALSE; }
    CFDictionarySetValue(request, kSecMatchLimit, kSecMatchLimitOne);
    CFDictionarySetValue(request, kSecReturnAttributes, kCFBooleanTrue);
    CFTypeRef result = NULL;
    OSStatus status = SecItemCopyMatching(request, &result);
    if (result != NULL) CFRelease(result);
    CFRelease(request);
    if (status == errSecItemNotFound) return JNI_FALSE;
    if (status != errSecSuccess) { failure(env, "MLS Keychain lookup failed"); return JNI_FALSE; }
    return JNI_TRUE;
}

JNIEXPORT jbyteArray JNICALL Java_com_metoly_metochat_core_data_e2ee_DesktopMlsMacKeychain_read(
    JNIEnv *env, jobject self, jstring name) {
    (void)self;
    CFStringRef account = account_string(env, name);
    if (account == NULL) return NULL;
    CFMutableDictionaryRef request = query(account);
    CFRelease(account);
    if (request == NULL) { failure(env, "MLS Keychain query failed"); return NULL; }
    CFDictionarySetValue(request, kSecMatchLimit, kSecMatchLimitOne);
    CFDictionarySetValue(request, kSecReturnData, kCFBooleanTrue);
    CFTypeRef result = NULL;
    OSStatus status = SecItemCopyMatching(request, &result);
    CFRelease(request);
    if (status == errSecItemNotFound) {
        if (result != NULL) CFRelease(result);
        return NULL;
    }
    if (status != errSecSuccess || result == NULL || CFGetTypeID(result) != CFDataGetTypeID() ||
        CFDataGetLength((CFDataRef)result) != 32) {
        if (result != NULL) CFRelease(result);
        failure(env, "MLS Keychain key is unavailable or invalid");
        return NULL;
    }
    jbyteArray output = (*env)->NewByteArray(env, 32);
    if (output != NULL) (*env)->SetByteArrayRegion(env, output, 0, 32,
        (const jbyte *)CFDataGetBytePtr((CFDataRef)result));
    CFRelease(result);
    return output;
}

JNIEXPORT void JNICALL Java_com_metoly_metochat_core_data_e2ee_DesktopMlsMacKeychain_add(
    JNIEnv *env, jobject self, jstring name, jbyteArray input) {
    (void)self;
    if (input == NULL || (*env)->GetArrayLength(env, input) != 32) {
        failure(env, "Invalid MLS Keychain key"); return;
    }
    CFStringRef account = account_string(env, name);
    if (account == NULL) return;
    unsigned char key[32];
    (*env)->GetByteArrayRegion(env, input, 0, 32, (jbyte *)key);
    if ((*env)->ExceptionCheck(env)) { CFRelease(account); wipe(key, sizeof(key)); return; }
    CFDataRef data = CFDataCreate(kCFAllocatorDefault, key, 32);
    wipe(key, sizeof(key));
    CFMutableDictionaryRef request = query(account);
    CFRelease(account);
    if (request == NULL || data == NULL) {
        if (request != NULL) CFRelease(request);
        if (data != NULL) CFRelease(data);
        failure(env, "MLS Keychain allocation failed"); return;
    }
    CFDictionarySetValue(request, kSecValueData, data);
    CFDictionarySetValue(request, kSecAttrLabel, CFSTR("MetoChat MLS database key"));
    OSStatus status = SecItemAdd(request, NULL);
    CFRelease(request);
    CFRelease(data);
    if (status != errSecSuccess) failure(env, "MLS Keychain reservation failed");
}

JNIEXPORT void JNICALL Java_com_metoly_metochat_core_data_e2ee_DesktopMlsMacKeychain_eraseAll(
    JNIEnv *env, jobject self) {
    (void)self;
    CFMutableDictionaryRef request = query(NULL);
    if (request == NULL) { failure(env, "MLS Keychain query failed"); return; }
    OSStatus status = SecItemDelete(request);
    CFRelease(request);
    if (status != errSecSuccess && status != errSecItemNotFound) {
        failure(env, "MLS Keychain erasure failed");
    }
}
