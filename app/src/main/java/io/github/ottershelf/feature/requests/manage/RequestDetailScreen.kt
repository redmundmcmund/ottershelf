package io.github.ottershelf.feature.requests.manage

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ottershelf.R
import io.github.ottershelf.core.model.BookRequestItem
import io.github.ottershelf.core.model.FulfilChoice
import io.github.ottershelf.core.model.RequestDownload
import io.github.ottershelf.core.model.RequestReview
import io.github.ottershelf.core.model.RequestSeed
import io.github.ottershelf.core.util.IsoTime
import io.github.ottershelf.feature.requests.Pipeline
import io.github.ottershelf.feature.requests.StatusChip
import io.github.ottershelf.feature.requests.Tone
import io.github.ottershelf.feature.requests.pipelineState
import io.github.ottershelf.feature.requests.presentationStatus
import io.github.ottershelf.ui.components.AccentButton
import io.github.ottershelf.ui.components.BookCover
import io.github.ottershelf.ui.components.DetailTopBar
import io.github.ottershelf.ui.components.ErrorState
import io.github.ottershelf.ui.components.LoadingState
import io.github.ottershelf.ui.components.PillProgressBar
import io.github.ottershelf.ui.components.SecondaryButton
import io.github.ottershelf.ui.icons.LucideIcon
import io.github.ottershelf.ui.nav.AppNavigator
import io.github.ottershelf.ui.nav.Route
import io.github.ottershelf.ui.nav.appViewModel
import io.github.ottershelf.ui.theme.OttershelfTheme
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** What a request's page does (all no-ops by default, for screenshot tests). */
class RequestDetailActions(
    val onBack: () -> Unit = {},
    val onRefresh: () -> Unit = {},
    val onAsk: (RequestAsk?) -> Unit = {},
    val onOpenBook: (Long) -> Unit = {},
    val onPickRelease: () -> Unit = {},
    val onLibrary: (Long) -> Unit = {},
    val onFolder: (Long) -> Unit = {},
    val onApprove: (String?) -> Unit = {},
    val onReject: (String?) -> Unit = {},
    val onCancel: () -> Unit = {},
    val onCancelDownload: () -> Unit = {},
    val onDismiss: () -> Unit = {},
    val onLeave: () -> Unit = {},
    val onDelete: () -> Unit = {},
    val onLanguage: (String?) -> Unit = {},
    val onFile: () -> Unit = {},
    val onDiscard: () -> Unit = {},
    val onUnit: (Int) -> Unit = {},
    val onRemoveDownload: (Boolean) -> Unit = {},
    val onCloseQuery: (String) -> Unit = {},
    val onClose: (FulfilChoice?) -> Unit = {},
)

