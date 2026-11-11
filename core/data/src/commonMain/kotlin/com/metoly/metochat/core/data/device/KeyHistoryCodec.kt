@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

/**
 * Turns checkpoints into a single string and back (P02-021's groundwork).
 *
 * The ledger's rules only matter if they survive a restart, and the first thing that has to exist for that is a representation with a *fail-closed* decoder: a
 * checkpoint read back wrong is worse than no checkpoint at all, because it can read as verified. So every malformed line drops **that device** and nothing is
 * repaired by guessing — the device falls back to first contact, which is louder than a silently mangled approval.
 *
 * Format is line-per-device, `|`-separated, with an explicit schema tag so a future change is a refusal rather than a misinterpretation.
 */
internal object KeyHistoryCodec {

    private const val SCHEMA = "kh1"
    private const val SEPARATOR = "|"
    private const val APPROVAL_SEPARATOR = ","
    private const val APPROVAL_BINDING = ":"

    fun encode(checkpoints: Map<String, KeyHistoryCheckpoint>): String =
        checkpoints.values
            .sortedWith(compareBy({ it.accountId }, { it.deviceId }))
            .joinToString("\n") { checkpoint ->
                listOf(
                    SCHEMA,
                    checkpoint.accountId,
                    checkpoint.deviceId,
                    checkpoint.keyVersion.toString(),
                    checkpoint.signingKeyFingerprint,
                    checkpoint.approved.entries
                        .sortedBy { it.key }
                        .joinToString(APPROVAL_SEPARATOR) { "${it.key}$APPROVAL_BINDING${it.value}" },
                ).joinToString(SEPARATOR)
            }

    fun decode(text: String?): Map<String, KeyHistoryCheckpoint> {
        if (text.isNullOrBlank()) return emptyMap()
        val decoded = mutableMapOf<String, KeyHistoryCheckpoint>()
        for (line in text.split("\n")) {
            if (line.isBlank()) continue
            val checkpoint = decodeLine(line) ?: continue
            decoded[KeyHistoryLedger.key(checkpoint.accountId, checkpoint.deviceId)] = checkpoint
        }
        return decoded
    }

    private fun decodeLine(line: String): KeyHistoryCheckpoint? {
        val parts = line.split(SEPARATOR)
        if (parts.size != 6) return null
        if (parts[0] != SCHEMA) return null
        val accountId = parts[1].takeIf { it.isNotBlank() } ?: return null
        val deviceId = parts[2].takeIf { it.isNotBlank() } ?: return null
        val version = parts[3].toIntOrNull()?.takeIf { it > 0 } ?: return null
        val fingerprint = parts[4].takeIf { it.isNotBlank() } ?: return null
        val approved = decodeApprovals(parts[5]) ?: return null
        return KeyHistoryCheckpoint(
            accountId = accountId,
            deviceId = deviceId,
            keyVersion = version,
            signingKeyFingerprint = fingerprint,
            approved = approved,
        )
    }

    /**
     * An approval that cannot be read exactly is dropped rather than approximated: a checkpoint whose approval list was partially understood could claim verification
     * for a key nobody compared.
     */
    private fun decodeApprovals(encoded: String): Map<Int, String>? {
        if (encoded.isEmpty()) return emptyMap()
        val approved = mutableMapOf<Int, String>()
        for (entry in encoded.split(APPROVAL_SEPARATOR)) {
            val boundary = entry.indexOf(APPROVAL_BINDING)
            if (boundary <= 0) return null
            val version = entry.substring(0, boundary).toIntOrNull()?.takeIf { it > 0 } ?: return null
            val fingerprint = entry.substring(boundary + 1).takeIf { it.isNotBlank() } ?: return null
            if (approved.put(version, fingerprint) != null) return null
        }
        return approved
    }
}
