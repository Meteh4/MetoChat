@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.feature.chat.impl.ui.model.ChatPeerUi
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class ChatVerificationPolicyTest {
    private val direct = ChatPeerUi(title = "Jane", handle = "@jane", avatarUrl = null)
    private val group = direct.copy(isGroup = true)

    @Test
    fun mlsDirectAndGroupKeepTheDraftUntilTheirOwnDeviceReceiptsAreComplete() {
        for (peer in listOf(direct, group)) {
            val unverified = ChatUiState(peer = peer, isNativeMls = true, isEncrypted = true,
                security = ChatSecurityUi("legacy safety number", isVerified = true))
            assertTrue(unverified.needsPeerVerification(), "legacy approval cannot verify MLS")
            assertFalse(unverified.copy(isMlsVerified = true).needsPeerVerification())
            assertTrue(unverified.copy(isMlsVerified = true, isEncrypted = false).needsPeerVerification(),
                "no active local cipher means no send even after an earlier comparison")
        }
    }

    @Test
    fun legacyDirectStillUsesItsOwnSafetyNumberAndDoesNotApplyItToGroups() {
        val unverified = ChatUiState(peer = direct, isEncrypted = true,
            security = ChatSecurityUi("legacy safety number"))
        assertTrue(unverified.needsPeerVerification())
        assertFalse(unverified.copy(security = unverified.security?.copy(isVerified = true))
            .needsPeerVerification())
        assertFalse(unverified.copy(peer = group).needsPeerVerification())
    }
}
