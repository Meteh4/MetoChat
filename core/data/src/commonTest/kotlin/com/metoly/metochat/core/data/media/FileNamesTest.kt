@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FileNamesTest {

    private fun safeFileName(name: String) = SafeMediaFileNames.of(name)

    @Test
    fun reportedTypeWinsOverTheExtension() {
        assertEquals("image/png", MimeTypes.of("IMAGE/PNG; charset=binary", "photo.jpg"))
    }

    @Test
    fun typeIsGuessedFromTheExtensionWhenUnknown() {
        assertEquals("application/pdf", MimeTypes.of(null, "Report.PDF"))
        assertEquals("video/quicktime", MimeTypes.of(MimeTypes.OCTET_STREAM, "clip.mov"))
        assertNull(MimeTypes.of(null, "notes"))
    }

    @Test
    fun extensionsAreLowerCaseAndIgnoreHiddenFiles() {
        assertEquals("jpeg", MimeTypes.extensionOf("dir.v2/IMG.JPEG"))
        assertEquals("", MimeTypes.extensionOf(".gitignore"))
        assertEquals("", MimeTypes.extensionOf("trailing."))
    }

    @Test
    fun storageExtensionsNeverContainUserInput() {
        assertEquals("pdf", MimeTypes.safeExtension("cv.pdf", fallback = "bin"))
        assertEquals("bin", MimeTypes.safeExtension("evil.p/../x", fallback = "bin"))
        assertEquals("bin", MimeTypes.safeExtension("name.verylongext", fallback = "bin"))
        assertEquals("bin", MimeTypes.safeExtension("photo.éàü", fallback = "bin"))
    }

    @Test
    fun unsafeCharactersAreReplaced() {
        assertEquals("a_b_c_.pdf", safeFileName("a/b\\c:.pdf"))
        assertEquals("Résumé FINAL.docx", safeFileName("Résumé FINAL.docx"))
    }

    @Test
    fun leadingDotsAndBlankNamesAreFixed() {
        assertEquals("env", safeFileName("..env"))
        assertEquals("file", safeFileName("   "))
    }

    @Test
    fun longNamesKeepTheirExtension() {
        val name = safeFileName("x".repeat(300) + ".pdf")

        assertEquals(120, name.length)
        assertTrue(name.endsWith(".pdf"))
    }
}
