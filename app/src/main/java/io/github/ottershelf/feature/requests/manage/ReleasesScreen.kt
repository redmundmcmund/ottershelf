package io.github.ottershelf.feature.requests.manage

import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ottershelf.R
import io.github.ottershelf.core.model.Release
import io.github.ottershelf.core.model.ReleaseInspection
import io.github.ottershelf.core.model.ReleaseUnit
import io.github.ottershelf.ui.components.AccentButton
import io.github.ottershelf.ui.components.DetailTopBar
import io.github.ottershelf.ui.components.EmptyState
import io.github.ottershelf.ui.components.ErrorState
import io.github.ottershelf.ui.components.LoadingState
import io.github.ottershelf.ui.components.SecondaryButton
import io.github.ottershelf.ui.components.belowStatusBar
import io.github.ottershelf.ui.icons.LucideIcon
import io.github.ottershelf.ui.nav.AppNavigator
import io.github.ottershelf.ui.nav.Route
import io.github.ottershelf.ui.nav.appViewModel
import io.github.ottershelf.ui.theme.OttershelfTheme

/** What the release picker does (all no-ops by default, for screenshot tests). */
class ReleasesActions(
    val onBack: () -> Unit = {},
    val onSearchAgain: () -> Unit = {},
    val onEdit: (Boolean) -> Unit = {},
    val onSearchFor: (ReleaseQuery) -> Unit = {},
    val onSort: (ReleaseSort) -> Unit = {},
    val onFormat: (String?) -> Unit = {},
    val onOpen: (Release?) -> Unit = {},
    val onSendOpen: () -> Unit = {},
    val onManual: (Boolean) -> Unit = {},
    val onSend: (Grab) -> Unit = {},
    val onClient: (Long?) -> Unit = {},
    val onHold: (Boolean) -> Unit = {},
)

/** Finding a release for a request: the server's indexers searched, one release looked into and sent. */
@Composable
fun ReleasesScreen(route: Route.RequestReleases, navigator: AppNavigator) {
    val viewModel = appViewModel { c ->
        ReleasesViewModel(route.requestId, c.requestsRemote, { RequestAccess.of(c.refreshUser()) }, { c.serverFeatures.load() })
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    LaunchedEffect(viewModel) {
        viewModel.notices.collect { snackbar.showSnackbar(it.text(context.resources), duration = SnackbarDuration.Long) }
    }
    LaunchedEffect(viewModel) { viewModel.sent.collect { navigator.back() } }
    val actions = remember(viewModel, navigator) {
        ReleasesActions(
            onBack = { navigator.back() },
            onSearchAgain = viewModel::searchAgain,
            onEdit = viewModel::edit,
            onSearchFor = viewModel::searchFor,
            onSort = viewModel::setSort,
            onFormat = viewModel::setFormat,
            onOpen = viewModel::open,
            onSendOpen = viewModel::sendOpen,
            onManual = viewModel::setManual,
            onSend = viewModel::send,
            onClient = viewModel::setClient,
            onHold = viewModel::setHold,
        )
    }
    ReleasesContent(state, actions, snackbar)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReleasesContent(state: ReleasesUiState, actions: ReleasesActions = ReleasesActions(), snackbar: SnackbarHostState = remember { SnackbarHostState() }) {
    Scaffold(
        topBar = {
            DetailTopBar(title = stringResource(R.string.requests_releases_title), onBack = actions.onBack) {
                IconButton(onClick = { actions.onManual(true) }) {
                    LucideIcon("Link", contentDescription = stringResource(R.string.requests_manual), size = 20.dp)
                }
                IconButton(onClick = actions.onSearchAgain, enabled = !state.searching) {
                    LucideIcon("RefreshCw", contentDescription = stringResource(R.string.requests_search_again), size = 20.dp)
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            state.result?.let { SearchedFor(state, actions) }
            val result = state.result
            Box(Modifier.fillMaxWidth().weight(1f)) {
                when {
                    state.searching -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                        LoadingState()
                        Spacer(Modifier.height(12.dp))
                        Text(stringResource(R.string.requests_releases_searching), style = MaterialTheme.typography.bodyMedium, color = OttershelfTheme.colors.mutedForeground)
                    }
                    state.failed -> ErrorState(
                        onRetry = actions.onSearchAgain,
                        modifier = Modifier.align(Alignment.Center),
                        message = stringResource(R.string.requests_releases_failed),
                        detail = state.error,
                    )
                    result == null || state.shown.isEmpty() -> EmptyState(
                        stringResource(
                            when {
                                result?.configuredIndexerCount == 0 -> R.string.requests_releases_no_sources
                                result?.enabledIndexerCount == 0 -> R.string.requests_releases_sources_off
                                else -> R.string.requests_releases_none
                            },
                        ),
                        Modifier.align(Alignment.Center),
                        icon = "SearchX",
                    )
                    else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = padding.calculateBottomPadding() + 8.dp)) {
                        items(state.shown, key = { it.key }) { release ->
                            ReleaseRow(release, showTier = result.profileActive) { actions.onOpen(release) }
                            HorizontalDivider(color = OttershelfTheme.colors.border)
                        }
                    }
                }
            }
        }
    }
    state.open?.let { release ->
        ModalBottomSheet(
            modifier = Modifier.belowStatusBar(),
            onDismissRequest = { actions.onOpen(null) },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = OttershelfTheme.colors.card,
        ) { ReleaseSheet(release, state, actions) }
    }
    state.editing?.let { SearchDialog(it, actions) }
    if (state.manual) ManualDialog(state, actions)
}

/** What was searched for, what failed to answer, and the list's order and format. */
@Composable
private fun SearchedFor(state: ReleasesUiState, actions: ReleasesActions) {
    val colors = OttershelfTheme.colors
    val result = state.result ?: return
    val c = result.criteria
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { actions.onEdit(true) }.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(c.title, style = MaterialTheme.typography.bodyLarge, color = colors.foreground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val detail = listOfNotNull(c.authors.joinToString(", ").ifEmpty { null }, c.activeIsbn, c.language, c.preferredFormats.joinToString(", ").ifEmpty { null })
                    .joinToString(" · ")
                if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.mutedForeground, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            LucideIcon("Pencil", contentDescription = stringResource(R.string.requests_change_search), tint = colors.mutedForeground, size = 18.dp)
        }
        val down = result.indexers.filter { !it.ok }
        if (down.isNotEmpty()) {
            Text(
                stringResource(R.string.requests_sources_failed, down.joinToString(", ") { it.indexerName }),
                Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.bodySmall,
                color = colors.warning,
            )
        }
        if (result.releases.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SortChip(state.sort, actions.onSort)
                if (state.formats.size > 1) state.formats.forEach { f ->
                    FilterChip(selected = state.format == f, onClick = { actions.onFormat(if (state.format == f) null else f) }, label = { Text(f.uppercase()) })
                }
            }
        }
        HorizontalDivider(color = colors.border)
    }
}

