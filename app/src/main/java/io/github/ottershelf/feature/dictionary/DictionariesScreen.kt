package io.github.ottershelf.feature.dictionary

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ottershelf.R
import io.github.ottershelf.feature.settings.SETTINGS_MAX_WIDTH
import io.github.ottershelf.feature.settings.SettingsCard
import io.github.ottershelf.feature.settings.SettingsDivider
import io.github.ottershelf.feature.settings.SettingsGroupLabel
import io.github.ottershelf.feature.settings.SettingsLabel
import io.github.ottershelf.feature.settings.SettingsNavRow
import io.github.ottershelf.feature.settings.SettingsRowPadding
import io.github.ottershelf.feature.settings.SettingsSwitchRow
import io.github.ottershelf.ui.components.DetailTopBar
import io.github.ottershelf.ui.components.PillProgressBar
import io.github.ottershelf.ui.icons.LucideIcon
import io.github.ottershelf.ui.nav.AppNavigator
import io.github.ottershelf.ui.nav.Route
import io.github.ottershelf.ui.nav.appViewModel
import io.github.ottershelf.ui.theme.OttershelfFonts
import io.github.ottershelf.ui.theme.OttershelfTheme
import io.github.ottershelf.ui.theme.atAlpha
import java.text.NumberFormat

@Composable
fun DictionariesScreen(navigator: AppNavigator) {
    val viewModel = appViewModel { DictionariesViewModel(it.dictionaries) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> viewModel.import(uris) }
    DictionariesContent(
        state = state,
        onBack = { navigator.back() },
        onOnlineLookup = viewModel::setOnlineLookup,
        onOpenCatalog = { navigator.navigate(Route.DictionaryCatalog(it.name)) },
        onImport = { picker.launch(arrayOf("*/*")) },
        onDelete = viewModel::delete,
        onCancel = viewModel::cancel,
    )
}

/**
 * Settings > Dictionaries: Look up online (off: only what is on the phone answers), the
 * dictionaries on the phone with the downloads and imports under way, and where to add more
 * (Wiktionary and FreeDict catalogs, StarDict files from the phone).
 */
