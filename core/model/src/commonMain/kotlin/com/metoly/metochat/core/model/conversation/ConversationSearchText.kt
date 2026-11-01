package com.metoly.metochat.core.model.conversation

/**
 * The case fold shared by the displayed chat list and its device-side search. A Turkish dotted
 * or dotless capital I must match a plain i on every platform; default lowercase can add a
 * combining dot and produce a different term. This function never sends text to a server.
 */
public fun String.foldConversationSearch(): String = buildString(length) {
    for (char in this@foldConversationSearch) {
        append(
            when (char) {
                'İ', 'I', 'ı' -> 'i'
                else -> char.lowercaseChar()
            },
        )
    }
}
