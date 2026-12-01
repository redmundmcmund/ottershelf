package io.github.ottershelf.feature.dictionary

import android.text.format.Formatter
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ottershelf.R
import io.github.ottershelf.feature.settings.SETTINGS_MAX_WIDTH
import io.github.ottershelf.feature.settings.SettingsDivider
import io.github.ottershelf.ui.components.AccentButton
import io.github.ottershelf.ui.components.DetailTopBar
import io.github.ottershelf.ui.components.EmptyState
import io.github.ottershelf.ui.icons.LucideIcon
import io.github.ottershelf.ui.nav.AppNavigator
import io.github.ottershelf.ui.nav.Route
import io.github.ottershelf.ui.nav.appViewModel
import io.github.ottershelf.ui.theme.OttershelfFonts
import io.github.ottershelf.ui.theme.OttershelfTheme
import java.text.NumberFormat

@Composable
fun DictionaryCatalogScreen(route: Route.DictionaryCatalog, navigator: AppNavigator) {
    val source = DictionarySource.entries.firstOrNull { it.name == route.source && it != DictionarySource.Imported } ?: DictionarySource.Wiktionary
    val viewModel = appViewModel(key = "dictionary-catalog-${source.name}") { DictionaryCatalogViewModel(it.dictionaries, source) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    DictionaryCatalogContent(
        state = state,
        onBack = { navigator.back() },
        onQuery = viewModel::setQuery,
        onRetry = viewModel::load,
        onDownload = viewModel::download,
        onCancel = viewModel::cancel,
    )
}

/** The dictionaries a source offers: a search by language, then one row each (tap to download). */
@Composable
fun DictionaryCatalogContent(
    state: CatalogUiState,
    onBack: () -> Unit = {},
    onQuery: (String) -> Unit = {},
    onRetry: () -> Unit = {},
    onDownload: (CatalogRow) -> Unit = {},
    onCancel: (String) -> Unit = {},
) {
    val colors = OttershelfTheme.colors
    val direction = LocalLayoutDirection.current
    val title = stringResource(if (state.source == DictionarySource.FreeDict) R.string.dictionary_freedict else R.string.dictionary_wiktionary)
    Scaffold(
        topBar = { DetailTopBar(title = title, onBack = onBack) },
        containerColor = colors.background,
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(
                    start = padding.calculateStartPadding(direction),
                    end = padding.calculateEndPadding(direction),
                    top = padding.calculateTopPadding(),
                ),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(Modifier.widthIn(max = SETTINGS_MAX_WIDTH).fillMaxSize()) {
                OutlinedTextField(
                    value = state.query,
                    onValueChange = onQuery,
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
                    placeholder = { Text(stringResource(R.string.dictionary_search)) },
                    leadingIcon = { LucideIcon("Search", contentDescription = null, tint = colors.mutedForeground, size = 18.dp) },
                    singleLine = true,
                    shape = RoundedCornerShape(OttershelfTheme.radii.md),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                )
                val rows = state.rows
                when {
                    state.failed -> EmptyState(
                        message = stringResource(R.string.dictionary_catalog_failed),
                        icon = "CloudOff",
                        modifier = Modifier.fillMaxWidth().padding(top = 32.dp),
                        action = { AccentButton(stringResource(R.string.common_retry), onClick = onRetry, icon = "RefreshCw") },
                    )
                    rows == null -> Box(Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = colors.primary)
                    }
                    rows.isEmpty() -> EmptyState(
                        message = stringResource(R.string.dictionary_catalog_empty),
                        icon = "SearchX",
                        modifier = Modifier.fillMaxWidth().padding(top = 32.dp),
                    )
                    else -> LazyColumn(
                        Modifier.fillMaxWidth().weight(1f),
                        contentPadding = PaddingValues(bottom = padding.calculateBottomPadding() + 16.dp),
                    ) {
                        items(rows, key = { it.item.key }) { row ->
                            CatalogRowView(row, onDownload = { onDownload(row) }, onCancel = { onCancel(row.item.key) })
                            SettingsDivider()
                        }
                        item(key = "license") {
                            Text(
                                stringResource(
                                    if (state.source == DictionarySource.FreeDict) R.string.dictionary_freedict_license else R.string.dictionary_wiktionary_license,
                                ),
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                                style = TextStyle(fontFamily = OttershelfFonts.Sans, fontSize = 12.sp, lineHeight = 17.sp),
                                color = colors.mutedForeground,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CatalogRowView(row: CatalogRow, onDownload: () -> Unit, onCancel: () -> Unit) {
    val colors = OttershelfTheme.colors
    val context = LocalContext.current
    val task = row.task
    val busy = task != null && task.state !is DictionaryTask.State.Failed
    val summary = if (task != null) {
        taskStatus(task.state)
    } else {
        val words = pluralStringResource(
            R.plurals.dictionary_words,
            row.item.entries.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            NumberFormat.getIntegerInstance().format(row.item.entries),
        )
        if (row.item.size > 0) stringResource(R.string.dictionary_catalog_summary, words, Formatter.formatShortFileSize(context, row.item.size)) else words
    }
    DictionaryRow(
        icon = if (row.item.source == DictionarySource.FreeDict) "Languages" else "BookA",
        title = row.title,
        summary = summary,
        danger = task?.state is DictionaryTask.State.Failed,
        progress = (task?.state as? DictionaryTask.State.Downloading)?.progress,
        onClick = if (!busy && !row.installed) onDownload else null,
    ) {
        when {
            busy -> IconButton(onClick = onCancel) {
                LucideIcon("X", contentDescription = stringResource(R.string.common_cancel), tint = colors.mutedForeground, size = 18.dp)
            }
            row.installed -> LucideIcon("Check", contentDescription = stringResource(R.string.dictionary_installed), tint = colors.primary, size = 18.dp)
            else -> IconButton(onClick = onDownload) {
                LucideIcon(
                    if (task != null) "RefreshCw" else "Download",
                    contentDescription = stringResource(if (task != null) R.string.common_retry else R.string.dictionary_download),
                    tint = colors.primary,
                    size = 18.dp,
                )
            }
        }
    }
}
