@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.media

/**
 * Client-side routing prefix for the private, ciphertext-only MLS Storage bucket. The prefix is
 * NOT part of the object name in that bucket. Legacy `chat-media` paths start with a conversation
 * UUID instead; neither path can be silently reinterpreted as the other after a routing failure.
 *
 * Paths disclose the conversation, sender and client IDs to Storage, but not the filename supplied
 * by a user or its type: the last component is a generated index with a fixed `.bin` suffix.
 * The key is never part of this path.
 */
public object MlsMediaPath {
    public const val PREFIX: String = "mls/"

    private val uuid = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    // Every object is named only by its generated index. The real type/extension stays inside MLS.
    private val fileName = Regex("[0-9]{1,2}\\.bin")

    public fun folder(conversationId: String, senderId: String, clientId: String): String {
        require(uuid.matches(conversationId) && uuid.matches(senderId) && uuid.matches(clientId))
        return "$PREFIX$conversationId/$senderId/$clientId"
    }

    /** Refuse traversal, aliases, extra folders and paths from another MLS conversation/sender. */
    public fun isForMessage(path: String, conversationId: String, senderId: String, clientId: String): Boolean =
        uuid.matches(conversationId) && uuid.matches(senderId) && uuid.matches(clientId) &&
            path.startsWith("$PREFIX$conversationId/$senderId/$clientId/") &&
            fileName.matches(path.substringAfterLast('/')) &&
            path.length == PREFIX.length + 3 * 36 + 3 + path.substringAfterLast('/').length

    /** Routes only an exact MLS path; a malformed path must not fall back to `chat-media`. */
    public fun objectNameOrNull(path: String): String? {
        if (!path.startsWith(PREFIX)) return null
        val parts = path.removePrefix(PREFIX).split('/')
        if (parts.size != 4 || !uuid.matches(parts[0]) || !uuid.matches(parts[1]) ||
            !uuid.matches(parts[2]) || !fileName.matches(parts[3])) return null
        return parts.joinToString("/")
    }
}
