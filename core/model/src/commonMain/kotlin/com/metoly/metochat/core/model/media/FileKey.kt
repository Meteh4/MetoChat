@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.media

import kotlinx.serialization.Serializable

/**
 * The key of one sealed media file (ADR 0048 §2.6).
 *
 * A photo, a video or a document is sealed chunk by chunk under a random 256-bit key and uploaded
 * as ciphertext; this is what travels **inside the encrypted message content**, so the recipient —
 * and nobody else, including the server — can open the file. It is the reason [MediaSource.Remote]
 * can name a stored object that Storage itself cannot read.
 *
 * @property key Base64url 32-byte AES-256 key.
 * @property noncePrefix Base64url 8-byte random prefix of every chunk nonce; the remaining 4 bytes
 *   are the chunk index, which is also the chunk's associated data.
 * @property chunkSizeBytes plaintext bytes per chunk.
 */
@Serializable
public data class FileKey(
    val key: String,
    val noncePrefix: String,
    val chunkSizeBytes: Int,
)