/** One request, with everything the account may do about it (see [RequestAccess]). */
@Composable
fun RequestDetailScreen(route: Route.RequestDetail, navigator: AppNavigator) {
    val viewModel = appViewModel { c ->
        RequestDetailViewModel(route.requestId, c.requestsRemote, { RequestAccess.of(c.refreshUser()) }, route.approve)
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(viewModel) {
        viewModel.setResumed(true)
        onPauseOrDispose { viewModel.setResumed(false) }
    }
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    LaunchedEffect(viewModel) {
        viewModel.notices.collect { snackbar.showSnackbar(it.text(context.resources), duration = SnackbarDuration.Long) }
    }
    LaunchedEffect(viewModel) { viewModel.closed.collect { navigator.back() } }
    val actions = remember(viewModel, navigator) {
        RequestDetailActions(
            onBack = { navigator.back() },
            onRefresh = viewModel::refresh,
            onAsk = viewModel::ask,
            onOpenBook = { navigator.navigate(Route.BookDetail(it)) },
            onPickRelease = { navigator.navigate(Route.RequestReleases(route.requestId)) },
            onLibrary = viewModel::setLibrary,
            onFolder = viewModel::setFolder,
            onApprove = viewModel::approve,
            onReject = viewModel::reject,
            onCancel = viewModel::cancel,
            onCancelDownload = viewModel::cancelDownload,
            onDismiss = viewModel::dismiss,
            onLeave = viewModel::leave,
            onDelete = viewModel::delete,
            onLanguage = viewModel::setLanguage,
            onFile = viewModel::fileImport,
            onDiscard = viewModel::discardImport,
            onUnit = viewModel::chooseUnit,
            onRemoveDownload = viewModel::removeDownload,
            onCloseQuery = viewModel::setCloseQuery,
            onClose = viewModel::close,
        )
    }
    RequestDetailContent(state, actions, snackbar)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RequestDetailContent(state: RequestDetailUiState, actions: RequestDetailActions = RequestDetailActions(), snackbar: SnackbarHostState = remember { SnackbarHostState() }) {
    val item = state.item
    Scaffold(
        topBar = {
            DetailTopBar(title = stringResource(R.string.requests_request), onBack = actions.onBack) {
                if (item != null) MoreMenu(item, state, actions)
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            when {
                item != null -> PullToRefreshBox(isRefreshing = state.refreshing, onRefresh = actions.onRefresh, modifier = Modifier.fillMaxSize()) {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(start = 20.dp, top = 20.dp, end = 20.dp, bottom = padding.calculateBottomPadding() + 24.dp),
                    ) { RequestBody(item, state, actions) }
                }
                state.failed -> ErrorState(
                    onRetry = actions.onRefresh,
                    modifier = Modifier.align(Alignment.Center),
                    message = stringResource(R.string.requests_request_failed),
                    detail = state.error,
                )
                else -> LoadingState(Modifier.align(Alignment.Center))
            }
        }
    }
    if (item != null) state.ask?.let { Ask(it, item, state, actions) }
}

/** What is seldom needed, or ends the request. */
@Composable
private fun MoreMenu(r: BookRequestItem, state: RequestDetailUiState, actions: RequestDetailActions) {
    val a = state.access
    var open by remember { mutableStateOf(false) }
    val danger = OttershelfTheme.colors.destructive
    Box {
        IconButton(onClick = { open = true }, enabled = !state.busy) {
            LucideIcon("EllipsisVertical", contentDescription = stringResource(R.string.requests_more), size = 20.dp)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            @Composable
            fun entry(text: Int, color: androidx.compose.ui.graphics.Color = OttershelfTheme.colors.foreground, act: () -> Unit) =
                DropdownMenuItem(text = { Text(stringResource(text), color = color) }, onClick = { open = false; act() })
            if (!a.canDismiss(r)) entry(R.string.requests_set_language) { actions.onAsk(RequestAsk.Language) }
            if (a.canClose(r)) entry(R.string.requests_close) { actions.onAsk(RequestAsk.Close) }
            if (a.canDismiss(r)) entry(if (r.dismissed) R.string.requests_restore else R.string.requests_dismiss) { actions.onDismiss() }
            if (a.canLeave(r)) entry(R.string.requests_leave) { actions.onAsk(RequestAsk.Leave) }
            if (a.canCancel(r)) entry(R.string.requests_cancel_confirm, danger) { actions.onAsk(RequestAsk.Cancel) }
            if (a.canDelete(r)) entry(R.string.requests_delete, danger) { actions.onAsk(RequestAsk.Delete) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RequestBody(r: BookRequestItem, state: RequestDetailUiState, actions: RequestDetailActions) {
    val colors = OttershelfTheme.colors
    val a = state.access
    val d = r.download
    Row {
        BookCover(
            model = r.coverUrl,
            title = r.title,
            authors = r.authors.joinToString(", "),
            seed = r.title,
            modifier = Modifier.size(96.dp, 144.dp),
        )
        Column(Modifier.weight(1f).padding(start = 16.dp)) {
            Text(r.title, style = MaterialTheme.typography.headlineSmall, color = colors.foreground)
            r.subtitle?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.mutedForeground) }
            if (r.authors.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(r.authors.joinToString(", "), style = MaterialTheme.typography.bodyMedium, color = colors.foreground)
            }
            Spacer(Modifier.height(4.dp))
            Text(listOfNotNull(kindLabel(r.mediaKind), r.publishedYear?.toString()).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = colors.mutedForeground)
            Spacer(Modifier.height(10.dp))
            StatusChip(presentationStatus(r))
        }
    }

    val pipeline = pipelineState(r)
    if (pipeline.tone != Tone.Done && pipeline.tone != Tone.Stopped) {
        Spacer(Modifier.height(20.dp))
        Pipeline(pipeline)
    }
    if (d != null && d.moving && d.progressPercent != null) {
        Spacer(Modifier.height(16.dp))
        Transfer(d.progressPercent, d.downloadedBytes, d.totalBytes)
    }
    (r.statusReason ?: d?.errorMessage)?.takeIf { it.isNotBlank() }?.let {
        Spacer(Modifier.height(16.dp))
        Text(it, style = MaterialTheme.typography.bodyMedium, color = if (r.status == "failed" || r.status == "needs_review") colors.destructive else colors.mutedForeground)
    }

    // The next step.
    val units = d?.releaseUnits.orEmpty().takeIf { a.canFulfil(r) && it.isNotEmpty() && r.status != "available" }
    val open = r.matchedBookId?.takeIf { r.status == "available" }
    if (a.canDecide(r) || a.canPickRelease(r) || a.canCancelDownload(r) || open != null) {
        Spacer(Modifier.height(20.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val enabled = !state.busy
            if (open != null) AccentButton(stringResource(R.string.requests_open_book), { actions.onOpenBook(open) }, icon = "BookOpen")
            if (a.canDecide(r)) {
                AccentButton(stringResource(R.string.requests_approve), { actions.onAsk(RequestAsk.Approve) }, icon = "Check", enabled = enabled)
                SecondaryButton(stringResource(R.string.requests_reject), { actions.onAsk(RequestAsk.Reject) }, enabled = enabled)
            }
            if (a.canPickRelease(r)) {
                AccentButton(stringResource(R.string.requests_find_release), actions.onPickRelease, icon = "Search", enabled = enabled)
            }
            if (a.canCancelDownload(r)) {
                SecondaryButton(
                    stringResource(if (d?.source == "upload") R.string.requests_cancel_upload else R.string.requests_cancel_download),
                    { actions.onAsk(RequestAsk.CancelDownload) },
                    enabled = enabled,
                )
            }
        }
    }
    if (units != null) UnitSection(units, !state.busy, actions.onUnit)
    if (a.canReview(r) && units == null) ReviewSection(state, actions)
    if (d != null && a.canFulfil(r)) ReleaseSection(d, state.seed, state, actions)
    if (state.attempts.isNotEmpty()) AttemptsSection(state.attempts)
    RequestFacts(r)
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Spacer(Modifier.height(24.dp))
    Text(title, style = MaterialTheme.typography.titleMedium, color = OttershelfTheme.colors.foreground)
    Spacer(Modifier.height(8.dp))
    content()
}

@Composable
private fun Transfer(percent: Double, done: Long?, total: Long?) {
    val context = LocalContext.current
    PillProgressBar((percent / 100.0).toFloat(), color = OttershelfTheme.colors.info)
    Spacer(Modifier.height(6.dp))
    val bytes = if (done != null && total != null && total > 0) {
        stringResource(R.string.requests_detail_bytes, Formatter.formatShortFileSize(context, done), Formatter.formatShortFileSize(context, total))
    } else null
    Text(
        listOfNotNull(stringResource(R.string.components_percent, percent.toInt()), bytes).joinToString(" · "),
        style = MaterialTheme.typography.bodySmall,
        color = OttershelfTheme.colors.mutedForeground,
    )
}

/** A label and its value on one line; long values wrap under themselves. */
@Composable
private fun Fact(label: String, value: String, color: androidx.compose.ui.graphics.Color = OttershelfTheme.colors.foreground) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, Modifier.width(112.dp), style = MaterialTheme.typography.bodyMedium, color = OttershelfTheme.colors.mutedForeground)
        Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = color)
    }
}

// --- what the release holds, its review and its torrent -----------------------------------------------

@Composable
private fun Choice(title: String, detail: String, selected: Boolean, onPick: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onPick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = OttershelfTheme.colors.foreground)
            if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, color = OttershelfTheme.colors.mutedForeground)
        }
    }
}

