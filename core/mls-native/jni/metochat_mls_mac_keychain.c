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

static CFStringRef checked_service(JNIEnv *env, jstring name) {
    if (name == NULL) { failure(env, "Missing MLS Keychain service"); return NULL; }
    const char *text = (*env)->GetStringUTFChars(env, name, NULL);
    if (text == NULL) return NULL;
    static const char *product = "com.metoly.metochat.mls.native.v1";
    static const char *test = "com.metoly.metochat.mls.test.desktop.";
    size_t prefix = strlen(test);
    int allowed = strcmp(text, product) == 0;
    if (!allowed && strncmp(text, test, prefix) == 0 && strlen(text) == prefix + 36) {
        allowed = 1;
        for (size_t index = 0; index < 36; index++) {
            char c = text[prefix + index];
            if (index == 8 || index == 13 || index == 18 || index == 23) {
                if (c != '-') allowed = 0;
            } else if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) {
                allowed = 0;
            }
        }
    }
    CFStringRef service = allowed ? CFStringCreateWithCString(kCFAllocatorDefault, text,
        kCFStringEncodingASCII) : NULL;
    (*env)->ReleaseStringUTFChars(env, name, text);
    if (service == NULL) failure(env, "Invalid MLS Keychain service");
    return service;
}

static CFMutableDictionaryRef query(CFStringRef service, CFStringRef account) {
    CFMutableDictionaryRef result = CFDictionaryCreateMutable(kCFAllocatorDefault, 0,
        &kCFTypeDictionaryKeyCallBacks, &kCFTypeDictionaryValueCallBacks);
    if (result == NULL) return NULL;
    CFDictionarySetValue(result, kSecClass, kSecClassGenericPassword);
    CFDictionarySetValue(result, kSecAttrService, service);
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

JNIEXPORT jboolean JNICALL Java_com_metoly_metochat_core_data_e2ee_DesktopMlsMacKeychain_hasAnyNative(
    JNIEnv *env, jobject self, jstring serviceName) {
    (void)self;
    CFStringRef service = checked_service(env, serviceName);
    if (service == NULL) return JNI_FALSE;
    CFMutableDictionaryRef request = query(service, NULL);
    CFRelease(service);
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

JNIEXPORT jbyteArray JNICALL Java_com_metoly_metochat_core_data_e2ee_DesktopMlsMacKeychain_readNative(
    JNIEnv *env, jobject self, jstring serviceName, jstring name) {
    (void)self;
    CFStringRef service = checked_service(env, serviceName);
    if (service == NULL) return NULL;
    CFStringRef account = account_string(env, name);
    if (account == NULL) { CFRelease(service); return NULL; }
    CFMutableDictionaryRef request = query(service, account);
    CFRelease(account);
    CFRelease(service);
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

JNIEXPORT void JNICALL Java_com_metoly_metochat_core_data_e2ee_DesktopMlsMacKeychain_addNative(
    JNIEnv *env, jobject self, jstring serviceName, jstring name, jbyteArray input) {
    (void)self;
    if (input == NULL || (*env)->GetArrayLength(env, input) != 32) {
        failure(env, "Invalid MLS Keychain key"); return;
    }
    CFStringRef service = checked_service(env, serviceName);
    if (service == NULL) return;
    CFStringRef account = account_string(env, name);
    if (account == NULL) { CFRelease(service); return; }
    unsigned char key[32];
    (*env)->GetByteArrayRegion(env, input, 0, 32, (jbyte *)key);
    if ((*env)->ExceptionCheck(env)) {
        CFRelease(account); CFRelease(service); wipe(key, sizeof(key)); return;
    }
    CFDataRef data = CFDataCreate(kCFAllocatorDefault, key, 32);
    wipe(key, sizeof(key));
    CFMutableDictionaryRef request = query(service, account);
    CFRelease(account);
    CFRelease(service);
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

JNIEXPORT void JNICALL Java_com_metoly_metochat_core_data_e2ee_DesktopMlsMacKeychain_eraseAllNative(
    JNIEnv *env, jobject self, jstring serviceName) {
    (void)self;
    CFStringRef service = checked_service(env, serviceName);
    if (service == NULL) return;
    CFMutableDictionaryRef request = query(service, NULL);
    CFRelease(service);
    if (request == NULL) { failure(env, "MLS Keychain query failed"); return; }
    OSStatus status = SecItemDelete(request);
    CFRelease(request);
    if (status != errSecSuccess && status != errSecItemNotFound) {
        failure(env, "MLS Keychain erasure failed");
    }
}
