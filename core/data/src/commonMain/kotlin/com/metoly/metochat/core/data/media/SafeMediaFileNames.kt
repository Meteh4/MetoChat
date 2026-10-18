@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

/**
 * Names for the copies of message files on this device.
 *
 * A file keeps the name it was sent with: it is what the storage list shows and what an app that
 * opens the file displays. Characters that are illegal on any platform become `_`. A name that is
 * too long is shortened while keeping its extension, because the extension tells an opening app
 * what the file is.
 */
internal object SafeMediaFileNames {

    fun of(fileName: String): String {
        val cleaned = fileName
            .map { if (it in UNSAFE_FILE_NAME_CHARACTERS || it.isISOControl()) '_' else it }
            .joinToString("")
            .trim()
            .trimStart('.')
        if (cleaned.length <= MAX_FILE_NAME_LENGTH) return cleaned.ifEmpty { FALLBACK_FILE_NAME }
        val extension = MimeTypes.extensionOf(cleaned).take(MAX_EXTENSION_KEEP)
        val base = cleaned.take(MAX_FILE_NAME_LENGTH - extension.length - 1)
        return if (extension.isEmpty()) cleaned.take(MAX_FILE_NAME_LENGTH) else "$base.$extension"
    }

    private const val MAX_FILE_NAME_LENGTH = 120
    private const val FALLBACK_FILE_NAME = "file"
    private const val MAX_EXTENSION_KEEP = 10
    private val UNSAFE_FILE_NAME_CHARACTERS = setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')
}