/** A download that turned out to hold several books. */
@Composable
private fun UnitSection(units: List<io.github.ottershelf.core.model.ReleaseUnit>, enabled: Boolean, onImport: (Int) -> Unit) =
    Section(stringResource(R.string.requests_units_title)) {
        var picked by rememberSaveable { mutableStateOf<Int?>(null) }
        units.forEach { u -> Choice(u.title ?: stringResource(R.string.requests_untitled), unitDetail(u), picked == u.index) { picked = u.index } }
        Spacer(Modifier.height(8.dp))
        AccentButton(stringResource(R.string.requests_units_import), { picked?.let(onImport) }, enabled = enabled && picked != null)
    }

@Composable
private fun ReviewSection(state: RequestDetailUiState, actions: RequestDetailActions) = Section(stringResource(R.string.requests_review_title)) {
    val colors = OttershelfTheme.colors
    val review = state.review
    when {
        review == null && state.reviewFailed -> ErrorState(onRetry = actions.onRefresh, message = stringResource(R.string.requests_review_failed), compact = true)
        review == null -> LoadingState(Modifier.fillMaxWidth().padding(8.dp))
        else -> {
            ReviewResult(review)
            if (review.bookDockFileId != null && !review.canFile) {
                Text(stringResource(R.string.requests_review_nowhere), style = MaterialTheme.typography.bodyMedium, color = colors.destructive)
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (review.bookDockFileId != null) {
                    AccentButton(stringResource(R.string.requests_review_file), actions.onFile, icon = "Check", enabled = !state.busy && review.canFile)
                }
                SecondaryButton(stringResource(R.string.requests_review_discard), { actions.onAsk(RequestAsk.Discard) }, enabled = !state.busy)
            }
        }
    }
}

