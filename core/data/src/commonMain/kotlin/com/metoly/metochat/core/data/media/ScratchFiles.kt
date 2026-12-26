@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

/**
 * What happened to the work that owned a scratch directory (P01-020).
 *
 * Three outcomes and not "success/failure": a send that the user cancelled and a send the server refused are not the same thing, and neither is a
 * failure a retry can change. The disposition follows from the outcome, so no call site has to invent a policy of its own.
 */
internal sealed interface ScratchOutcome {

    /** The objects are in Storage; the plaintext copy has done its job. */
    data object HandedOver : ScratchOutcome

    /** The job stopped mid-write because the owner left, or the user removed the message. */
    data object Cancelled : ScratchOutcome

    /** @property retryable whether a retry could succeed without the user changing anything. */
    data class Failed(val retryable: Boolean) : ScratchOutcome
}

/** What to do with a scratch directory. Two answers, because there are only two: delete it now, or keep it for a retry that is already bounded. */
internal enum class ScratchDisposition {
    Delete,
    KeepForRetry,
}

/**
 * Naming and lifetime for the plaintext a send needs while it is happening (P01-020, P01-009 row 8).
 *
 * **Owner-bound.** A work directory is `<outboxRoot>/<owner>/<clientId>`, so an account switch cannot inherit a half-written photo from the previous
 * account even if a client id collided, and the directory that a stale sweep has to look at is one owner's. Each segment carries a short fingerprint of
 * the exact identifier next to its readable, sanitised form: two ids that sanitise to the same text (`a/b` and `a_b`) still get different directories, which
 * is the difference between a readable name and a name that silently merges two owners.
 *
 * **Bounded.** [decide] says what happens on each outcome, and [staleDirectories] is the second half of the answer: a retryable failure keeps its scratch
 * so the retry does not retranscode, and the sweep deletes what no delivery has claimed within [DEFAULT_RETENTION_MILLIS]. "Kept for the retry" is not allowed
 * to mean "kept for ever".
 *
 * **Nothing here touches a disk.** Every function is a decision over names, paths and timestamps, so the policy is testable without a device and the
 * repository stays the only thing that deletes.
 */
internal object ScratchFiles {

    /** How long an unclaimed work directory may stay. A week is the same order as the media-cache retention (P06-017), and long enough for a retry the day after. */
    const val DEFAULT_RETENTION_MILLIS: Long = 7L * 24 * 60 * 60 * 1000

    /** Bounds a directory name: the fingerprint carries the identity, so the readable part can be short. */
    private const val MAX_SEGMENT_CHARS = 32

    /** The directory holding every work directory of [ownerId]. */
    fun ownerDirectory(outboxRoot: String, ownerId: String): String = "$outboxRoot/${segment(ownerId)}"

    /** The work directory of one message, bound to the owner that created it. */
    fun directoryFor(outboxRoot: String, ownerId: String, clientId: String): String =
        "${ownerDirectory(outboxRoot, ownerId)}/${segment(clientId)}"

    fun decide(outcome: ScratchOutcome): ScratchDisposition = when (outcome) {
        ScratchOutcome.HandedOver, ScratchOutcome.Cancelled -> ScratchDisposition.Delete
        is ScratchOutcome.Failed -> if (outcome.retryable) ScratchDisposition.KeepForRetry else ScratchDisposition.Delete
    }

    /**
     * Which directories under an owner's scratch root may be deleted now.
     *
     * [keepClientIds] is every id a live delivery still claims: those are never stale, however old they are — a message waiting for the network overnight is
     * not rubbish. Everything else is stale once its **newest** file is older than [retentionMillis], which is what stops a failed send nobody retried and nobody
     * discarded from holding plaintext for ever, without deleting a directory that a slow attempt is still writing into.
     */
    fun staleDirectories(
        ownerDirectory: String,
        entries: List<LocalFileEntry>,
        keepClientIds: Set<String>,
        nowMillis: Long,
        retentionMillis: Long = DEFAULT_RETENTION_MILLIS,
    ): List<String> {
        if (retentionMillis < 0) return emptyList()
        val prefix = ownerDirectory.trimEnd('/') + "/"
        val kept = keepClientIds.mapTo(mutableSetOf()) { segment(it) }
        // A directory is as fresh as its **newest** file: one leftover from an old attempt does not make a directory that is still being written stale.
        val newest = mutableMapOf<String, Long>()
        for (entry in entries) {
            val relative = entry.path.trimEnd('/').removePrefix(prefix)
            val name = relative.substringBefore('/')
            if (name.isEmpty() || relative == name) continue
            val seen = newest[name]
            if (seen == null || entry.modifiedAtMillis > seen) newest[name] = entry.modifiedAtMillis
        }
        return newest
            .filterKeys { it !in kept }
            .filterValues { nowMillis - it >= retentionMillis }
            .keys
            .sorted()
            .map { "$prefix$it" }
    }

    /**
     * A directory-name-safe, collision-resistant form of [raw].
     *
     * The readable part is sanitised to `[A-Za-z0-9_-]` so a name can never contain a separator and escape upwards; the fingerprint is computed over the
     * **original** value, so sanitising cannot merge two owners into one directory.
     */
    fun segment(raw: String): String {
        val readable = buildString(raw.length) {
            for (character in raw) {
                append(if (character.isLetterOrDigit() || character == '-' || character == '_') character else '_')
            }
        }.take(MAX_SEGMENT_CHARS).ifEmpty { "_" }
        return "$readable-${fingerprint(raw)}"
    }

    /** FNV-1a over the UTF-8 bytes: stable across platforms, short, and not a security boundary — the identifiers themselves are the boundary. */
    private fun fingerprint(value: String): String {
        var hash = FNV_OFFSET_BASIS
        for (byte in value.encodeToByteArray()) {
            hash = (hash xor byte.toUByte().toUInt()) * FNV_PRIME
        }
        return hash.toString(16).padStart(8, '0')
    }

    private const val FNV_OFFSET_BASIS: UInt = 0x811C9DC5u
    private const val FNV_PRIME: UInt = 16777619u
}