@Composable
fun DictionariesContent(
    state: DictionariesUiState,
    onBack: () -> Unit = {},
    onOnlineLookup: (Boolean) -> Unit = {},
    onOpenCatalog: (DictionarySource) -> Unit = {},
    onImport: () -> Unit = {},
    onDelete: (String) -> Unit = {},
    onCancel: (String) -> Unit = {},
) {
    val colors = OttershelfTheme.colors
    val direction = LocalLayoutDirection.current
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    deleting?.let { id ->
        val dictionary = state.installed.firstOrNull { it.id == id }
        if (dictionary == null) {
            deleting = null
        } else {
            AlertDialog(
                onDismissRequest = { deleting = null },
                title = { Text(stringResource(R.string.dictionary_delete_title, dictionary.name)) },
                confirmButton = {
                    TextButton(onClick = { deleting = null; onDelete(id) }) {
                        Text(stringResource(R.string.dictionary_delete), color = colors.destructive)
                    }
                },
                dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.common_cancel)) } },
            )
        }
    }
    Scaffold(
        topBar = { DetailTopBar(title = stringResource(R.string.dictionary_title), onBack = onBack) },
        containerColor = colors.background,
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = padding.calculateStartPadding(direction),
                    end = padding.calculateEndPadding(direction),
                    top = padding.calculateTopPadding(),
                    bottom = padding.calculateBottomPadding(),
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                Modifier.widthIn(max = SETTINGS_MAX_WIDTH).fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                Column {
                    SettingsGroupLabel(stringResource(R.string.dictionary_group_lookup))
                    SettingsCard {
                        SettingsSwitchRow(
                            icon = "Globe",
                            title = stringResource(R.string.dictionary_online),
                            summary = null,
                            checked = state.onlineLookup,
                            onChange = onOnlineLookup,
                        )
                    }
                }

                Column {
                    SettingsGroupLabel(stringResource(R.string.dictionary_group_installed))
                    SettingsCard {
                        if (state.installed.isEmpty() && state.tasks.isEmpty()) {
                            Text(
                                stringResource(R.string.dictionary_none),
                                modifier = SettingsRowPadding,
                                style = TextStyle(fontFamily = OttershelfFonts.Sans, fontSize = 14.sp),
                                color = colors.mutedForeground,
                            )
                        }
                        var first = true
                        state.tasks.forEach { task ->
                            if (!first) SettingsDivider()
                            first = false
                            TaskRow(task, onCancel = { onCancel(task.key) })
                        }
                        state.installed.forEach { dictionary ->
                            // A dictionary being downloaded again shows as its download.
                            if (state.tasks.any { it.key == dictionary.key }) return@forEach
                            if (!first) SettingsDivider()
                            first = false
                            InstalledRow(dictionary, onDelete = { deleting = dictionary.id })
                        }
                    }
                }

                Column {
                    SettingsGroupLabel(stringResource(R.string.dictionary_group_add))
                    SettingsCard {
                        SettingsNavRow(
                            icon = "BookA",
                            title = stringResource(R.string.dictionary_wiktionary),
                            summary = null,
                            onClick = { onOpenCatalog(DictionarySource.Wiktionary) },
                        )
                        SettingsDivider()
                        SettingsNavRow(
                            icon = "Languages",
                            title = stringResource(R.string.dictionary_freedict),
                            summary = null,
                            onClick = { onOpenCatalog(DictionarySource.FreeDict) },
                        )
                        SettingsDivider()
                        SettingsNavRow(
                            icon = "FileUp",
                            title = stringResource(R.string.dictionary_import),
                            summary = null,
                            onClick = onImport,
                            chevron = false,
                            enabled = state.tasks.none { it.key == DictionaryTask.IMPORT && it.state !is DictionaryTask.State.Failed },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InstalledRow(dictionary: InstalledDictionary, onDelete: () -> Unit) {
    val context = LocalContext.current
    val words = pluralStringResource(
        R.plurals.dictionary_words,
        dictionary.entries.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
        NumberFormat.getIntegerInstance().format(dictionary.entries),
    )
    DictionaryRow(
        icon = iconOf(dictionary.source),
        title = dictionary.name,
        summary = stringResource(R.string.dictionary_installed_summary, words, Formatter.formatShortFileSize(context, dictionary.bytes)),
    ) {
        IconButton(onClick = onDelete) {
            LucideIcon("Trash", contentDescription = stringResource(R.string.dictionary_delete), tint = OttershelfTheme.colors.mutedForeground, size = 18.dp)
        }
    }
}

@Composable
private fun TaskRow(task: DictionaryTask, onCancel: () -> Unit) {
    val colors = OttershelfTheme.colors
    val state = task.state
    val failed = state is DictionaryTask.State.Failed
    DictionaryRow(
        icon = if (failed) "CircleAlert" else if (task.key == DictionaryTask.IMPORT) "FileUp" else "Download",
        title = task.title.ifEmpty { stringResource(R.string.dictionary_imported) },
        summary = taskStatus(state),
        danger = failed,
        progress = (state as? DictionaryTask.State.Downloading)?.progress,
    ) {
        IconButton(onClick = onCancel) {
            LucideIcon(
                "X",
                contentDescription = stringResource(if (failed) R.string.dictionary_dismiss else R.string.common_cancel),
                tint = colors.mutedForeground,
                size = 18.dp,
            )
        }
    }
}

@Composable
internal fun taskStatus(state: DictionaryTask.State): String = when (state) {
    is DictionaryTask.State.Downloading ->
        state.progress?.let { stringResource(R.string.dictionary_downloading, (it * 100).toInt()) } ?: stringResource(R.string.dictionary_downloading_unknown)
    DictionaryTask.State.Installing -> stringResource(R.string.dictionary_installing)
    is DictionaryTask.State.Failed -> stringResource(
        when (state.reason) {
            Failure.Network -> R.string.dictionary_failed_network
            Failure.Damaged -> R.string.dictionary_failed_damaged
            Failure.Storage -> R.string.dictionary_failed_storage
            Failure.NoDictionary -> R.string.dictionary_failed_no_dictionary
            Failure.Unsupported -> R.string.dictionary_failed_unsupported
            Failure.Other -> R.string.dictionary_failed_other
        },
    )
}

private fun iconOf(source: DictionarySource) = when (source) {
    DictionarySource.Wiktionary -> "BookA"
    DictionarySource.FreeDict -> "Languages"
    DictionarySource.Imported -> "BookOpenText"
}

/** A settings row with an icon, a title, a dim [summary], an optional progress bar, and [trailing] at the end. */
@Composable
internal fun DictionaryRow(
    icon: String,
    title: String,
    summary: String?,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
    progress: Float? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable () -> Unit = {},
) {
    val colors = OttershelfTheme.colors
    val accent = if (danger) colors.destructive else colors.primary
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier.size(32.dp).background(accent.atAlpha(0.15f), OttershelfTheme.radii.lgShape),
            contentAlignment = Alignment.Center,
        ) {
            LucideIcon(icon, contentDescription = null, tint = accent, size = 16.dp)
        }
        Column(Modifier.weight(1f)) {
            SettingsLabel(title)
            if (!summary.isNullOrEmpty()) {
                Text(
                    summary,
                    modifier = Modifier.padding(top = 2.dp),
                    style = TextStyle(fontFamily = OttershelfFonts.Sans, fontSize = 12.sp, lineHeight = 17.sp),
                    color = if (danger) colors.destructive else colors.mutedForeground,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (progress != null) {
                PillProgressBar(progress, Modifier.padding(top = 6.dp), height = 4.dp)
            }
        }
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { trailing() }
    }
}
