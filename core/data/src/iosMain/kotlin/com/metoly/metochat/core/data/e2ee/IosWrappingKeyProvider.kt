@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.CryptoPlatform
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.cstr
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.CFDataGetBytePtr
import platform.CoreFoundation.CFDataGetLength
import platform.CoreFoundation.CFDataRef
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionarySetValue
import platform.CoreFoundation.CFMutableDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringCreateWithCString
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFAllocatorDefault
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFStringEncodingUTF8
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.errSecDuplicateItem
import platform.Security.errSecInteractionNotAllowed
import platform.Security.errSecItemNotFound
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData

/**
 * L1 of ADR 0066 §2 on iOS: the wrapping key is a Keychain item and this class never writes it anywhere else (P01-004).
 *
 * **The attributes are the decision, so they are written down here rather than assumed:**
 *
 * - `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly` — the key is readable after the first unlock following a boot and never before it, which is what lets the app
 *   receive in the background without demanding an unlock for every message; `ThisDeviceOnly` keeps it out of iCloud and local backups, so a restored copy of the app
 *   container on another device cannot open history sealed here. Biometric-only accessibility is **deliberately absent**: it would stop background receive, the same
 *   reasoning ADR 0066 §5 records for Android's "no user authentication required" key.
 * - **No `kSecAttrAccessGroup`.** An access group is what makes an item reachable from an app extension; omitting it keeps the item in the app's own default group, so
 *   the notification service extension and the widget extension cannot reach the E2EE wrapping key even if either were compromised. Adding a group here is a decision to
 *   widen that boundary, not a detail.
 * - No `kSecAttrSynchronizable`: a key that travels to other devices is not a device key.
 *
 * The Keychain holds the *key*, not the secrets: the vault stores `iv ‖ AES-256-GCM(wrapping key, …)` beside each secret ([WrappingKeyVault]), the same envelope the
 * Android provider produces, so a locked device and a missing key produce different answers instead of the same one.
 *
 * **What a host test cannot observe** — the Keychain, and the platform applying those attributes. What can be observed without a device is that this compiles and that
 * the mapping from `OSStatus` to [VaultState] is explicit: a locked device answers `Locked` and is never read as "nothing was ever written", because that reading is what
 * starts a new identity on a device that merely cannot be unlocked yet.
 */
