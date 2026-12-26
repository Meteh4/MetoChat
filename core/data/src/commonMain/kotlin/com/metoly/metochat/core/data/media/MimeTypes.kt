@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

/** File type helpers for uploads. The server takes the stored type from Storage, not from us. */
internal object MimeTypes {

    const val JPEG: String = "image/jpeg"
    const val PNG: String = "image/png"
    const val GIF: String = "image/gif"
    const val OCTET_STREAM: String = "application/octet-stream"

    private val byExtension = mapOf(
        "jpg" to JPEG, "jpeg" to JPEG, "png" to PNG, "gif" to GIF, "webp" to "image/webp",
        "heic" to "image/heic", "heif" to "image/heif", "bmp" to "image/bmp",
        "mp4" to "video/mp4", "m4v" to "video/x-m4v", "mov" to "video/quicktime", "webm" to "video/webm",
        "3gp" to "video/3gpp", "mkv" to "video/x-matroska",
        "m4a" to "audio/mp4", "aac" to "audio/aac", "mp3" to "audio/mpeg", "wav" to "audio/wav",
        "ogg" to "audio/ogg", "oga" to "audio/ogg", "opus" to "audio/opus", "flac" to "audio/flac",
        "amr" to "audio/amr", "aif" to "audio/aiff", "aiff" to "audio/aiff",
        "pdf" to "application/pdf", "zip" to "application/zip", "txt" to "text/plain", "csv" to "text/csv",
        "doc" to "application/msword",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xls" to "application/vnd.ms-excel",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "ppt" to "application/vnd.ms-powerpoint",
        "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "rtf" to "application/rtf", "json" to "application/json",
    )

    /** The reported type when it is usable, otherwise a guess from the file name. */
    fun of(reported: String?, fileName: String): String? =
        reported?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.contains('/') && it != OCTET_STREAM }
            ?: guess(fileName)

    /** The MIME type of [fileName], judged by its extension alone. */
    fun guess(fileName: String): String? = byExtension[extensionOf(fileName)]

    /** Lower case extension of [fileName], or `""`. */
    fun extensionOf(fileName: String): String {
        val name = fileName.substringAfterLast('/')
        val dot = name.lastIndexOf('.')
        return if (dot <= 0 || dot == name.lastIndex) "" else name.substring(dot + 1).lowercase()
    }

    /**
     * A safe extension for a storage object name (letters and digits only), so object paths never
     * contain user input. Falls back to [fallback].
     */
    fun safeExtension(fileName: String, fallback: String): String =
        extensionOf(fileName).takeIf { ext -> ext.length in 1..MAX_EXTENSION_LENGTH && ext.all { it in 'a'..'z' || it in '0'..'9' } }
            ?: fallback

    private const val MAX_EXTENSION_LENGTH = 8
}
