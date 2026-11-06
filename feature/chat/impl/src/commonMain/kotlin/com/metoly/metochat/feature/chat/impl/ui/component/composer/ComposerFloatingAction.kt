@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.composer

/** The one floating action that can sit above the composer, over the message list. */
internal enum class ComposerFloatingAction {
    /** Nothing to reach for right now. */
    None,

    /** Jump to the latest message (the round scroll-to-bottom glass button). */
    ScrollToBottom,

    /** Put the software keyboard away (the round hide-keyboard glass button, iOS). */
    HideKeyboard,
}

/**
 * Which floating action the chat shows above the composer. While the message field holds focus —
 * the keyboard is up — and the platform offers no system dismissal (`hasSystemKeyboardDismissal`,
 * iOS), the hide-keyboard button takes the slot: scrolling the conversation puts the keyboard away
 * by itself (ADR 0061), and the button is the way out for the reader who has not discovered the
 * gesture and for a screen reader, which cannot drag. Otherwise the list has scrolled up and the
 * scroll-to-bottom button shows. The two never share the slot: with the keyboard up, hiding it is
 * what the user came for (and hiding it brings the scroll button back if the list is away from its
 * end).
 */
internal fun composerFloatingAction(
    isFieldFocused: Boolean,
    canHideKeyboard: Boolean,
    isScrolledUp: Boolean,
): ComposerFloatingAction = when {
    isFieldFocused && canHideKeyboard -> ComposerFloatingAction.HideKeyboard
    isScrolledUp -> ComposerFloatingAction.ScrollToBottom
    else -> ComposerFloatingAction.None
}
