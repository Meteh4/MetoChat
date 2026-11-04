@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)
@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import kotlin.uuid.Uuid
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArrayOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import platform.CoreFoundation.CFDictionaryCreate
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFAllocatorDefault
import platform.CoreFoundation.kCFBooleanTrue
import platform.Foundation.*
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.errSecDuplicateItem
import platform.Security.errSecItemNotFound
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessGroup
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlock
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecAttrSynchronizable
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData
import platform.posix.memcpy

/**
 * A separate synchronisable iCloud Keychain item: NEVER the ThisDeviceOnly SQLCipher/MLS key.
 * The shared access group must also be signed into the macOS app. Derive the team prefix from
 * this project's configured signed bundle ID; do not guess an access group if signing changes.
 * A non-synchronising iCloud account may have no matching item: that is NOT a decryption key.
 */
internal class IosMlsHistoryArchiveKeyStore : MlsHistoryArchiveKeyStore {
    override suspend fun read(ownerId: String): ByteArray? = withContext(Dispatchers.IO) {
        memScoped {
            val out = alloc<CFTypeRefVar>()
            out.value = null
            val status = query(ownerId,
                kSecMatchLimit to kSecMatchLimitOne,
                kSecReturnData to kCFBooleanTrue,
            ) { SecItemCopyMatching(it, out.ptr) }
            if (status == errSecItemNotFound) return@memScoped null
            check(status == errSecSuccess) { "MLS history Keychain read failed ($status)" }
            val data = CFBridgingRelease(out.value) as? NSData
                ?: error("Invalid MLS history Keychain item")
            check(data.length.toInt() == 32) { "Invalid MLS history Keychain key" }
            ByteArray(32).also { key ->
                key.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
            }
        }
    }

    override suspend fun add(ownerId: String, key: ByteArray): Unit = withContext(Dispatchers.IO) {
        require(key.size == 32) { "Invalid MLS history archive key" }
        key.usePinned { pinned ->
            val data = NSData.create(bytes = pinned.addressOf(0), length = 32uL)
            val retained = CFBridgingRetain(data)
            try {
                val status = query(ownerId,
                    kSecAttrAccessible to kSecAttrAccessibleAfterFirstUnlock,
                    kSecValueData to retained,
                ) { SecItemAdd(it, null) }
                check(status != errSecDuplicateItem) { "MLS history Keychain item already exists" }
                check(status == errSecSuccess) { "MLS history Keychain add failed ($status)" }
            } finally { CFBridgingRelease(retained) }
        }
    }

    private inline fun <T> query(
        ownerId: String, vararg extra: Pair<CFStringRef?, CFTypeRef?>,
        operation: (CFDictionaryRef?) -> T,
    ): T = memScoped {
        require(runCatching { Uuid.parse(ownerId).toString() == ownerId }.getOrDefault(false)) {
            "Invalid MLS history owner"
        }
        val group = accessGroup()
        val cfGroup = CFBridgingRetain(group)
        val cfService = CFBridgingRetain(SERVICE)
        val cfOwner = CFBridgingRetain(ownerId)
        try {
            val entries = mutableMapOf<CFStringRef?, CFTypeRef?>(
                kSecClass to kSecClassGenericPassword,
                kSecAttrService to cfService,
                kSecAttrAccount to cfOwner,
                kSecAttrAccessGroup to cfGroup,
                kSecAttrSynchronizable to kCFBooleanTrue,
            )
            entries.putAll(extra)
            val keys = allocArrayOf(*entries.keys.toTypedArray())
            val values = allocArrayOf(*entries.values.toTypedArray())
            val request = CFDictionaryCreate(kCFAllocatorDefault, keys.reinterpret(),
                values.reinterpret(), entries.size.convert(), null, null)
            try { operation(request) } finally { CFBridgingRelease(request) }
        } finally {
            CFBridgingRelease(cfOwner)
            CFBridgingRelease(cfService)
            CFBridgingRelease(cfGroup)
        }
    }

    private fun accessGroup(): String {
        val bundle = NSBundle.mainBundle.bundleIdentifier
            ?: error("MLS history recovery requires a signed Apple app")
        check(bundle.startsWith(BUNDLE_PREFIX)) { "MLS history recovery bundle ID changed" }
        val team = bundle.removePrefix(BUNDLE_PREFIX)
        check(team.length == 10 && team.all { it in 'A'..'Z' || it in '0'..'9' }) {
            "MLS history recovery requires a signed Apple team ID"
        }
        return "$team.$ACCESS_GROUP_SUFFIX"
    }

    private companion object {
        const val BUNDLE_PREFIX = "com.metoly.metochat.MetoChat"
        const val ACCESS_GROUP_SUFFIX = "com.metoly.metochat.history"
        const val SERVICE = "com.metoly.metochat.mls.history.v1"
    }
}
