package com.metoly.metochat.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.IncomingShare
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.designsystem.component.MetoCheckbox
import com.metoly.metochat.core.designsystem.component.MetoFilterChip
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.component.MetoLoadingIndicator
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoRadioButton
import com.metoly.metochat.core.designsystem.component.MetoSectionCaption
import com.metoly.metochat.core.designsystem.component.rememberMetoModalBottomSheetState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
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
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.getKoin

/** Uses the same glass sheet, filters, indicators and primary action as other MetoChat flows. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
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
    val currentMatches = matches
    val rows = if (query.isNotBlank() && currentMatches != null) currentMatches.items else page?.items.orEmpty().filter { chat ->
        val name = chat.title ?: chat.peer?.displayName ?: chat.peer?.username.orEmpty()
        name.contains(query.trim(), ignoreCase = true)
    }
    val hasMore = if (query.isNotBlank() && currentMatches != null) currentMatches.hasMore else page?.hasMore == true
    val isSearching = query.isNotBlank() && currentMatches == null && !searchFailed
    val canContinue = selected != null && rows.any { it.id.value == selected } &&
        (text.isNotBlank() || share.files.isNotEmpty()) && text.length <= MessageValidator.MAX_LENGTH

    MetoGlassModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberMetoModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = MetoSpacing.formMaxWidth)
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MetoSpacing.lg)
                .padding(bottom = MetoSpacing.xl),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.md),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(Res.string.share_title), style = MaterialTheme.typography.titleLarge)
                    Text(stringResource(Res.string.share_hint), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = onDismiss) { Text(stringResource(Res.string.share_cancel)) }
            }
            if (share.rejectedCount > 0) Text(
                stringResource(Res.string.share_rejected, share.rejectedCount),
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
            )
            if (share.files.isNotEmpty()) {
                MetoGlassSurface(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge) {
                    Column(modifier = Modifier.padding(MetoSpacing.lg), verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs)) {
                        Text(stringResource(Res.string.share_files, share.files.size),
                            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        share.files.take(3).forEach { item ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
                                Icon(painterResource(MetoIcons.AttachFile), contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(item.file.name, maxLines = 1, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        if (share.files.size > 3) Text("+${share.files.size - 3}",
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().toggleable(value = asDocument, role = Role.Checkbox,
                        onValueChange = { asDocument = it }),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
                ) {
                    MetoCheckbox(checked = asDocument, onCheckedChange = null)
                    Text(stringResource(Res.string.share_as_document), style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (share.text.isNotBlank()) {
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, label = { Text(stringResource(Res.string.share_text)) },
                    isError = text.length > MessageValidator.MAX_LENGTH,
                    supportingText = if (text.length > MessageValidator.MAX_LENGTH) {
                        { Text(stringResource(Res.string.share_text_too_long, MessageValidator.MAX_LENGTH)) }
                    } else null,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 150.dp),
                )
            }
            MetoSectionCaption(title = stringResource(Res.string.share_search))
            OutlinedTextField(value = query, onValueChange = { query = it; selected = null },
                label = { Text(stringResource(Res.string.share_search)) }, singleLine = true,
                leadingIcon = { Icon(painterResource(MetoIcons.Search), contentDescription = null) },
                shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
                MetoFilterChip(selected = !archive, onClick = { archive = false; selected = null }) {
                    Text(stringResource(Res.string.share_chats))
                }
                MetoFilterChip(selected = archive, onClick = { archive = true; selected = null }) {
                    Text(stringResource(Res.string.share_archive))
                }
            }
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp),
                verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
            ) {
                items(rows, key = { it.id.value }) { chat ->
                    val name = chat.title ?: chat.peer?.displayName ?: chat.peer?.username ?: chat.id.value
                    val isSelected = selected == chat.id.value
                    Row(
                        modifier = Modifier.fillMaxWidth().selectable(selected = isSelected, role = Role.RadioButton,
                            onClick = { selected = chat.id.value }).padding(vertical = MetoSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
                    ) {
                        MetoRadioButton(selected = isSelected, onClick = null)
                        Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                    }
                }
                if (hasMore) item {
                    TextButton(enabled = !loading, onClick = {
                        loading = true
                        val term = query.trim()
                        val list = if (archive) ConversationList.Archive else ConversationList.Chats
                        scope.launch {
                            try {
                                val prior = matches
                                if (term.isNotEmpty() && prior != null) {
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
            if (isSearching || (page == null && result == null)) {
                MetoLoadingIndicator(size = MetoSpacing.floatingActionButtonSize, modifier = Modifier.align(Alignment.CenterHorizontally))
            } else if ((result is AppResult.Failure && matches == null) || searchFailed) {
                TextButton(onClick = { retry++ }) { Text(stringResource(Res.string.share_retry)) }
            } else if (rows.isEmpty()) {
                Text(stringResource(Res.string.share_empty), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(modifier = Modifier.height(MetoSpacing.xs))
            MetoPrimaryButton(
                text = stringResource(Res.string.share_continue), enabled = canContinue,
                onClick = { selected?.let { onChoose(it, text, asDocument) } },
            )
        }
    }
}
