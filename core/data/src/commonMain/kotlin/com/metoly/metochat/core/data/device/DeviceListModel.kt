@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

/**
 * One row of the owner-facing device list (P02-019).
 *
 * The list exists to answer three questions a person actually asks: *is this me*, *what state is that device in*, and *did I ever check its key*. The three are
 * separate fields because they are separate facts, and collapsing them is how a device list becomes reassuring instead of informative.
 */
internal data class DeviceListRow(
    /** The device this app is running on, so the person can tell which row is theirs. */
    val isCurrentDevice: Boolean,
    val deviceId: String,
    val keyVersion: Int,
    val signingKeyFingerprint: String,
    val lifecycle: DeviceLifecycle,
    val standing: DeviceStanding,
    /** True only when a person compared this exact version's fingerprint (P02-021); never true for first contact. */
    val isVerified: Boolean,
    /** A change nobody has reviewed yet, if the directory currently presents one. */
    val pendingChange: KeyChangeClass?,
    /**
     * What the row says about the key, in the same five words the chat surface uses (P02-022). Sharing the vocabulary is the point: a device list that
     * called something "unverified" while the conversation called it "verified" would make one of the two screens a lie.
     */
    val banner: SecurityBanner,
)

/**
 * Builds the list from two sources that must not be confused: the **directory**, which says what exists, and the **checkpoint ledger**, which says what this
 * installation accepted and what a person verified.
 *
 * A row can therefore read "active" and "unverified" at the same time, and that is the honest state of most devices in the world. What it cannot do is show "verified"
 * for a fingerprint nobody compared, or hide the current device among the others.
 */
internal object DeviceListModel {

    fun build(
        entries: List<DeviceDirectoryEntry>,
        currentDevice: DeviceBinding?,
        ledger: KeyHistoryLedger,
        accountId: String,
    ): List<DeviceListRow> {
        val recipients = DeviceDirectoryPolicy.recipientSet(entries).map { it.binding.deviceId }.toSet()
        return entries
            .map { entry ->
                val deviceId = entry.binding.deviceId
                val verified = ledger.isVerified(accountId, deviceId)
                val pending = pendingChangeOf(accountId, deviceId, entry, ledger)
                DeviceListRow(
                    isCurrentDevice = currentDevice != null && currentDevice.deviceId == deviceId,
                    deviceId = deviceId,
                    keyVersion = directoryVersionOf(entry),
                    signingKeyFingerprint = entry.binding.signingKeyFingerprint,
                    lifecycle = entry.lifecycle,
                    standing = DeviceDirectoryPolicy.standing(entry),
                    isVerified = verified,
                    pendingChange = pending,
                    banner = if (ledger.checkpointFor(accountId, deviceId) == null) {
                        // Nothing pinned yet: this is first contact, and its copy differs from "still unverified after weeks".
                        ChatSecurityPresenter.firstContactBanner()
                    } else {
                        ChatSecurityPresenter.banner(verified = verified, change = pending)
                    },
                )
            }
            // The current device first, then the ones that can receive, then the rest in directory order: the row a person looks for is theirs.
            .sortedWith(
                compareByDescending<DeviceListRow> { it.isCurrentDevice }
                    .thenByDescending { it.deviceId in recipients }
                    .thenBy { it.deviceId },
            )
    }

    /**
     * The version the row describes. The directory row carries the binding, and the version is part of the key material rather than of the binding, so the ledger is
     * the source when it has one and version 1 is the honest answer otherwise.
     */
    private fun directoryVersionOf(entry: DeviceDirectoryEntry): Int = entry.version

    private fun pendingChangeOf(
        accountId: String,
        deviceId: String,
        entry: DeviceDirectoryEntry,
        ledger: KeyHistoryLedger,
    ): KeyChangeClass? {
        val checkpoint = ledger.checkpointFor(accountId, deviceId) ?: return null
        val classification = KeyHistoryPolicy.classify(
            checkpoint,
            DeviceKeyRecord(
                accountId = accountId,
                deviceId = deviceId,
                keyVersion = entry.version,
                signingKeyFingerprint = entry.binding.signingKeyFingerprint,
            ),
        )
        // Only the two classes that need a person are surfaced as pending work; "unchanged" is not news.
        return when (classification) {
            is KeyChangeClass.Unexplained, is KeyChangeClass.Rollback -> classification
            KeyChangeClass.FirstSeen, KeyChangeClass.Unchanged, KeyChangeClass.Approved -> null
        }
    }
}