@Composable
private fun ReviewResult(review: RequestReview) {
    val colors = OttershelfTheme.colors
    val context = LocalContext.current
    if (review.bookDockFileId == null) {
        Text(stringResource(R.string.requests_review_gone), style = MaterialTheme.typography.bodyMedium, color = colors.destructive)
        return
    }
    val v = review.verification
    if (v != null) {
        Fact(
            stringResource(R.string.requests_review_match),
            stringResource(R.string.requests_review_score, v.score.toInt(), v.threshold.toInt()),
            if (v.passed) colors.success else colors.warning,
        )
        v.rows.forEach { row ->
            val label = when (row.field) {
                "title" -> stringResource(R.string.requests_field_title)
                "authors" -> stringResource(R.string.requests_field_author)
                "isbn13" -> stringResource(R.string.requests_field_isbn)
                "year" -> stringResource(R.string.requests_field_year)
                else -> row.field
            }
            val value = when {
                row.verdict == "match" -> row.imported ?: row.requested
                row.imported == null -> null
                row.requested == null -> row.imported
                else -> stringResource(R.string.requests_review_differs, row.imported, row.requested)
            } ?: return@forEach
            Fact(label, value, if (row.verdict == "mismatch") colors.destructive else colors.foreground)
        }
    }
    review.edition?.let { e ->
        val line = listOfNotNull(e.publisher, e.publishedDate, e.language, e.pageCount?.let { androidx.compose.ui.res.pluralStringResource(R.plurals.requests_pages, it, it) })
        if (line.isNotEmpty()) Fact(stringResource(R.string.requests_review_edition), line.joinToString(" · "))
    }
    review.files.forEach { f ->
        Fact(f.fileSize?.let { Formatter.formatShortFileSize(context, it) } ?: f.format?.uppercase().orEmpty(), f.fileName)
    }
}

@Composable
private fun ReleaseSection(d: RequestDownload, seed: RequestSeed?, state: RequestDetailUiState, actions: RequestDetailActions) =
    Section(stringResource(R.string.requests_release_section)) {
        val context = LocalContext.current
        d.releaseTitle?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = OttershelfTheme.colors.foreground) }
        Text(attemptMeta(d), style = MaterialTheme.typography.bodySmall, color = OttershelfTheme.colors.mutedForeground)
        if (seed != null) {
            Spacer(Modifier.height(8.dp))
            Fact(stringResource(R.string.requests_seed_status), stringResource(if (seed.seeding) R.string.requests_seed_seeding else R.string.requests_seed_stopped))
            seed.ratio?.let { ratio ->
                fun shown(n: Double) = String.format(Locale.getDefault(), "%.2f", n)
                Fact(stringResource(R.string.requests_seed_ratio), seed.ratioGoal?.let { stringResource(R.string.requests_detail_bytes, shown(ratio), shown(it)) } ?: shown(ratio))
            }
            seed.uploadedBytes?.let { Fact(stringResource(R.string.requests_seed_uploaded), Formatter.formatShortFileSize(context, it)) }
            if (state.access.canManage) {
                Spacer(Modifier.height(4.dp))
                SecondaryButton(stringResource(R.string.requests_seed_remove), { actions.onAsk(RequestAsk.RemoveDownload) }, enabled = !state.busy)
            }
        }
    }

@Composable
private fun attemptMeta(d: RequestDownload): String {
    val context = LocalContext.current
    return listOfNotNull(
        if (d.source == "upload") stringResource(R.string.requests_source_upload) else d.indexerName,
        d.downloadClientName,
        (d.releaseSizeBytes ?: d.totalBytes)?.let { Formatter.formatShortFileSize(context, it) },
        if (d.automated) stringResource(R.string.requests_automatic) else null,
        date(d.grabbedAt ?: d.createdAt),
    ).joinToString(" · ")
}

