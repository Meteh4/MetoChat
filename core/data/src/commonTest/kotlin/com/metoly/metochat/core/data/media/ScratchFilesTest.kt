@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * P01-020: where plaintext scratch lives, and what deletes it.
 *
 * No fake file system: the policy is a decision over names, paths and timestamps, so the tests are the same decisions the repository makes.
 */
class ScratchFilesTest {

    @Test
    fun aWorkDirectoryIsBoundToItsOwner() {
        val first = ScratchFiles.directoryFor(ROOT, "user-a", "client-1")
        val second = ScratchFiles.directoryFor(ROOT, "user-b", "client-1")

        assertNotEquals(first, second, "the same client id under another owner must not share a directory")
        assertTrue(first.startsWith(ScratchFiles.ownerDirectory(ROOT, "user-a")))
        assertFalse(first.startsWith(ScratchFiles.ownerDirectory(ROOT, "user-b")))
    }

    @Test
    fun anOwnerIdCannotClimbOutOfTheScratchRoot() {
        val hostile = ScratchFiles.directoryFor(ROOT, "../../files/media", "client-1")

        assertTrue(hostile.startsWith("$ROOT/"), "the directory must stay under the scratch root: $hostile")
        assertFalse(hostile.removePrefix("$ROOT/").contains(".."), hostile)
        assertEquals(1, hostile.removePrefix("$ROOT/").count { it == '/' }, "exactly the owner/client split")
    }

    @Test
    fun twoOwnerIdsThatSanitiseAlikeStillGetDifferentDirectories() {
        // Both would become "a_b" if the readable part were the whole story.
        assertNotEquals(ScratchFiles.segment("a/b"), ScratchFiles.segment("a_b"))
    }

    @Test
    fun anEmptyOwnerIdStillProducesAUsableSegment() {
        val segment = ScratchFiles.segment("")

        assertTrue(segment.isNotBlank())
        assertFalse(segment.contains('/'))
    }

    @Test
    fun aVeryLongOwnerIdStaysWithinADirectoryName() {
        val long = "u".repeat(4_000)
        val segment = ScratchFiles.segment(long)

        assertTrue(segment.length <= 41, "segment was ${segment.length} characters")
        assertNotEquals(segment, ScratchFiles.segment(long + "x"), "the fingerprint must cover the whole id")
    }

    @Test
    fun aDeliveredMessageDeletesItsScratch() {
        assertEquals(ScratchDisposition.Delete, ScratchFiles.decide(ScratchOutcome.HandedOver))
    }

    @Test
    fun aCancelledMessageDeletesItsScratch() {
        assertEquals(ScratchDisposition.Delete, ScratchFiles.decide(ScratchOutcome.Cancelled))
    }

    @Test
    fun aFailureARetryCannotFixDeletesItsScratch() {
        assertEquals(ScratchDisposition.Delete, ScratchFiles.decide(ScratchOutcome.Failed(retryable = false)))
    }

    @Test
    fun aRetryableFailureKeepsItsScratchForTheRetry() {
        assertEquals(ScratchDisposition.KeepForRetry, ScratchFiles.decide(ScratchOutcome.Failed(retryable = true)))
    }

    @Test
    fun aDirectoryOlderThanTheWindowThatNoDeliveryClaimsIsStale() {
        val entries = listOf(LocalFileEntry("$OWNER/client-1/photo.jpg", NOW - RETENTION - 1))

        assertEquals(listOf("$OWNER/client-1"), ScratchFiles.staleDirectories(OWNER, entries, emptySet(), NOW))
    }

    @Test
    fun aDirectoryInsideTheWindowIsLeftAlone() {
        val entries = listOf(LocalFileEntry("$OWNER/client-1/photo.jpg", NOW - RETENTION + 1))

        assertTrue(ScratchFiles.staleDirectories(OWNER, entries, emptySet(), NOW).isEmpty())
    }

    @Test
    fun aDirectoryALiveDeliveryClaimsIsNeverStaleHoweverOld() {
        val name = ScratchFiles.segment("client-1")
        val entries = listOf(LocalFileEntry("$OWNER/$name/photo.jpg", 0))

        assertTrue(ScratchFiles.staleDirectories(OWNER, entries, setOf("client-1"), NOW).isEmpty())
    }

    @Test
    fun aDirectoryIsAsFreshAsItsNewestFile() {
        // An old leftover next to a file that is still being written is not rubbish.
        val entries = listOf(
            LocalFileEntry("$OWNER/client-1/first.jpg", NOW - RETENTION - 1),
            LocalFileEntry("$OWNER/client-1/second.jpg", NOW - 1),
        )

        assertTrue(ScratchFiles.staleDirectories(OWNER, entries, emptySet(), NOW).isEmpty())
    }

    @Test
    fun aFileDirectlyUnderTheOwnerDirectoryBelongsToNoMessageAndIsNotSweptAsOne() {
        val entries = listOf(LocalFileEntry("$OWNER/stray.bin", 0))

        assertTrue(ScratchFiles.staleDirectories(OWNER, entries, emptySet(), NOW).isEmpty())
    }

    @Test
    fun theSweepMatchesIdsThroughTheSameSegmentTheWriterUsed() {
        val path = ScratchFiles.directoryFor(ROOT, "owner", "client-1")
        val entries = listOf(LocalFileEntry("$path/photo.jpg", 0))

        assertTrue(ScratchFiles.staleDirectories(OWNER, entries, setOf("client-1"), NOW).isEmpty())
        assertEquals(listOf(path), ScratchFiles.staleDirectories(OWNER, entries, setOf("client-2"), NOW))
    }

    private companion object {
        const val ROOT = "files/outbox"

        /** The owner root as the writer names it, segment and fingerprint included — a fixture that spells it by hand tests nothing. */
        val OWNER = ScratchFiles.ownerDirectory(ROOT, "owner")
        const val RETENTION = ScratchFiles.DEFAULT_RETENTION_MILLIS
        const val NOW = 1_700_000_000_000L
    }
}