@Composable
private fun SortChip(sort: ReleaseSort, onSort: (ReleaseSort) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = false,
            onClick = { open = true },
            label = { Text(sortLabel(sort)) },
            trailingIcon = { LucideIcon("ChevronDown", contentDescription = null, size = 16.dp) },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            ReleaseSort.entries.forEach { MenuChoice(sortLabel(it), it == sort) { open = false; onSort(it) } }
        }
    }
}

@Composable
private fun sortLabel(sort: ReleaseSort): String = stringResource(
    when (sort) {
        ReleaseSort.Match -> R.string.requests_release_sort_match
        ReleaseSort.Seeders -> R.string.requests_release_sort_seeders
        ReleaseSort.Size -> R.string.requests_release_sort_size
        ReleaseSort.Newest -> R.string.requests_sort_newest
    },
)

@Composable
private fun releaseMeta(r: Release): String {
    val context = LocalContext.current
    return listOfNotNull(
        r.shownFormats.joinToString("/") { it.uppercase() }.ifEmpty { null },
        r.sizeBytes?.let { Formatter.formatShortFileSize(context, it) },
        r.language,
        r.seeders?.let { pluralStringResource(R.plurals.requests_seeders, it, it) },
        r.indexerName,
    ).joinToString(" · ")
}

@Composable
private fun releaseFlags(r: Release): String = listOfNotNull(
    if (r.alreadyGrabbed) stringResource(R.string.requests_release_tried) else null,
    if (r.freeleech) stringResource(R.string.requests_release_freeleech) else null,
    if (r.vipOnly) stringResource(R.string.requests_release_vip) else null,
    if (r.abridged == true) stringResource(R.string.requests_release_abridged) else null,
).joinToString(" · ")