private fun date(iso: String?): String? = IsoTime.parse(iso)?.let { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it)) }

@Composable
private fun AttemptsSection(attempts: List<RequestDownload>) = Section(stringResource(R.string.requests_attempts)) {
    val colors = OttershelfTheme.colors
    attempts.forEach { d ->
        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            Text(d.releaseTitle ?: stringResource(R.string.requests_untitled), style = MaterialTheme.typography.bodyMedium, color = colors.foreground, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(attemptMeta(d), style = MaterialTheme.typography.bodySmall, color = colors.mutedForeground)
            d.errorMessage?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.destructive) }
        }
    }
}

@Composable
private fun RequestFacts(r: BookRequestItem) = Section(stringResource(R.string.requests_request)) {
    (r.requesterName?.takeIf { it.isNotBlank() } ?: r.requesterUsername)?.let { Fact(stringResource(R.string.requests_requested_by), it) }
    date(r.createdAt)?.let { Fact(stringResource(R.string.requests_fact_date), it) }
    val others = r.subscribers.filter { it.userId != r.userId }.mapNotNull { it.name?.takeIf(String::isNotBlank) ?: it.username }
    if (others.isNotEmpty()) Fact(stringResource(R.string.requests_fact_also), others.joinToString(", "))
    r.targetLibraryName?.let { Fact(stringResource(R.string.requests_library), it) }
    r.seriesName?.let { s ->
        val n = r.seriesIndex?.let { if (it % 1.0 == 0.0) it.toInt().toString() else it.toString() }
        Fact(stringResource(R.string.requests_fact_series), if (n != null) "$s #$n" else s)
    }
    r.language?.let { Fact(stringResource(R.string.requests_field_language), Locale.forLanguageTag(it).displayLanguage.ifEmpty { it }) }
    r.preferredFormats?.takeIf { it.isNotEmpty() }?.let { f -> Fact(stringResource(R.string.requests_field_formats), f.joinToString(", ") { it.uppercase() }) }
    (r.isbn13 ?: r.isbn10)?.let { Fact(stringResource(R.string.requests_field_isbn), it) }
    r.note?.takeIf { it.isNotBlank() }?.let { Fact(stringResource(R.string.requests_fact_note), it) }
    (r.decidedByName?.takeIf { it.isNotBlank() } ?: r.decidedByUsername)?.let {
        Fact(stringResource(R.string.requests_fact_decided_by), listOfNotNull(it, date(r.decidedAt)).joinToString(" · "))
    }
    r.decisionNote?.takeIf { it.isNotBlank() }?.let { Fact(stringResource(R.string.requests_detail_decision), it) }
}

// --- asking before acting ------------------------------------------------------------------------------

