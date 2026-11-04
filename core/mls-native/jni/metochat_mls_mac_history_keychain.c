/* Signed macOS application only. Synchronisable HISTORY key, never the unsynchronised
 * SQLCipher/MLS credential from metochat_mls_mac_keychain.c. A missing signing entitlement
 * fails closed. This file is linked only into the macOS JNI shim. */
#include <jni.h>
#include <Security/Security.h>
#include <Security/SecTask.h>
#include <CoreFoundation/CoreFoundation.h>
#include <string.h>

static void history_failure(JNIEnv *env, const char *message) {
    if ((*env)->ExceptionCheck(env)) return;
    jclass klass = (*env)->FindClass(env, "java/lang/IllegalStateException");
    if (klass != NULL) {
        (*env)->ThrowNew(env, klass, message);
        (*env)->DeleteLocalRef(env, klass);
    }
}

static void history_wipe(void *memory, size_t size) {
    volatile unsigned char *bytes = (volatile unsigned char *)memory;
    while (size-- != 0) *bytes++ = 0;
}

static CFStringRef history_group(JNIEnv *env) {
    SecTaskRef task = SecTaskCreateFromSelf(kCFAllocatorDefault);
    if (task == NULL) {
        history_failure(env, "MLS history recovery requires a signed macOS app");
        return NULL;
    }
    CFTypeRef value = SecTaskCopyValueForEntitlement(task, CFSTR("keychain-access-groups"), NULL);
    CFRelease(task);
    CFStringRef result = NULL;
    if (value != NULL && CFGetTypeID(value) == CFArrayGetTypeID()) {
        CFArrayRef groups = (CFArrayRef)value;
        for (CFIndex index = 0; index < CFArrayGetCount(groups); index++) {
            CFTypeRef candidate = CFArrayGetValueAtIndex(groups, index);
            if (candidate == NULL || CFGetTypeID(candidate) != CFStringGetTypeID()) continue;
            char text[128];
            if (!CFStringGetCString((CFStringRef)candidate, text, sizeof(text), kCFStringEncodingASCII)) continue;
            size_t length = strlen(text);
            static const char suffix[] = ".com.metoly.metochat.history";
            size_t tail = sizeof(suffix) - 1;
            if (length != 10 + tail || strcmp(text + 10, suffix) != 0) continue;
            int valid = 1;
            for (size_t j = 0; j < 10; j++) {
                if (!((text[j] >= 'A' && text[j] <= 'Z') ||
                      (text[j] >= '0' && text[j] <= '9'))) valid = 0;
            }
            if (valid) { result = CFStringCreateCopy(kCFAllocatorDefault, (CFStringRef)candidate); break; }
        }
    }
    if (value != NULL) CFRelease(value);
    if (result == NULL) history_failure(env, "MLS history shared Keychain entitlement unavailable");
    return result;
}

static CFStringRef history_owner(JNIEnv *env, jstring name) {
    if (name == NULL) { history_failure(env, "Missing MLS history owner"); return NULL; }
    const char *text = (*env)->GetStringUTFChars(env, name, NULL);
    if (text == NULL) return NULL;
    int valid = strlen(text) == 36;
    for (size_t j = 0; valid && j < 36; j++) {
        char c = text[j];
        if (j == 8 || j == 13 || j == 18 || j == 23) valid = c == '-';
        else valid = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
    }
    CFStringRef result = valid ? CFStringCreateWithCString(kCFAllocatorDefault, text,
        kCFStringEncodingASCII) : NULL;
    (*env)->ReleaseStringUTFChars(env, name, text);
    if (result == NULL) history_failure(env, "Invalid MLS history owner");
    return result;
}

static CFMutableDictionaryRef history_query(CFStringRef group, CFStringRef owner) {
    CFMutableDictionaryRef request = CFDictionaryCreateMutable(kCFAllocatorDefault, 0,
        &kCFTypeDictionaryKeyCallBacks, &kCFTypeDictionaryValueCallBacks);
    if (request == NULL) return NULL;
    CFDictionarySetValue(request, kSecClass, kSecClassGenericPassword);
    CFDictionarySetValue(request, kSecAttrService, CFSTR("com.metoly.metochat.mls.history.v1"));
    CFDictionarySetValue(request, kSecAttrAccount, owner);
    CFDictionarySetValue(request, kSecAttrAccessGroup, group);
    CFDictionarySetValue(request, kSecAttrSynchronizable, kCFBooleanTrue);
    return request;
}

JNIEXPORT jbyteArray JNICALL Java_com_metoly_metochat_core_data_e2ee_DesktopMlsHistoryArchiveKeyStore_readNative(
    JNIEnv *env, jobject self, jstring ownerName) {
    (void)self;
    CFStringRef group = history_group(env);
    if (group == NULL) return NULL;
    CFStringRef owner = history_owner(env, ownerName);
    if (owner == NULL) { CFRelease(group); return NULL; }
    CFMutableDictionaryRef request = history_query(group, owner);
    CFRelease(group); CFRelease(owner);
    if (request == NULL) { history_failure(env, "MLS history Keychain allocation failed"); return NULL; }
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
        history_failure(env, "MLS history Keychain item unavailable or invalid");
        return NULL;
    }
    jbyteArray key = (*env)->NewByteArray(env, 32);
    if (key != NULL) (*env)->SetByteArrayRegion(env, key, 0, 32,
        (const jbyte *)CFDataGetBytePtr((CFDataRef)result));
    CFRelease(result);
    return key;
}

JNIEXPORT void JNICALL Java_com_metoly_metochat_core_data_e2ee_DesktopMlsHistoryArchiveKeyStore_addNative(
    JNIEnv *env, jobject self, jstring ownerName, jbyteArray input) {
    (void)self;
    if (input == NULL || (*env)->GetArrayLength(env, input) != 32) {
        history_failure(env, "Invalid MLS history archive key"); return;
    }
    CFStringRef group = history_group(env);
    if (group == NULL) return;
    CFStringRef owner = history_owner(env, ownerName);
    if (owner == NULL) { CFRelease(group); return; }
    unsigned char key[32];
    (*env)->GetByteArrayRegion(env, input, 0, 32, (jbyte *)key);
    if ((*env)->ExceptionCheck(env)) {
        CFRelease(owner); CFRelease(group); history_wipe(key, sizeof(key)); return;
    }
    CFDataRef data = CFDataCreate(kCFAllocatorDefault, key, 32);
    history_wipe(key, sizeof(key));
    CFMutableDictionaryRef request = history_query(group, owner);
    CFRelease(owner); CFRelease(group);
    if (data == NULL || request == NULL) {
        if (data != NULL) CFRelease(data);
        if (request != NULL) CFRelease(request);
        history_failure(env, "MLS history Keychain allocation failed"); return;
    }
    CFDictionarySetValue(request, kSecValueData, data);
    CFDictionarySetValue(request, kSecAttrLabel, CFSTR("MetoChat encrypted history recovery key"));
    OSStatus status = SecItemAdd(request, NULL);
    CFRelease(data); CFRelease(request);
    if (status != errSecSuccess) history_failure(env, "MLS history Keychain add failed");
}
