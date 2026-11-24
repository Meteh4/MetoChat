@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Wire kinds 5 and 6 are the ADR 0078 §2 fork-recovery Commit results that Rust encodes with
 * `FORK_READD_KIND` / `FORK_REBOOT_KIND` in `encode_group_result`. The codec must decode them to
 * [MlsNativeGroupLifecycle.Kind.ForkReadded] / [MlsNativeGroupLifecycle.Kind.ForkRebooted] rather
 * than reject the frame as an unknown kind — a silent `null` here would make a staged fork recovery
 * look like a native parse failure on the only path that can complete it.
 *
 * Both kinds carry an empty `senderBinding` (unlike `Joined`) and may carry selected KeyPackages
 * (unlike `Joined`); `committedLeafSet` stays mandatory so the same non-empty rule as every other
 * kind still holds.
 */
class MlsNativeLifecycleCodecForkReaddTest {

    @Test
    fun decodesForkReaddedKindFive() {
        val lifecycle = MlsNativeLifecycleCodec.parseGroupLifecycle(
            groupLifecycleWire(
                kind = 5,
                senderBinding = ByteArray(0),
                selectedKeyPackages = listOf(byteArrayOf(9, 9, 9)),
            ),
        )
        assertNotNull(lifecycle)
        assertEquals(MlsNativeGroupLifecycle.Kind.ForkReadded, lifecycle.kind)
        assertEquals(7L, lifecycle.epoch)
        assertEquals("op-readd", lifecycle.operationId)
        assertEquals(1, lifecycle.welcomes.size)
        assertEquals(1, lifecycle.selectedKeyPackages.size)
        lifecycle.clear()
    }

    @Test
    fun decodesForkRebootedKindSix() {
        val lifecycle = MlsNativeLifecycleCodec.parseGroupLifecycle(
            groupLifecycleWire(
                kind = 6,
                senderBinding = ByteArray(0),
                selectedKeyPackages = listOf(byteArrayOf(7, 7)),
            ),
        )
        assertNotNull(lifecycle)
        assertEquals(MlsNativeGroupLifecycle.Kind.ForkRebooted, lifecycle.kind)
        assertEquals("op-reboot", lifecycle.operationId)
        assertEquals(1, lifecycle.welcomes.size)
        lifecycle.clear()
    }

    @Test
    fun rejectsUnknownKindSeven() {
        assertNull(
            MlsNativeLifecycleCodec.parseGroupLifecycle(
                groupLifecycleWire(kind = 7, senderBinding = ByteArray(0), selectedKeyPackages = emptyList()),
            ),
        )
    }

    @Test
    fun rejectsForkFrameWithEmptyCommittedLeafSet() {
        assertNull(
            MlsNativeLifecycleCodec.parseGroupLifecycle(
                groupLifecycleWire(
                    kind = 5,
                    senderBinding = ByteArray(0),
                    selectedKeyPackages = listOf(byteArrayOf(1)),
                    committedLeafSet = ByteArray(0),
                ),
            ),
        )
    }

    @Test
    fun rejectsForkFrameThatClaimsJoinedSenderBindingPresence() {
        // Fork kinds always encode an empty senderBinding; a non-empty one is a mis-tagged frame.
        assertNull(
            MlsNativeLifecycleCodec.parseGroupLifecycle(
                groupLifecycleWire(
                    kind = 5,
                    senderBinding = byteArrayOf(1, 2, 3),
                    selectedKeyPackages = listOf(byteArrayOf(1)),
                ),
            ),
        )
    }

    private fun groupLifecycleWire(
        kind: Int,
        senderBinding: ByteArray,
        selectedKeyPackages: List<ByteArray>,
        committedLeafSet: ByteArray = byteArrayOf(1),
        epoch: Long = 7L,
        operationId: String = if (kind == 6) "op-reboot" else "op-readd",
    ): ByteArray {
        val output = ArrayList<Byte>(64)
        fun byte(value: Int) {
            output += value.toByte()
        }
        fun int(value: Int) {
            byte(value ushr 24)
            byte(value ushr 16)
            byte(value ushr 8)
            byte(value)
        }
        fun long(value: Long) {
            repeat(8) { shift -> byte((value ushr (56 - shift * 8)).toInt()) }
        }
        fun frame(value: ByteArray) {
            int(value.size)
            value.forEach { output += it }
        }
        byte(2)
        byte(kind)
        long(epoch)
        frame(operationId.encodeToByteArray())
        frame(byteArrayOf(10, 10, 10))
        frame(ByteArray(32))
        int(1)
        frame(byteArrayOf(42))
        frame(senderBinding)
        int(selectedKeyPackages.size)
        selectedKeyPackages.forEach { frame(it) }
        frame(committedLeafSet)
        return ByteArray(output.size) { output[it] }
    }
}