@Composable
private fun ReleaseRow(r: Release, showTier: Boolean, onClick: () -> Unit) {
    val colors = OttershelfTheme.colors
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(r.title, style = MaterialTheme.typography.bodyLarge, color = colors.foreground, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(releaseMeta(r), style = MaterialTheme.typography.bodySmall, color = colors.mutedForeground)
            val flags = releaseFlags(r)
            if (flags.isNotEmpty()) Text(flags, style = MaterialTheme.typography.bodySmall, color = colors.info)
        }
        Spacer(Modifier.width(12.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(
                r.score.toInt().toString(),
                style = MaterialTheme.typography.titleMedium,
                color = when {
                    r.score >= 70 -> colors.success
                    r.score >= 40 -> colors.warning
                    else -> colors.mutedForeground
                },
            )
            if (showTier) r.tierName?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = colors.mutedForeground) }
        }
    }
}

/** One release: what the server found in it, where it goes, and Send. */
@Composable
internal fun ReleaseSheet(r: Release, state: ReleasesUiState, actions: ReleasesActions) {
    val colors = OttershelfTheme.colors
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
        Text(r.title, style = MaterialTheme.typography.titleLarge, color = colors.foreground)
        Spacer(Modifier.height(6.dp))
        Text(releaseMeta(r), style = MaterialTheme.typography.bodyMedium, color = colors.mutedForeground)
        val flags = releaseFlags(r)
        if (flags.isNotEmpty()) Text(flags, style = MaterialTheme.typography.bodyMedium, color = colors.info)
        if (r.narrators.isNotEmpty()) Text(r.narrators.joinToString(", "), style = MaterialTheme.typography.bodyMedium, color = colors.mutedForeground)
        Spacer(Modifier.height(16.dp))
        val inspection = state.inspection
        when {
            inspection != null -> Contents(inspection)
            state.inspectionFailed -> {
                Text(
                    listOfNotNull(stringResource(R.string.requests_inspect_failed), state.inspectionError).joinToString("\n"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.destructive,
                )
                Spacer(Modifier.height(8.dp))
                SecondaryButton(stringResource(R.string.requests_retry), { actions.onOpen(r) })
            }
            else -> Row(verticalAlignment = Alignment.CenterVertically) {
                LoadingState()
                Spacer(Modifier.width(12.dp))
                Text(stringResource(R.string.requests_inspecting), style = MaterialTheme.typography.bodyMedium, color = colors.mutedForeground)
            }
        }
        Spacer(Modifier.height(16.dp))
        SendOptions(state, actions)
        Spacer(Modifier.height(16.dp))
        AccentButton(
            stringResource(if (state.sending) R.string.requests_sending else R.string.requests_send),
            actions.onSendOpen,
            Modifier.fillMaxWidth(),
            icon = "Download",
            enabled = state.canSend,
        )
    }
}

@Composable
private fun Contents(i: ReleaseInspection) {
    val colors = OttershelfTheme.colors
    val context = LocalContext.current
    if (i.blocksGrab) {
        Text(stringResource(R.string.requests_inspect_no_book), style = MaterialTheme.typography.bodyMedium, color = colors.destructive)
        Spacer(Modifier.height(8.dp))
    } else if (i.status == "contents_unknown" || i.status == "metadata_unavailable") {
        Text(stringResource(R.string.requests_inspect_unknown), style = MaterialTheme.typography.bodyMedium, color = colors.mutedForeground)
    }
    if (i.unitCount > 1) {
        Text(pluralStringResource(R.plurals.requests_inspect_books, i.unitCount, i.unitCount), style = MaterialTheme.typography.bodyMedium, color = colors.warning)
        Spacer(Modifier.height(8.dp))
    }
    i.files.take(MAX_FILES).forEach { f ->
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
            Text(
                f.path.substringAfterLast('/'),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = if (f.bookFile) colors.foreground else colors.mutedForeground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            f.sizeBytes?.let {
                Spacer(Modifier.width(12.dp))
                Text(Formatter.formatShortFileSize(context, it), style = MaterialTheme.typography.bodySmall, color = colors.mutedForeground)
            }
        }
    }
    val more = maxOf(i.totalFiles, i.files.size) - minOf(i.files.size, MAX_FILES)
    if (more > 0) Text(pluralStringResource(R.plurals.requests_more_files, more, more), style = MaterialTheme.typography.bodySmall, color = colors.mutedForeground)
}

private const val MAX_FILES = 12

