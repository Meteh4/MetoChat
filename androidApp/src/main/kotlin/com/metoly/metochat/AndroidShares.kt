@file:Suppress("DEPRECATION")

package com.metoly.metochat

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import com.metoly.metochat.core.model.media.LocalFile
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Never retain a sender's transient URI grant: stage files in private cache before opening the chooser. */
internal data class AndroidShareResult(val text: String, val files: List<LocalFile>, val rejectedCount: Int)

internal suspend fun ComponentActivity.readAndroidShare(intent: Intent): AndroidShareResult =
    withContext(Dispatchers.IO) {
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
        val subject = intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString().orEmpty()
        val composed = listOf(subject.takeUnless { it.isBlank() || text.contains(it) }, text.takeIf { it.isNotBlank() })
            .filterNotNull().joinToString("\n")
        val allUris = buildList<Uri> {
            intent.clipData?.let { clip ->
                for (index in 0 until clip.itemCount.coerceAtMost(10)) clip.getItemAt(index).uri?.let(::add)
            }
            if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
                intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let(::addAll)
            } else intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let(::add)
        }.distinct()
        val uris = allUris.take(10)
        val files = uris.mapNotNull { uri ->
            var target: File? = null
            runCatching {
                // Limit the copy, not just the reported length (providers may omit or lie about size).
                val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }?.substringAfterLast('/')?.substringAfterLast('\\')?.take(180)?.takeUnless { it.isBlank() || it == "." || it == ".." } ?: "shared-file"
                val folder = File(cacheDir, "incoming/${UUID.randomUUID()}").apply { mkdirs() }
                target = File(folder, name)
                val destination = target!!
                val size = contentResolver.openInputStream(uri)?.use { input ->
                    destination.outputStream().use { output ->
                        val buffer = ByteArray(8192)
                        var count: Int
                        var copied = 0L
                        while (input.read(buffer).also { count = it } != -1) {
                            copied += count
                            if (copied > 50L * 1024 * 1024) error("File exceeds sharing limit")
                            output.write(buffer, 0, count)
                        }
                        copied
                    }
                } ?: error("Unreadable attachment")
                if (size == 0L) error("Empty attachment")
                LocalFile(destination.absolutePath, name, size, contentResolver.getType(uri))
            }.onFailure { target?.delete(); target?.parentFile?.delete() }.getOrNull()
        }
        AndroidShareResult(composed, files, allUris.size - files.size)
    }