@Composable
private fun Ask(ask: RequestAsk, r: BookRequestItem, state: RequestDetailUiState, actions: RequestDetailActions) {
    val deletes = r.download?.alwaysDeletesRemote == true
    val dismiss = { actions.onAsk(null) }
    when (ask) {
        RequestAsk.Approve -> ApproveDialog(state, actions, dismiss)
        RequestAsk.Reject -> {
            var note by rememberSaveable { mutableStateOf("") }
            Confirm(R.string.requests_reject_one_title, R.string.requests_reject, dismiss, { actions.onReject(note) }) { NoteField(note) { note = it } }
        }
        RequestAsk.Cancel -> Confirm(R.string.requests_cancel_title, R.string.requests_cancel_confirm, dismiss, actions.onCancel) {
            Text(
                when {
                    deletes -> stringResource(R.string.requests_cancel_message_deletes)
                    state.access.stopsTransfer(r) -> stringResource(R.string.requests_cancel_message_download)
                    else -> stringResource(R.string.requests_cancel_message, r.title)
                },
            )
        }
        RequestAsk.CancelDownload ->
            if (r.download?.source == "upload") {
                Confirm(R.string.requests_cancel_upload_title, R.string.requests_cancel_upload, dismiss, actions.onCancelDownload) { Text(stringResource(R.string.requests_cancel_upload_message)) }
            } else {
                Confirm(R.string.requests_cancel_download_title, R.string.requests_cancel_download, dismiss, actions.onCancelDownload) {
                    Text(stringResource(if (deletes) R.string.requests_cancel_download_deletes else R.string.requests_cancel_download_message))
                }
            }
        RequestAsk.Delete -> Confirm(R.string.requests_delete_one_title, R.string.requests_delete, dismiss, actions.onDelete) {
            Text(stringResource(if (deletes) R.string.requests_delete_message_files else R.string.requests_delete_message))
        }
        RequestAsk.Discard -> Confirm(R.string.requests_discard_title, R.string.requests_review_discard, dismiss, actions.onDiscard) { Text(stringResource(R.string.requests_discard_message)) }
        RequestAsk.Leave -> Confirm(R.string.requests_leave_title, R.string.requests_leave, dismiss, actions.onLeave) { Text(stringResource(R.string.requests_leave_message)) }
        RequestAsk.RemoveDownload -> {
            val always = state.seed?.alwaysDeletesRemote == true
            var files by rememberSaveable { mutableStateOf(false) }
            Confirm(R.string.requests_seed_remove_title, R.string.requests_seed_remove, dismiss, { actions.onRemoveDownload(files) }) {
                Column {
                    Text(stringResource(if (always) R.string.requests_seed_remove_deletes else R.string.requests_seed_remove_message))
                    if (!always) CheckRow(stringResource(R.string.requests_seed_delete_files), files) { files = it }
                }
            }
        }
        RequestAsk.Close -> CloseDialog(state, actions, dismiss)
        RequestAsk.Language -> {
            var language by rememberSaveable { mutableStateOf(r.language.orEmpty()) }
            AlertDialog(
                onDismissRequest = dismiss,
                title = { Text(stringResource(R.string.requests_set_language)) },
                text = { DialogField(stringResource(R.string.requests_field_language_code), language) { language = it.take(20) } },
                confirmButton = { TextButton(onClick = { actions.onLanguage(language) }) { Text(stringResource(R.string.requests_save)) } },
                dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.requests_cancel)) } },
            )
        }
    }
}

@Composable
private fun Confirm(title: Int, confirm: Int, onDismiss: () -> Unit, onConfirm: () -> Unit, content: @Composable () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(title)) },
    text = content,
    confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(confirm), color = OttershelfTheme.colors.destructive) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.requests_cancel_keep)) } },
)

@Composable
private fun ApproveDialog(state: RequestDetailUiState, actions: RequestDetailActions, onDismiss: () -> Unit) {
    var note by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.requests_approve_title)) },
        text = { ApproveFields(state, actions, note) { note = it } },
        confirmButton = {
            TextButton(onClick = { actions.onApprove(note) }, enabled = state.libraryId != null) { Text(stringResource(R.string.requests_approve)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.requests_cancel)) } },
    )
}

@Composable
internal fun ApproveFields(state: RequestDetailUiState, actions: RequestDetailActions, note: String, onNote: (String) -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Picker(stringResource(R.string.requests_library), state.libraries.map { it.id to it.name }, state.libraryId, actions.onLibrary)
        val folders = state.library?.folders.orEmpty()
        if (folders.size > 1) {
            Spacer(Modifier.height(12.dp))
            Picker(stringResource(R.string.requests_folder), folders.map { it.id to it.path }, state.folderId, actions.onFolder)
        }
        Spacer(Modifier.height(12.dp))
        NoteField(note, onNote)
    }
}

/** Marking a request fulfilled: against a book or a docked file, or without one. */
@Composable
private fun CloseDialog(state: RequestDetailUiState, actions: RequestDetailActions, onDismiss: () -> Unit) {
    var picked by remember(state.closeChoices) { mutableStateOf<FulfilChoice?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.requests_close_title)) },
        text = {
            Column {
                DialogField(stringResource(R.string.requests_close_search), state.closeQuery, actions.onCloseQuery)
                Spacer(Modifier.height(8.dp))
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    state.closeChoices.forEach { c ->
                        val kind = if (c.dockFileId != null) stringResource(R.string.requests_close_docked) else null
                        Choice(c.title, listOfNotNull(c.detail, kind).joinToString(" · "), picked == c) { picked = if (picked == c) null else c }
                    }
                    if (state.closeChoices.isEmpty() && !state.closeSearching && state.closeQuery.isNotBlank()) {
                        Text(stringResource(R.string.requests_close_none), style = MaterialTheme.typography.bodyMedium, color = OttershelfTheme.colors.mutedForeground)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { actions.onClose(picked) }) {
                Text(stringResource(if (picked != null) R.string.requests_close_with else R.string.requests_close_without))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.requests_cancel)) } },
    )
}
