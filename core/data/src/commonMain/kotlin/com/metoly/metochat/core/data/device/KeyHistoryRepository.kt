@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

/**
 * Where the encoded history lives (P02-021).
 *
 * A one-method port on purpose: the interesting decisions are in the ledger and the codec, and a storage abstraction that also knew about devices would invite the
 * verification to be reconstructed from whatever happened to be persisted. A synchronous, string-in/string-out store is enough for a preferences key, a file or a
 * single Room row, and it keeps the failure mode in one place — [read] returning garbage, which the codec already refuses.
 */
internal interface KeyHistoryStorage {
    fun read(): String?
    fun write(text: String)
}

/**
 * Loads, persists and keeps the key history consistent with storage (P02-021).
 *
 * The rule it enforces is narrow and worth stating: **only accepted checkpoints are written.** An unreviewed change is a question for a person, and writing it would
 * make the next launch start from a key nobody approved — which is exactly the silent switch the ledger exists to prevent.
 */
internal class KeyHistoryRepository(
    private val storage: KeyHistoryStorage,
    val ledger: KeyHistoryLedger = KeyHistoryLedger(),
) {

    /** Restores what was previously accepted. Safe to call more than once; later loads do not undo a newer in-session acceptance. */
    fun load() {
        val stored = KeyHistoryCodec.decode(storage.read())
        stored.values.forEach { checkpoint ->
            val existing = ledger.checkpointFor(checkpoint.accountId, checkpoint.deviceId)
            // A store older than this session must not roll the checkpoint back; the ledger's ordering rule applies to restores too.
            if (existing == null || checkpoint.keyVersion > existing.keyVersion) ledger.restore(checkpoint)
        }
    }

    fun checkpointFor(accountId: String, deviceId: String): KeyHistoryCheckpoint? = ledger.checkpointFor(accountId, deviceId)

    fun isVerified(accountId: String, deviceId: String): Boolean = ledger.isVerified(accountId, deviceId)

    fun hasUnapprovedChange(record: DeviceKeyRecord): Boolean = ledger.hasUnapprovedChange(record)

    fun observe(record: DeviceKeyRecord): KeyHistoryDecision {
        val decision = ledger.observe(record)
        persistIfAccepted()
        return decision
    }

    fun approve(accountId: String, deviceId: String, keyVersion: Int, signingKeyFingerprint: String): KeyHistoryCheckpoint {
        val checkpoint = ledger.approve(accountId, deviceId, keyVersion, signingKeyFingerprint)
        persistIfAccepted()
        return checkpoint
    }

    private fun persistIfAccepted() {
        val encoded = KeyHistoryCodec.encode(ledger.accepted.value)
        if (encoded != storage.read()) storage.write(encoded)
    }
}
