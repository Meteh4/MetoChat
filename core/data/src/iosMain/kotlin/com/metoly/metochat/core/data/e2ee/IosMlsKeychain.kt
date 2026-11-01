@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.UnsafeNumber::class,
    kotlinx.cinterop.BetaInteropApi::class)

package com.metoly.metochat.core.data.e2ee

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArrayOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDictionaryCreate
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFAllocatorDefault
import platform.CoreFoundation.kCFBooleanTrue
// Objective-C NSData constructors are Kotlin/Native extensions in Foundation.
import platform.Foundation.*
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.SecRandomCopyBytes
import platform.Security.errSecDuplicateItem
import platform.Security.errSecItemNotFound
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecReturnData
import platform.Security.kSecValueData
import platform.Security.kSecRandomDefault
import platform.posix.memcpy

/**
 * A random 256-bit SQLCipher key scoped to this application's Keychain service and owner/device.
 * ThisDeviceOnly prevents iCloud Keychain migration and device-backup restore. No default access
 * group, no synchronizable item, no fallback to NSUserDefaults, and no password in the database.
 * Keychain is OS-backed; hardware-bound key storage is NOT promised on every Apple device.
 */
internal class IosMlsKeychain(
    private val service: String = "com.metoly.metochat.mls.native.v1",
) {
    fun randomKey(): ByteArray = ByteArray(32).also { key ->
        key.usePinned { pinned ->
            check(SecRandomCopyBytes(kSecRandomDefault, key.size.convert(), pinned.addressOf(0)) == errSecSuccess) {
                "iOS secure random unavailable"
            }
        }
    }

    /** Null only for an item never written; a locked/missing entitlement or malformed item throws. */
    fun read(account: String): ByteArray? = memScoped {
        val out = alloc<CFTypeRefVar>()
        out.value = null
        val status = query(account, kSecReturnData to kCFBooleanTrue) { SecItemCopyMatching(it, out.ptr) }
        if (status == errSecItemNotFound) return@memScoped null
        checkStatus("read", status)
        val data = CFBridgingRelease(out.value) as? NSData ?: error("Invalid MLS Keychain item")
        check(data.length.toInt() == 32) { "Invalid MLS Keychain key length" }
        ByteArray(32).also { key -> key.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) } }
    }

    /** A duplicate is evidence of a stale or interrupted installation; NEVER overwrite it. */
    fun add(account: String, key: ByteArray) {
        require(key.size == 32) { "Invalid MLS database key" }
        key.usePinned { pinned ->
            val data = NSData.create(bytes = pinned.addressOf(0), length = key.size.toULong())
            val retained = CFBridgingRetain(data)
            try {
                val status = query(account,
                    kSecAttrAccessible to kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
                    kSecValueData to retained,
                ) { SecItemAdd(it, null) }
                check(status != errSecDuplicateItem) { "MLS Keychain identity already exists" }
                checkStatus("add", status)
            } finally {
                CFBridgingRelease(retained)
            }
        }
    }

    fun hasAny(): Boolean {
        val status = query(null) { SecItemCopyMatching(it, null) }
        if (status == errSecItemNotFound) return false
        checkStatus("hasAny", status)
        return true
    }

    fun erase(account: String) {
        val status = query(account) { SecItemDelete(it) }
        if (status != errSecItemNotFound) checkStatus("erase", status)
    }

    /** Includes orphaned items left by an interrupted create or a previous app installation. */
    fun eraseAll() {
        val status = query(null) { SecItemDelete(it) }
        if (status != errSecItemNotFound) checkStatus("eraseAll", status)
    }

    private fun checkStatus(operation: String, status: Int) {
        check(status == errSecSuccess) { "iOS MLS Keychain $operation failed ($status)" }
    }

    private inline fun <T> query(
        account: String?, vararg extra: Pair<CFStringRef?, CFTypeRef?>,
        operation: (CFDictionaryRef?) -> T,
    ): T = memScoped {
        val cfService = CFBridgingRetain(service)
        val cfAccount = account?.let { CFBridgingRetain(it) }
        try {
            val entries = mutableMapOf<CFStringRef?, CFTypeRef?>(
                kSecClass to kSecClassGenericPassword,
                kSecAttrService to cfService,
            )
            if (cfAccount != null) entries[kSecAttrAccount] = cfAccount
            entries.putAll(extra)
            val keys = allocArrayOf(*entries.keys.toTypedArray())
            val values = allocArrayOf(*entries.values.toTypedArray())
            val dictionary = CFDictionaryCreate(kCFAllocatorDefault, keys.reinterpret(),
                values.reinterpret(), entries.size.convert(), null, null)
            try { operation(dictionary) } finally { CFBridgingRelease(dictionary) }
        } finally {
            CFBridgingRelease(cfAccount)
            CFBridgingRelease(cfService)
        }
    }
}
