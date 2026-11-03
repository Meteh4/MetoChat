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
    fun directAndGroupComposerNeedOnlyAnActiveCipherNotAnyComparedDeviceCode() {
        for (peer in listOf(direct, group)) {
            val firstContact = ChatUiState(peer = peer, isNativeMls = true, isEncrypted = true,
                security = ChatSecurityUi("old legacy code"))
            assertFalse(firstContact.isEncryptionUnavailableForSend(),
                "neither MLS nor legacy manual comparison is a UI send prerequisite")
            assertTrue(firstContact.copy(isEncrypted = false).isEncryptionUnavailableForSend(),
                "a server-only birth must not clear the draft before native MLS is active")
        }
    }

    @Test
    fun unknownOrUnavailableCipherNeverAppearsReadyToTheComposer() {
        assertTrue(ChatUiState(peer = direct).isEncryptionUnavailableForSend())
        assertTrue(ChatUiState(peer = group, isNativeMls = true).isEncryptionUnavailableForSend())
    }
}
