package com.metoly.metochat.push

import java.security.MessageDigest
import java.util.UUID

/** Owner-scoped, opaque names for decrypted notification thumbnails. No raw ID/key/path is a
 * filename; an old owner's cache can be removed without deleting a newly signed-in owner's PNG
 * while it is being prepared on another coroutine. */
internal object MlsNotificationCacheNames {
    private val current = Regex("mls_([0-9a-f]{16})_[0-9a-f]{64}")
    private val previous = Regex("mls_[0-9a-f]{64}")
    private val hex = "0123456789abcdef".toCharArray()

    fun forDelivery(ownerId: String, conversationId: String, messageId: String, order: Long): String {
        val digest = sha256("$ownerId/$conversationId/$messageId/$order/${UUID.randomUUID()}")
        return ownerPrefix(ownerId) + digest
    }

    fun ownerPrefix(ownerId: String): String = "mls_${sha256("notification-owner:$ownerId").take(16)}_"

    fun isMls(name: String): Boolean = current.matches(name) || previous.matches(name)

    /** Includes our temporary .tmp file, which may still be renamed to .png. */
    fun belongsToOwner(fileName: String, ownerId: String): Boolean {
        val name = when {
            fileName.endsWith(".png") -> fileName.removeSuffix(".png")
            fileName.endsWith(".tmp") -> fileName.removeSuffix(".tmp")
                .substringBeforeLast('.', missingDelimiterValue = "")
            else -> return false
        }
        return name.startsWith(ownerPrefix(ownerId)) && current.matches(name)
    }

    private fun sha256(value: String): String = buildString(64) {
        for (byte in MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))) {
            append(hex[(byte.toInt() ushr 4) and 15])
            append(hex[byte.toInt() and 15])
        }
    }
}
