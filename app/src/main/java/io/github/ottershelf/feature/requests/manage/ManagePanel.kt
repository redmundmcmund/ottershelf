package io.github.ottershelf.feature.requests.manage

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ottershelf.R
import io.github.ottershelf.core.model.BookRequestItem
import io.github.ottershelf.core.model.RequestViewCounts
import io.github.ottershelf.feature.requests.TextAction
import io.github.ottershelf.feature.requests.presentationStatus
import io.github.ottershelf.feature.requests.requestMeta
import io.github.ottershelf.feature.requests.statusColor
import io.github.ottershelf.feature.requests.statusLabel
import io.github.ottershelf.ui.components.BookCover
import io.github.ottershelf.ui.components.EmptyState
import io.github.ottershelf.ui.components.ErrorState
import io.github.ottershelf.ui.components.LoadingState
import io.github.ottershelf.ui.components.PillProgressBar
import io.github.ottershelf.ui.icons.LucideIcon
import io.github.ottershelf.ui.theme.OttershelfTheme

/** What the list of everyone's requests does (all no-ops by default, for screenshot tests). */
class ManageActions(
    val onView: (RequestView?) -> Unit = {},
    val onQuery: (String) -> Unit = {},
    val onSort: (RequestSort) -> Unit = {},
    val onMediaKind: (String?) -> Unit = {},
    val onRequester: (Long?) -> Unit = {},
    val onRefresh: () -> Unit = {},
    val onMore: () -> Unit = {},
    val onOpen: (BookRequestItem) -> Unit = {},
    val onApprove: (BookRequestItem) -> Unit = {},
    val onPickRelease: (BookRequestItem) -> Unit = {},
    val onToggle: (Long) -> Unit = {},
    val onClearSelection: () -> Unit = {},
    val onAsk: (BulkAction?) -> Unit = {},
    val onBulk: (BulkAction, String?) -> Unit = { _, _ -> },
)

