@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.device.DeviceSecurityCenter
import com.metoly.metochat.core.domain.device.DeviceSecurityNotice
import com.metoly.metochat.core.domain.device.DeviceSecurityRow
import com.metoly.metochat.core.domain.device.DeviceSecuritySnapshot

/**
 * The one place a screen asks "what are my devices, and is anything waiting for me" (P02-019/022/023).
 *
 * It composes the three models written for these boxes — the directory read, the checkpoint ledger and the notice queue — and returns **one** snapshot. The reason it is
 * one class rather than three calls from the view model is ordering: the ledger must observe a directory answer before the notices can be computed from it, and a caller
 * that ran those in the wrong order would see a notice-free list for a device whose key just changed.
 */
internal class DefaultDeviceSecurityCenter(
    private val source: MlsDeviceDirectorySource,
    private val repository: KeyHistoryRepository,
    private val currentDeviceId: () -> String?,
    private val accountId: () -> String?,
) : DeviceSecurityCenter {

    private val notices = KeyChangeNoticeQueue(repository.ledger)

    override suspend fun load(): DeviceSecuritySnapshot {
        val account = accountId()
        val directory = source.loadDirectory()
        val entries = when (directory) {
            is AppResult.Success -> directory.data
            is AppResult.Failure -> return DeviceSecuritySnapshot(
                rows = emptyList(),
                notices = notices.pending().map(::toNotice),
                failureMessage = directory.error,
            )
        }

        // Observation happens here, in directory order, before any notice is read: the queue's answer must reflect this read, not the previous one.
        if (account != null) {
            entries.forEach { entry ->
                notices.observe(
                    DeviceKeyRecord(
                        accountId = account,
                        deviceId = entry.binding.deviceId,
                        keyVersion = entry.version,
                        signingKeyFingerprint = entry.binding.signingKeyFingerprint,
                    ),
                )
            }
        }

        val current = currentDeviceId()
        val rows = if (account == null) {
            // No signed-in account: the directory can still be listed, but nothing can be classified — and an unclassified row must not claim more than "first contact".
            entries.map { entry ->
                DeviceSecurityRow(
                    deviceId = entry.binding.deviceId,
                    isCurrentDevice = current == entry.binding.deviceId,
                    keyVersion = entry.version,
                    signingKeyFingerprint = entry.binding.signingKeyFingerprint,
                    assuranceLabelKey = ChatSecurityPresenter.firstContactBanner().labelKey,
                    maySendSensitive = true,
                    canReceive = entry.lifecycle == DeviceLifecycle.Active,
                    lifecycleLabel = entry.lifecycle.name,
                    isVerified = false,
                )
            }
        } else {
            DeviceListModel.build(
                entries = entries,
                currentDevice = current?.let { id ->
                    entries.firstOrNull { it.binding.deviceId == id }?.binding
                },
                ledger = repository.ledger,
                accountId = account,
            ).map { listRow ->
                DeviceSecurityRow(
                    deviceId = listRow.deviceId,
                    isCurrentDevice = listRow.isCurrentDevice,
                    keyVersion = listRow.keyVersion,
                    signingKeyFingerprint = listRow.signingKeyFingerprint,
                    assuranceLabelKey = listRow.banner.labelKey,
                    maySendSensitive = listRow.banner.maySendSensitive,
                    canReceive = listRow.standing == DeviceStanding.Active,
                    lifecycleLabel = listRow.lifecycle.name,
                    isVerified = listRow.isVerified,
                )
            }
        }

        return DeviceSecuritySnapshot(rows = rows, notices = notices.pending().map(::toNotice))
    }

    override suspend fun approve(deviceId: String, keyVersion: Int, signingKeyFingerprint: String): Boolean =
        notices.approve(
            accountId = accountId() ?: return false,
            deviceId = deviceId,
            version = keyVersion,
            reviewedFingerprint = signingKeyFingerprint,
        ).also { approved -> if (approved) notices.observe(recordFor(deviceId, keyVersion, signingKeyFingerprint)) }

    override suspend fun refuse(deviceId: String): Boolean = notices.refuse(accountId() ?: return false, deviceId)

    private fun recordFor(deviceId: String, keyVersion: Int, fingerprint: String) = DeviceKeyRecord(
        accountId = accountId() ?: "",
        deviceId = deviceId,
        keyVersion = keyVersion,
        signingKeyFingerprint = fingerprint,
    )

    private fun toNotice(notice: KeyChangeNotice) = DeviceSecurityNotice(
        deviceId = notice.deviceId,
        keyVersion = notice.presentedVersion,
        signingKeyFingerprint = notice.presentedFingerprint,
        isAlarm = notice.isAlarm,
    )
}
