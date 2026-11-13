@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.local

import com.metoly.metochat.core.data.media.LocalFileStore
import com.metoly.metochat.core.data.message.FakeLocalFileStore
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * What leaves the device when the account it belongs to does (P06-017, PROJECT_RULES §8.8).
 *
 * These cases call the wipe directly, with no coroutine scheduling in between: the promise is about directories on disk, and a test that can
 * only observe it through a collector measures the collector too.
 */
class AccountFilesTest {

    @Test
    fun wipingRemovesEveryDirectoryOfTheAccountIncludingTheDecryptedCache() = runTest {
        val files = FakeLocalFileStore()
        files.write(files.outboxRoot(), "message.txt", BYTES)
        files.write(files.stickerLibraryDirectory(), "pack.png", BYTES)
        files.write(files.mediaDirectory(), "voice.m4a", BYTES)
        files.write(files.exportsDirectory(), "export.zip", BYTES)
        // What an image loader leaves behind after drawing a sealed photo: the plaintext, in a cache no record names.
        files.write(files.downloadsDirectory(), "sealed-photo.png", BYTES)
        assertTrue(files.files.size == 5, "the fixture has to put a file in every directory; it put ${files.files.keys}")

        wipeAccountFiles(files)

        assertTrue(files.files.isEmpty(), "nothing of the account may remain; these survived: ${files.files.keys}")
    }

    @Test
    fun aDirectoryThatCannotBeDeletedDoesNotSaveTheOthers() = runTest {
        // The outbox refusing to go — a file held open, a permission gone — must not leave the plaintext of protected photos behind. Each
        // directory is attempted on its own for exactly this reason.
        val backing = FakeLocalFileStore()
        backing.write(backing.outboxRoot(), "message.txt", BYTES)
        backing.write(backing.downloadsDirectory(), "sealed-photo.png", BYTES)
        val stubborn = object : LocalFileStore by backing {
            override suspend fun delete(path: String) {
                if (path.startsWith(backing.outboxRoot())) throw IllegalStateException("in use")
                backing.delete(path)
            }
        }

        wipeAccountFiles(stubborn)

        assertTrue(
            backing.files.keys.none { it.startsWith(backing.downloadsDirectory()) },
            "the cache is deleted even when the outbox is not; these survived: ${backing.files.keys}",
        )
        assertTrue(
            backing.files.keys.any { it.startsWith(backing.outboxRoot()) },
            "the fixture must actually keep the outbox, or this case proves nothing",
        )
    }

    private companion object {
        val BYTES = ByteArray(4) { it.toByte() }
    }
}
