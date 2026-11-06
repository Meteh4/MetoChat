@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.composer

/** The one floating action that can sit above the composer, over the message list. */
internal enum class ComposerFloatingAction {
    /** Nothing to reach for right now. */
    None,

    /** Jump to the latest message (the round scroll-to-bottom glass button). */
    ScrollToBottom,

    /** Put the software keyboard away (the shared `MetoHideKeyboardButton`, iOS). */
    HideKeyboard,
}

/**
 * Which floating action the chat shows above the composer. While the message field holds focus —
 * the keyboard is up — and the platform offers no system dismissal (`softwareKeyboardCanDismiss`,
 * the design system's `keyboard` package, iOS), the hide-keyboard button is the only way to put it
 * away and takes the slot. Otherwise the
 * list has scrolled up and the scroll-to-bottom button shows. The two never share the slot: with
 * the keyboard up, hiding it is what the user came for (and hiding it brings the scroll button
 * back if the list is away from its end).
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
