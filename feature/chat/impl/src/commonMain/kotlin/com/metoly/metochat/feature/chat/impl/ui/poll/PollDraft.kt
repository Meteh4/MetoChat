@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.poll

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.focus.FocusRequester
import com.metoly.metochat.core.domain.validation.MessageLimits

/**
 * What the user typed into the poll sheet: the question, its answers in order and the choice
 * mode. The texts live in [TextFieldState]s (the fields edit them directly); everything derived
 * — duplicates, whether it can be sent — is read from them, so it follows every keystroke.
 *
 * Survives configuration changes through [Saver] (as the texts; cursors are not kept).
 */
@Stable
internal class PollDraft(question: String, options: List<String>, multiple: Boolean) {

    private var nextId = 0

    val question: TextFieldState = TextFieldState(question)

    /** The answers in order; each keeps its identity while others are added or removed. */
    val options = options.map { PollOptionDraft(nextId++, TextFieldState(it)) }.toMutableStateList()

    var multiple: Boolean by mutableStateOf(multiple)

    /** The answers as they would be sent (trimmed), in order. */
    val trimmedOptions: List<String>
        get() = options.map { it.text.text.toString().trim() }

    /** Anything typed that a dismissal would lose. */
    val hasContent: Boolean
        get() = question.text.isNotBlank() || options.any { it.text.text.isNotBlank() }

    val canAddOption: Boolean
        get() = options.size < MessageLimits.MAX_POLL_OPTIONS

    val canRemoveOption: Boolean
        get() = options.size > MessageLimits.MIN_POLL_OPTIONS

    /** Mirrors `MessageDraftValidator`: a question and 2..10 distinct, non-blank answers within their lengths. */
    val canSend: Boolean
        get() {
            val answers = trimmedOptions
            return question.text.isNotBlank() &&
                question.text.trim().length <= MessageLimits.MAX_POLL_QUESTION_LENGTH &&
                answers.size in MessageLimits.MIN_POLL_OPTIONS..MessageLimits.MAX_POLL_OPTIONS &&
                answers.all { it.isNotEmpty() && it.length <= MessageLimits.MAX_POLL_OPTION_LENGTH } &&
                answers.distinct().size == answers.size
        }

    /** The answers whose text (trimmed) was already typed into an earlier answer. */
    val repeatedOptionIds: Set<Int>
        get() {
            val seen = mutableSetOf<String>()
            return options.mapNotNull { option ->
                val text = option.text.text.toString().trim()
                option.id.takeIf { text.isNotEmpty() && !seen.add(text) }
            }.toSet()
        }

    /** Appends an empty answer (below the limit) that asks for the focus once it is shown. */
    fun addOption() {
        if (canAddOption) options += PollOptionDraft(nextId++, TextFieldState(), wantsFocus = true)
    }

    fun removeOption(option: PollOptionDraft) {
        if (canRemoveOption) options.remove(option)
    }

    companion object {
        /** The texts in order: the question, the choice mode, then every answer. */
        val Saver: Saver<PollDraft, Any> = listSaver(
            save = { draft ->
                listOf<Any>(draft.question.text.toString(), draft.multiple) +
                    draft.options.map { it.text.text.toString() }
            },
            // A saved list that is shorter than this version's — an older draft, a state the
            // platform trimmed — restores what it can instead of throwing on the way back in.
            restore = { saved ->
                val answers = saved.drop(2).mapNotNull { it as? String }
                PollDraft(
                    question = saved.getOrNull(0) as? String ?: "",
                    options = answers.ifEmpty { List(MessageLimits.MIN_POLL_OPTIONS) { "" } },
                    multiple = saved.getOrNull(1) as? Boolean ?: false,
                )
            },
        )
    }
}

/**
 * One answer being typed. [focus] is attached to its field; [wantsFocus] asks the sheet to move
 * the focus there as soon as the field is shown (an answer added from the keyboard's Next).
 */
@Stable
internal class PollOptionDraft(val id: Int, val text: TextFieldState, wantsFocus: Boolean = false) {
    val focus: FocusRequester = FocusRequester()
    var wantsFocus: Boolean by mutableStateOf(wantsFocus)
}

/** A poll draft that starts empty with the minimum of answers and survives configuration changes. */
@Composable
internal fun rememberPollDraft(): PollDraft = rememberSaveable(saver = PollDraft.Saver) {
    PollDraft(question = "", options = List(MessageLimits.MIN_POLL_OPTIONS) { "" }, multiple = false)
}
