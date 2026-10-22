package com.metoly.metochat.navigation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.IncomingShare
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.conversation.usecase.LoadMoreConversationsUseCase
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationsUseCase
import com.metoly.metochat.core.domain.conversation.usecase.SearchConversationsUseCase
import com.metoly.metochat.core.domain.validation.MessageValidator
import com.metoly.metochat.core.model.conversation.ConversationCursor
import com.metoly.metochat.core.model.conversation.ConversationList
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.paging.PagedList
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.shared.generated.resources.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.getKoin

/** One selected conversation, explicit review, then staging in the chat. No network send happens here. */
@Composable
internal fun ShareChooser(
    share: IncomingShare,
    onDismiss: () -> Unit,
    onChoose: (conversationId: String, text: String, asDocument: Boolean) -> Unit,
) {
    val koin = getKoin()
    val observe = remember(koin) { koin.get<ObserveConversationsUseCase>() }
    val loadMore = remember(koin) { koin.get<LoadMoreConversationsUseCase>() }
    val search = remember(koin) { koin.get<SearchConversationsUseCase>() }
    var retry by remember { mutableStateOf(0) }
    val chats by remember(observe, retry) { observe(ConversationList.Chats) }.collectAsStateWithLifecycle(initialValue = null)
    val archived by remember(observe, retry) { observe(ConversationList.Archive) }.collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()
    var selected by rememberSaveable(share.id) { mutableStateOf<String?>(null) }
    var query by rememberSaveable(share.id) { mutableStateOf("") }
    var archive by rememberSaveable(share.id) { mutableStateOf(false) }
    var text by rememberSaveable(share.id) { mutableStateOf(share.text) }
    var asDocument by rememberSaveable(share.id) { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var matches by remember { mutableStateOf<SearchPage<ConversationPreview, ConversationCursor>?>(null) }
    var searchFailed by remember { mutableStateOf(false) }
    LaunchedEffect(query, archive, retry) {
        matches = null
        searchFailed = false
        val term = query.trim()
        if (term.isNotEmpty()) {
            delay(300)
            when (val response = search(term, list = if (archive) ConversationList.Archive else ConversationList.Chats)) {
                is AppResult.Success -> matches = response.data
                is AppResult.Failure -> searchFailed = true
            }
        }
    }
    val result = if (archive) archived else chats
    val page = (result as? AppResult.Success<PagedList<ConversationPreview>>)?.data
    val rows = if (query.isNotBlank() && matches != null) matches!!.items else page?.items.orEmpty().filter { chat ->
        val name = chat.title ?: chat.peer?.displayName ?: chat.peer?.username.orEmpty()
        name.contains(query.trim(), ignoreCase = true)
    }
    val hasMore = if (query.isNotBlank() && matches != null) matches?.hasMore == true else page?.hasMore == true
    val isSearching = query.isNotBlank() && matches == null && !searchFailed
    val canContinue = selected != null && rows.any { it.id.value == selected } &&
        (text.isNotBlank() || share.files.isNotEmpty()) && text.length <= MessageValidator.MAX_LENGTH

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.share_title)) },
        text = {
            BoxWithConstraints {
                val listHeight = if (maxHeight.value.isFinite()) (maxHeight * 0.4f).coerceIn(100.dp, 320.dp) else 240.dp
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                Text(stringResource(Res.string.share_hint), style = MaterialTheme.typography.bodyMedium)
                if (share.rejectedCount > 0) Text(
                    stringResource(Res.string.share_rejected, share.rejectedCount),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
                if (share.files.isNotEmpty()) {
                    Text(stringResource(Res.string.share_files, share.files.size), style = MaterialTheme.typography.labelMedium)
                    share.files.take(3).forEach { item ->
                        Text("• ${item.file.name}", maxLines = 1, style = MaterialTheme.typography.bodySmall)
                    }
                    if (share.files.size > 3) Text("…", style = MaterialTheme.typography.bodySmall)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { asDocument = !asDocument }) {
                        Checkbox(checked = asDocument, onCheckedChange = { asDocument = it })
                        Text(stringResource(Res.string.share_as_document))
                    }
                }
                if (share.text.isNotBlank()) {
                    OutlinedTextField(
                        value = text, onValueChange = { text = it }, label = { Text(stringResource(Res.string.share_text)) },
                        isError = text.length > MessageValidator.MAX_LENGTH,
                        supportingText = if (text.length > MessageValidator.MAX_LENGTH) {
                            { Text(stringResource(Res.string.share_text_too_long, MessageValidator.MAX_LENGTH)) }
                        } else null,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 150.dp),
                    )
                }
                OutlinedTextField(value = query, onValueChange = { query = it; selected = null },
                    label = { Text(stringResource(Res.string.share_search)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row {
                    TextButton(onClick = { archive = false; selected = null }, modifier = Modifier.semantics { this.selected = !archive }) {
                        Text(stringResource(Res.string.share_chats), color = if (!archive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { archive = true; selected = null }, modifier = Modifier.semantics { this.selected = archive }) {
                        Text(stringResource(Res.string.share_archive), color = if (archive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = listHeight)) {
                    items(rows, key = { it.id.value }) { chat ->
                        val name = chat.title ?: chat.peer?.displayName ?: chat.peer?.username ?: chat.id.value
                        val isSelected = selected == chat.id.value
                        Row(modifier = Modifier.fillMaxWidth().semantics { this.selected = isSelected }
                            .clickable { selected = chat.id.value }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = selected == chat.id.value, onClick = null)
                            Text(name, modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                    if (hasMore) item {
                        TextButton(enabled = !loading, onClick = {
                            loading = true
                            val term = query.trim()
                            val list = if (archive) ConversationList.Archive else ConversationList.Chats
                            scope.launch {
                                try {
                                    if (term.isNotEmpty() && matches != null) {
                                        val prior = matches!!
                                        when (val next = search(term, prior.nextCursor, list)) {
                                            is AppResult.Success -> if (term == query.trim() && matches === prior) {
                                                matches = next.data.copy(items = prior.items + next.data.items)
                                            }
                                            is AppResult.Failure -> if (term == query.trim()) searchFailed = true
                                        }
                                    } else loadMore(list)
                                } finally { loading = false }
                            }
                        }) { Text(stringResource(Res.string.share_more)) }
                    }
                }
                if (isSearching || (page == null && result == null)) CircularProgressIndicator()
                else if ((result is AppResult.Failure && matches == null) || searchFailed) {
                    TextButton(onClick = { retry++ }) { Text(stringResource(Res.string.share_retry)) }
                } else if (rows.isEmpty()) Text(stringResource(Res.string.share_empty), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { Button(enabled = canContinue, onClick = { selected?.let { onChoose(it, text, asDocument) } }) {
            Text(stringResource(Res.string.share_continue))
        } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.share_cancel)) } },
    )
}