@OptIn(ExperimentalForeignApi::class)
internal class IosWrappingKeyProvider(
    private val crypto: CryptoPlatform = CryptoPlatform(),
    private val service: String = DEFAULT_SERVICE,
    private val account: String = DEFAULT_ACCOUNT,
) : WrappingKeyProvider {

    /** Read once and kept for the process: `usability()` sits in front of every vault read and must not be a Keychain round trip each time. */
    private var cachedKey: ByteArray? = null

    override fun usability(): VaultState? =
        when (val read = readWrappingKey()) {
            is KeychainRead.Found -> null
            // A key that was never written is not a failure: [wrap] provisions it. Only an item that exists and cannot be read is.
            KeychainRead.Absent -> null
            is KeychainRead.Failed -> read.state
        }

    override fun wrap(plaintext: ByteArray): WrappingResult {
        val key = wrappingKeyOrNull() ?: return WrappingResult.Failed(VaultState.Unavailable)
        val iv = crypto.randomBytes(IV_BYTES)
        val sealed = runCatching { crypto.sealRecord(key, iv, plaintext, ASSOCIATED_DATA) }.getOrNull()
            ?: return WrappingResult.Failed(VaultState.Corrupt)
        return WrappingResult.Bytes(iv + sealed)
    }

    override fun unwrap(wrapped: ByteArray): WrappingResult {
        if (wrapped.size <= IV_BYTES) return WrappingResult.Failed(VaultState.Corrupt)
        val key = wrappingKeyOrNull() ?: return WrappingResult.Failed(VaultState.Unavailable)
        val iv = wrapped.copyOfRange(0, IV_BYTES)
        val body = wrapped.copyOfRange(IV_BYTES, wrapped.size)
        // `openRecord` answers null when the tag does not verify: tampered, truncated, or wrapped under another key. That is Corrupt and never a retry.
        val opened = crypto.openRecord(key, iv, body, ASSOCIATED_DATA)
            ?: return WrappingResult.Failed(VaultState.Corrupt)
        return WrappingResult.Bytes(opened)
    }

    private fun wrappingKeyOrNull(): ByteArray? {
        cachedKey?.let { return it }
        return when (val read = readWrappingKey()) {
            is KeychainRead.Found -> read.bytes.also { cachedKey = it }
            KeychainRead.Absent -> provisionKey()
            is KeychainRead.Failed -> null
        }
    }

    /**
     * Creates the wrapping key **only when the item does not exist**. A key that exists but cannot be read is never replaced: a fresh wrapping key over old ciphertext
     * is a device that silently loses every secret it had, the one outcome ADR 0066 §4 forbids.
     */
    private fun provisionKey(): ByteArray? {
        val fresh = crypto.randomBytes(KEY_BYTES)
        val status = addToKeychain(fresh)
        if (status == errSecDuplicateItem) {
            // Another thread or process provisioned it first; the winner's key is the one that may be used.
            return (readWrappingKey() as? KeychainRead.Found)?.bytes?.also { cachedKey = it }
        }
        if (status != errSecSuccess) return null
        cachedKey = fresh
        return fresh
    }

    private fun readWrappingKey(): KeychainRead = memScoped {
        val query = baseQuery() ?: return@memScoped KeychainRead.Failed(VaultState.Unavailable)
        val result = alloc<CFTypeRefVar>()
        val status = SecItemCopyMatching(query, result.ptr)
        CFRelease(query)
        when {
            status == errSecSuccess -> {
                val ref = result.value ?: return@memScoped KeychainRead.Failed(VaultState.Corrupt)
                // The Keychain hands back a `CFTypeRef`; the query asked for data, so the destination type names the cast and no private
                // CoreFoundation struct has to be referenced by name.
                val data: CFDataRef = ref.reinterpret()
                val length = CFDataGetLength(data).toInt()
                // `readBytes` rather than a per-element loop: it takes the pointer as non-null inside `let`, which is the form the compiler can
                // check without a smart cast on a captured nullable.
                val copy = CFDataGetBytePtr(data)?.let { bytes ->
                    if (length <= 0) null else bytes.reinterpret<ByteVar>().readBytes(length)
                }
                CFRelease(ref)
                when {
                    copy == null -> KeychainRead.Failed(VaultState.Corrupt)
                    copy.size != KEY_BYTES -> KeychainRead.Failed(VaultState.Corrupt)
                    else -> KeychainRead.Found(copy)
                }
            }
            status == errSecItemNotFound -> KeychainRead.Absent
            // The item is there, but the device has not been unlocked since boot or data protection refuses this process.
            status == errSecInteractionNotAllowed -> KeychainRead.Failed(VaultState.Locked)
            else -> KeychainRead.Failed(VaultState.Unavailable)
        }
    }

    private fun addToKeychain(key: ByteArray): Int = memScoped {
        val attributes = baseQuery() ?: return@memScoped ERROR
        val value = key.toCFData()
        if (value == null) {
            CFRelease(attributes)
            return@memScoped ERROR
        }
        CFDictionarySetValue(attributes, kSecValueData, value)
        // The accessibility class is set at creation, because the platform will not change it afterwards.
        CFDictionarySetValue(attributes, kSecAttrAccessible, kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly)
        val status = SecItemAdd(attributes, null)
        CFRelease(value)
        CFRelease(attributes)
        status
    }

    /** Class, service and account: the identity of the item, for every call. The caller releases it. */
    private fun baseQuery(): CFMutableDictionaryRef? = memScoped {
        // The dictionary must own/retain the CFString keys and values. Passing null callbacks
        // creates a non-retaining dictionary; releasing serviceRef/accountRef below would leave
        // dangling CFString pointers which can crash inside SecItemCopyMatching (observed on the
        // iOS simulator during login).
        val query = CFDictionaryCreateMutable(
            kCFAllocatorDefault,
            0,
            kCFTypeDictionaryKeyCallBacks.ptr,
            kCFTypeDictionaryValueCallBacks.ptr,
        ) ?: return@memScoped null
        val serviceRef = CFStringCreateWithCString(kCFAllocatorDefault, service.cstr.ptr, kCFStringEncodingUTF8)
        val accountRef = CFStringCreateWithCString(kCFAllocatorDefault, account.cstr.ptr, kCFStringEncodingUTF8)
        if (serviceRef == null || accountRef == null) {
            serviceRef?.let { CFRelease(it) }
            accountRef?.let { CFRelease(it) }
            CFRelease(query)
            return@memScoped null
        }
        CFDictionarySetValue(query, kSecClass, kSecClassGenericPassword)
        CFDictionarySetValue(query, kSecAttrService, serviceRef)
        CFDictionarySetValue(query, kSecAttrAccount, accountRef)
        // A read asks for the data of one item; an add ignores both keys and sets what it needs below.
        CFDictionarySetValue(query, kSecReturnData, kCFBooleanTrue)
        CFDictionarySetValue(query, kSecMatchLimit, kSecMatchLimitOne)
        CFRelease(serviceRef)
        CFRelease(accountRef)
        query
    }

    private fun ByteArray.toCFData(): CFDataRef? {
        if (isEmpty()) return CFDataCreate(kCFAllocatorDefault, null, 0.convert())
        return usePinned { pinned ->
            CFDataCreate(kCFAllocatorDefault, pinned.addressOf(0).reinterpret(), size.convert())
        }
    }

    private sealed interface KeychainRead {
        class Found(val bytes: ByteArray) : KeychainRead
        data object Absent : KeychainRead
        class Failed(val state: VaultState) : KeychainRead
    }

    private companion object {
        /** Names the item inside the app's own Keychain group; changing it means a new key, i.e. an orphaned vault. */
        const val DEFAULT_SERVICE: String = "com.metoly.metochat.vault"
        const val DEFAULT_ACCOUNT: String = "wrapping-key"
        const val KEY_BYTES: Int = 32
        const val IV_BYTES: Int = 12

        /** A status the Keychain never returns, used only when the query could not be built. */
        const val ERROR: Int = -1

        /**
         * Binds every wrapped secret to the purpose it was wrapped for: a ciphertext copied into another slot does not open, because the same constant is the
         * associated data on both sides.
         */
        val ASSOCIATED_DATA: ByteArray = "metochat.vault.wrapping".encodeToByteArray()
    }
}
