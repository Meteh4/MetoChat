@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.feature.chat.impl.ui.model.ChatPeerUi
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class ChatEncryptionReadinessTest {
    private val direct = ChatPeerUi(title = "Jane", handle = "@jane", avatarUrl = null)
    private val group = direct.copy(isGroup = true)

    @Test
    fun directAndGroupComposerNeedAnActiveCipher() {
        for (peer in listOf(direct, group)) {
            val firstContact = ChatUiState(peer = peer, isNativeMls = true, isEncrypted = true)
            assertFalse(firstContact.isEncryptionUnavailableForSend(), "active MLS is send-ready")
            assertTrue(firstContact.copy(isEncrypted = false).isEncryptionUnavailableForSend(),
                "a server-only birth must not clear the draft before native MLS is active")
        }
    }

    @Test
    fun unknownOrUnavailableCipherNeverAppearsReadyToTheComposer() {
        assertTrue(ChatUiState(peer = direct).isEncryptionUnavailableForSend())
        assertTrue(ChatUiState(peer = group, isNativeMls = true).isEncryptionUnavailableForSend())
    }

    @Test
    fun deviceReviewIsOnlyOfferedAfterAnOnlineMlsChatLoadsWithoutAnActiveCipher() {
        for (peer in listOf(direct, group)) {
            val waiting = ChatUiState(peer = peer, isNativeMls = true, isEncrypted = false,
                isLoading = false)
            assertTrue(waiting.shouldOfferLostDeviceReview())
            assertFalse(waiting.copy(isEncrypted = true).shouldOfferLostDeviceReview())
            assertFalse(waiting.copy(isOffline = true).shouldOfferLostDeviceReview())
            assertFalse(waiting.copy(isUnavailable = true).shouldOfferLostDeviceReview())
            assertFalse(waiting.copy(isLoading = true).shouldOfferLostDeviceReview())
            assertFalse(waiting.copy(isNativeMls = false).shouldOfferLostDeviceReview())
            assertFalse(waiting.copy(peer = null).shouldOfferLostDeviceReview())
        }
    }
}