/** Everyone's requests: a section of them, searched and narrowed; a long press selects for bulk actions. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ManagePanel(state: ManageUiState, access: RequestAccess, actions: ManageActions, bottom: Dp) {
    Column(Modifier.fillMaxSize()) {
        if (state.selected.isEmpty()) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, top = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!state.legacy) QueryField(state.filter.query, actions.onQuery, Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
                FilterMenu(state, actions)
            }
        } else {
            SelectionBar(state, access, actions)
        }
        ViewChips(state, actions.onView)
        PullToRefreshBox(isRefreshing = state.refreshing, onRefresh = actions.onRefresh, modifier = Modifier.fillMaxWidth().weight(1f)) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottom + 8.dp)) {
                items(state.items, key = { it.id }) { ManageRow(it, state, access, actions) }
                if (state.hasMore && state.loaded) {
                    item(key = "more") {
                        // Composed as the end of the list comes near; again when more has come.
                        LaunchedEffect(state.items.size) { actions.onMore() }
                        LoadingState(Modifier.fillMaxWidth().padding(16.dp))
                    }
                }
            }
            if (state.items.isEmpty()) {
                when {
                    state.failed -> ErrorState(
                        onRetry = actions.onRefresh,
                        modifier = Modifier.align(Alignment.Center),
                        message = stringResource(R.string.requests_manage_failed),
                        detail = state.error,
                    )
                    state.loaded -> EmptyState(stringResource(R.string.requests_manage_empty), Modifier.align(Alignment.Center), icon = "Inbox")
                    !state.refreshing -> LoadingState(Modifier.align(Alignment.Center))
                }
            }
        }
    }
    state.asking?.let { BulkDialog(it, state.selected.size, actions) }
}

@Composable
private fun QueryField(query: String, onQuery: (String) -> Unit, modifier: Modifier) {
    // Typed here, so a list coming in never disturbs the text.
    var text by rememberSaveable { mutableStateOf(query) }
    OutlinedTextField(
        value = text,
        onValueChange = {
            text = it
            onQuery(it)
        },
        modifier = modifier,
        placeholder = { Text(stringResource(R.string.requests_manage_search), maxLines = 1) },
        leadingIcon = { LucideIcon("Search", contentDescription = null, size = 18.dp) },
        trailingIcon = if (text.isEmpty()) null else {
            {
                IconButton(onClick = { text = ""; onQuery("") }) {
                    LucideIcon("X", contentDescription = stringResource(R.string.requests_manage_search_clear), size = 18.dp)
                }
            }
        },
        singleLine = true,
        shape = RoundedCornerShape(OttershelfTheme.radii.md),
    )
}

@Composable
private fun viewLabel(view: RequestView?): String = stringResource(
    when (view) {
        null -> R.string.requests_view_all
        RequestView.NeedsAction -> R.string.requests_view_needs_action
        RequestView.InProgress -> R.string.requests_view_in_progress
        RequestView.Finished -> R.string.requests_view_finished
        RequestView.Closed -> R.string.requests_view_closed
        RequestView.Hidden -> R.string.requests_view_hidden
    },
)

private fun RequestViewCounts.of(view: RequestView?): Int = when (view) {
    null -> active
    RequestView.NeedsAction -> needs_action
    RequestView.InProgress -> in_progress
    RequestView.Finished -> finished
    RequestView.Closed -> closed
    RequestView.Hidden -> hidden
}

@Composable
private fun ViewChips(state: ManageUiState, onView: (RequestView?) -> Unit) {
    val views = if (state.legacy) listOf(RequestView.NeedsAction, null)
    else listOf(RequestView.NeedsAction, RequestView.InProgress, RequestView.Finished, RequestView.Closed, null, RequestView.Hidden)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        views.forEach { view ->
            val count = state.counts?.of(view)?.takeIf { it > 0 }
            FilterChip(
                selected = state.filter.view == view,
                onClick = { onView(view) },
                label = { Text(listOfNotNull(viewLabel(view), count?.toString()).joinToString("  ")) },
            )
        }
    }
}

/** Sorting, and narrowing by kind and by who asked. */
@Composable
private fun FilterMenu(state: ManageUiState, actions: ManageActions) {
    var open by remember { mutableStateOf(false) }
    val narrowed = state.filter.mediaKind != null || state.filter.requesterId != null
    Box {
        IconButton(onClick = { open = true }) {
            LucideIcon(
                "SlidersHorizontal",
                contentDescription = stringResource(R.string.requests_manage_filter),
                tint = if (narrowed) OttershelfTheme.colors.primary else OttershelfTheme.colors.foreground,
                size = 20.dp,
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            val pick: (() -> Unit) -> Unit = { open = false; it() }
            MenuLabel(stringResource(R.string.requests_sort))
            RequestSort.entries.forEach { sort ->
                val label = when (sort) {
                    RequestSort.Newest -> R.string.requests_sort_newest
                    RequestSort.Oldest -> R.string.requests_sort_oldest
                    RequestSort.Title -> R.string.requests_field_title
                    RequestSort.Requester -> R.string.requests_sort_requester
                }
                MenuChoice(stringResource(label), state.filter.sort == sort) { pick { actions.onSort(sort) } }
            }
            HorizontalDivider()
            MenuLabel(stringResource(R.string.requests_kind))
            (listOf(null) + MEDIA_KINDS).forEach { kind ->
                MenuChoice(kind?.let { kindLabel(it) } ?: stringResource(R.string.requests_view_all), state.filter.mediaKind == kind) { pick { actions.onMediaKind(kind) } }
            }
            if (state.requesters.isNotEmpty()) {
                HorizontalDivider()
                MenuLabel(stringResource(R.string.requests_requested_by))
                MenuChoice(stringResource(R.string.requests_everyone), state.filter.requesterId == null) { pick { actions.onRequester(null) } }
                state.requesters.forEach { r ->
                    MenuChoice(r.shownName, state.filter.requesterId == r.userId) { pick { actions.onRequester(r.userId) } }
                }
            }
        }
    }
}

@Composable
internal fun MenuLabel(text: String) = Text(
    text,
    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
    style = MaterialTheme.typography.labelMedium,
    color = OttershelfTheme.colors.mutedForeground,
)

@Composable
internal fun MenuChoice(text: String, selected: Boolean, onClick: () -> Unit) = DropdownMenuItem(
    text = { Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    onClick = onClick,
    trailingIcon = if (selected) {
        { LucideIcon("Check", contentDescription = null, tint = OttershelfTheme.colors.primary, size = 16.dp) }
    } else null,
)

internal val MEDIA_KINDS = listOf("ebook", "audiobook", "comic")

@Composable
internal fun kindLabel(kind: String): String = when (kind) {
    "ebook" -> stringResource(R.string.requests_kind_ebook)
    "audiobook" -> stringResource(R.string.requests_kind_audiobook)
    "comic" -> stringResource(R.string.requests_kind_comic)
    else -> kind.replaceFirstChar { it.uppercase() }
}

@Composable
private fun SelectionBar(state: ManageUiState, access: RequestAccess, actions: ManageActions) {
    val colors = OttershelfTheme.colors
    val items = state.selectedItems
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 8.dp, end = 4.dp).height(56.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = actions.onClearSelection) {
            LucideIcon("X", contentDescription = stringResource(R.string.requests_select_clear), size = 20.dp)
        }
        Text(state.selected.size.toString(), style = MaterialTheme.typography.titleMedium, color = colors.foreground, modifier = Modifier.weight(1f))
        val enabled = !state.bulkBusy
        if (items.isNotEmpty() && items.all(access::canDecide)) {
            TextButton(onClick = { actions.onBulk(BulkAction.Approve, null) }, enabled = enabled) { Text(stringResource(R.string.requests_approve)) }
            TextButton(onClick = { actions.onAsk(BulkAction.Reject) }, enabled = enabled) { Text(stringResource(R.string.requests_reject)) }
        }
        if (items.isNotEmpty() && items.all(access::canDelete)) {
            TextButton(onClick = { actions.onAsk(BulkAction.Delete) }, enabled = enabled) {
                Text(stringResource(R.string.requests_delete), color = if (enabled) colors.destructive else colors.mutedForeground)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ManageRow(r: BookRequestItem, state: ManageUiState, access: RequestAccess, actions: ManageActions) {
    val colors = OttershelfTheme.colors
    val selecting = state.selected.isNotEmpty()
    val selected = r.id in state.selected
    val busy = r.id in state.busy
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (selected) colors.primary.copy(alpha = 0.10f) else androidx.compose.ui.graphics.Color.Transparent)
            .combinedClickable(
                onClick = { if (selecting) actions.onToggle(r.id) else actions.onOpen(r) },
                onLongClickLabel = stringResource(R.string.requests_select),
                onLongClick = { actions.onToggle(r.id) },
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        BookCover(
            model = r.coverUrl,
            title = r.title,
            authors = r.authors.joinToString(", "),
            seed = r.title,
            modifier = Modifier.size(56.dp, 84.dp),
        )
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(r.title, style = MaterialTheme.typography.bodyLarge, color = colors.foreground, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val meta = requestMeta(r)
            if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.bodyMedium, color = colors.mutedForeground, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val asked = listOfNotNull(
                (r.requesterName?.takeIf { it.isNotBlank() } ?: r.requesterUsername)?.let { stringResource(R.string.requests_detail_requested_by, it) },
                r.mediaKind.takeIf { it != "ebook" }?.let { kindLabel(it) },
            ).joinToString(" · ")
            if (asked.isNotEmpty()) Text(asked, style = MaterialTheme.typography.bodySmall, color = colors.mutedForeground, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            val status = presentationStatus(r)
            val percent = r.download?.takeIf { it.moving }?.progressPercent
            Text(
                if (percent != null) stringResource(R.string.requests_status_progress, statusLabel(status), percent.toInt()) else statusLabel(status),
                style = MaterialTheme.typography.bodyMedium,
                color = statusColor(status),
            )
            if (percent != null) {
                Spacer(Modifier.height(6.dp))
                PillProgressBar((percent / 100.0).toFloat(), height = 4.dp, color = statusColor(status))
            }
            if (!selecting && !busy) {
                if (access.canDecide(r)) TextAction(stringResource(R.string.requests_approve)) { actions.onApprove(r) }
                else if (access.canPickRelease(r)) TextAction(stringResource(R.string.requests_find_release)) { actions.onPickRelease(r) }
            }
        }
        if (selecting) Checkbox(checked = selected, onCheckedChange = null, modifier = Modifier.padding(start = 8.dp).align(Alignment.CenterVertically))
    }
}

@Composable
private fun BulkDialog(action: BulkAction, count: Int, actions: ManageActions) {
    var note by rememberSaveable { mutableStateOf("") }
    val delete = action == BulkAction.Delete
    AlertDialog(
        onDismissRequest = { actions.onAsk(null) },
        title = { Text(pluralStringResource(if (delete) R.plurals.requests_delete_title else R.plurals.requests_reject_title, count, count)) },
        text = {
            if (delete) Text(stringResource(R.string.requests_delete_message))
            else NoteField(note) { note = it }
        },
        confirmButton = {
            TextButton(onClick = { actions.onBulk(action, note.takeIf { !delete }) }) {
                Text(stringResource(if (delete) R.string.requests_delete else R.string.requests_reject), color = OttershelfTheme.colors.destructive)
            }
        },
        dismissButton = { TextButton(onClick = { actions.onAsk(null) }) { Text(stringResource(R.string.requests_cancel_keep)) } },
    )
}

/** A decision's note, which the requester is shown. */
@Composable
internal fun NoteField(note: String, onNote: (String) -> Unit) = OutlinedTextField(
    value = note,
    onValueChange = { onNote(it.take(2000)) },
    label = { Text(stringResource(R.string.requests_note_to_requester)) },
    modifier = Modifier.fillMaxWidth(),
    maxLines = 4,
    shape = RoundedCornerShape(OttershelfTheme.radii.md),
)