/** The download client (when there is a choice), and holding the download for a check. */
@Composable
private fun SendOptions(state: ReleasesUiState, actions: ReleasesActions) {
    if (state.clients.size > 1) {
        val auto = stringResource(R.string.requests_client_auto)
        Picker(
            label = stringResource(R.string.requests_client),
            options = listOf(null to auto) + state.clients.map { it.id to it.name },
            selected = state.clientId,
            onPick = actions.onClient,
        )
        Spacer(Modifier.height(8.dp))
    }
    if (state.canHold) CheckRow(stringResource(R.string.requests_hold), state.hold, actions.onHold)
}

@Composable
internal fun CheckRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = checked, onValueChange = onChange, role = Role.Checkbox).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = OttershelfTheme.colors.foreground)
    }
}

/** A labelled choice that drops down. */
@Composable
internal fun <T> Picker(label: String, options: List<Pair<T, String>>, selected: T?, onPick: (T) -> Unit) {
    val colors = OttershelfTheme.colors
    var open by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(OttershelfTheme.radii.md)
    Text(label, style = MaterialTheme.typography.labelMedium, color = colors.mutedForeground)
    Spacer(Modifier.height(4.dp))
    Box {
        Row(
            Modifier.fillMaxWidth().clip(shape).border(BorderStroke(1.dp, colors.border), shape).clickable(role = Role.DropdownList) { open = true }.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                options.firstOrNull { it.first == selected }?.second.orEmpty(),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.foreground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            LucideIcon("ChevronDown", contentDescription = null, tint = colors.mutedForeground, size = 16.dp)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (value, text) -> MenuChoice(text, value == selected) { open = false; onPick(value) } }
        }
    }
}

@Composable
private fun SearchDialog(q: ReleaseQuery, actions: ReleasesActions) {
    var title by rememberSaveable { mutableStateOf(q.title) }
    var authors by rememberSaveable { mutableStateOf(q.authors.joinToString(", ")) }
    var isbn by rememberSaveable { mutableStateOf(q.isbn.orEmpty()) }
    var language by rememberSaveable { mutableStateOf(q.language.orEmpty()) }
    var formats by rememberSaveable { mutableStateOf(q.formats.joinToString(", ")) }
    fun list(text: String) = text.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    AlertDialog(
        onDismissRequest = { actions.onEdit(false) },
        title = { Text(stringResource(R.string.requests_change_search)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DialogField(stringResource(R.string.requests_field_title), title) { title = it }
                DialogField(stringResource(R.string.requests_field_authors), authors) { authors = it }
                DialogField(stringResource(R.string.requests_field_isbn), isbn) { isbn = it }
                DialogField(stringResource(R.string.requests_field_language), language) { language = it }
                DialogField(stringResource(R.string.requests_field_formats), formats) { formats = it }
            }
        },
        confirmButton = {
            TextButton(onClick = { actions.onSearchFor(ReleaseQuery(title, list(authors), isbn, language, list(formats).map { it.lowercase() })) }, enabled = title.isNotBlank()) {
                Text(stringResource(R.string.requests_search))
            }
        },
        dismissButton = { TextButton(onClick = { actions.onEdit(false) }) { Text(stringResource(R.string.requests_cancel)) } },
    )
}

@Composable
internal fun DialogField(label: String, value: String, onChange: (String) -> Unit) = OutlinedTextField(
    value = value,
    onValueChange = onChange,
    label = { Text(label) },
    singleLine = true,
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(OttershelfTheme.radii.md),
)

/** Sending something found elsewhere: a magnet link. */
@Composable
private fun ManualDialog(state: ReleasesUiState, actions: ReleasesActions) {
    var link by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { actions.onManual(false) },
        title = { Text(stringResource(R.string.requests_manual)) },
        text = {
            Column {
                DialogField(stringResource(R.string.requests_magnet), link) { link = it.trim() }
                Spacer(Modifier.height(12.dp))
                SendOptions(state, actions)
            }
        },
        confirmButton = {
            TextButton(onClick = { actions.onSend(Grab.Magnet(link)) }, enabled = !state.sending && link.startsWith("magnet:", ignoreCase = true)) {
                Text(stringResource(R.string.requests_send))
            }
        },
        dismissButton = { TextButton(onClick = { actions.onManual(false) }) { Text(stringResource(R.string.requests_cancel)) } },
    )
}

@Composable
internal fun unitDetail(unit: ReleaseUnit): String {
    val context = LocalContext.current
    return listOfNotNull(
        kindLabel(unit.mediaKind),
        pluralStringResource(R.plurals.requests_files, unit.contentFileCount, unit.contentFileCount),
        unit.sizeBytes?.let { Formatter.formatShortFileSize(context, it) },
    ).joinToString(" · ")
}
