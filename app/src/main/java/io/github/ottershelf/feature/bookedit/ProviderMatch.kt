package io.github.ottershelf.feature.bookedit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ottershelf.R
import io.github.ottershelf.ui.components.AccentButton
import io.github.ottershelf.ui.components.CardTitle
import io.github.ottershelf.ui.components.DashCard
import io.github.ottershelf.ui.components.EmptyState
import io.github.ottershelf.ui.components.ErrorState
import io.github.ottershelf.ui.components.FittedCoverImage
import io.github.ottershelf.ui.components.belowStatusBar
import io.github.ottershelf.ui.icons.LucideIcon
import io.github.ottershelf.ui.theme.OttershelfTheme

/*
 * Filling the full editor's form from the metadata providers the server uses (the web's Auto-fill
 * and its metadata search): the card with both actions, and the "Find a match" sheet.
 */

/** The full editor's card: Auto-fill, Find a match, and what the last one did. */
@Composable
internal fun ProvidersCard(state: BookEditUiState, actions: BookEditActions) {
    val enabled = state.fillEnabled
    DashCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(16.dp)) {
        CardTitle(stringResource(R.string.bookedit_providers), icon = "Sparkles")
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                CoverAction(
                    "RefreshCw",
                    stringResource(if (state.autoFilling) R.string.bookedit_auto_filling else R.string.bookedit_auto_fill),
                    actions.onAutoFill,
                    enabled,
                    busy = state.autoFilling,
                )
            }
            Box(Modifier.weight(1f)) {
                CoverAction("Search", stringResource(R.string.bookedit_find_match), actions.onFindMatch, enabled)
            }
        }
        state.fillMessage?.let { FillMessageLine(it, state, Modifier.padding(top = 12.dp)) }
    }
}

@Composable
private fun FillMessageLine(message: FillMessage, state: BookEditUiState, modifier: Modifier = Modifier) {
    val colors = OttershelfTheme.colors
    fun names(keys: List<String>) = keys.distinct().joinToString(", ") { state.providerLabel(it) }
    val (icon, text, tint) = when (message) {
        is FillMessage.Filled -> {
            val filled = if (message.count == 0) stringResource(R.string.bookedit_filled_none)
            else pluralStringResource(R.plurals.bookedit_filled, message.count, message.count)
            val from = names(message.providers).takeIf { it.isNotEmpty() }?.let { stringResource(R.string.bookedit_filled_from, it) }
            val skipped = message.skipped.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.bookedit_filled_locked, it, it) }
            Triple("CircleCheckBig", listOfNotNull(filled, from, skipped).joinToString(" "), colors.success)
        }
        is FillMessage.NothingNew -> Triple(
            "Info",
            names(message.providers).takeIf { it.isNotEmpty() }?.let { stringResource(R.string.bookedit_fill_nothing_new_from, it) }
                ?: stringResource(R.string.bookedit_fill_nothing_new),
            colors.mutedForeground,
        )
        is FillMessage.Empty -> Triple(
            "Info",
            stringResource(
                when (message.reason) {
                    "no_active_providers" -> R.string.bookedit_fill_no_providers
                    "providers_throttled" -> R.string.bookedit_fill_throttled
                    "no_candidates" -> R.string.bookedit_fill_no_candidates
                    "no_resolved_fields" -> R.string.bookedit_fill_no_fields
                    "no_existing_provider_ids" -> R.string.bookedit_fill_no_ids
                    else -> R.string.bookedit_fill_nothing_new
                },
            ),
            colors.mutedForeground,
        )
        is FillMessage.Failed -> Triple("TriangleAlert", stringResource(R.string.bookedit_fill_failed, errorText(message.error)), colors.destructive)
    }
    Row(modifier, verticalAlignment = Alignment.Top) {
        LucideIcon(icon, contentDescription = null, tint = tint, size = 16.dp, modifier = Modifier.padding(top = 2.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = if (tint == colors.success) colors.foreground else tint)
    }
}

/** The sheet's callbacks (none in screenshots). */
internal class MatchActions(
    val onTitle: (String) -> Unit = {},
    val onAuthor: (String) -> Unit = {},
    val onIsbn: (String) -> Unit = {},
    val onSearch: () -> Unit = {},
    val onPick: (MatchCandidate) -> Unit = {},
    val onUnpick: () -> Unit = {},
    val onToggle: (LockGroup) -> Unit = {},
    val onToggleCover: () -> Unit = {},
    val onApply: () -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MatchSheet(state: BookEditUiState, actions: MatchActions, onDismiss: () -> Unit) {
    ModalBottomSheet(
        modifier = Modifier.belowStatusBar(),
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = OttershelfTheme.colors.card,
    ) {
        MatchContent(state, actions)
    }
}

/**
 * Find a match: the title, author and ISBN to search for (the form's), then the providers'
 * candidates as they come; a tap shows what that one would change, each part ticked unless locked.
 */
@Composable
internal fun MatchContent(state: BookEditUiState, actions: MatchActions = MatchActions()) {
    val search = state.matchSearch ?: return
    val picked = search.picked
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
        if (picked == null) MatchSearchPart(state, search, actions) else MatchPickedPart(state, search, picked, actions)
    }
}

@Composable
private fun MatchSearchPart(state: BookEditUiState, search: MatchSearchUi, actions: MatchActions) {
    val colors = OttershelfTheme.colors
    Text(stringResource(R.string.bookedit_match_title), style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = colors.foreground)
    val go = KeyboardActions(onSearch = { actions.onSearch() })
    OutlinedTextField(
        value = search.title,
        onValueChange = actions.onTitle,
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        placeholder = { Text(stringResource(R.string.bookedit_search_book_title)) },
        leadingIcon = { LucideIcon("BookOpen", contentDescription = null, tint = colors.mutedForeground, size = 18.dp) },
        singleLine = true,
        shape = RoundedCornerShape(OttershelfTheme.radii.md),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Search),
        keyboardActions = go,
    )
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = search.author,
            onValueChange = actions.onAuthor,
            modifier = Modifier.weight(1f),
            placeholder = { Text(stringResource(R.string.bookedit_search_author), maxLines = 1) },
            leadingIcon = { LucideIcon("User", contentDescription = null, tint = colors.mutedForeground, size = 18.dp) },
            singleLine = true,
            shape = RoundedCornerShape(OttershelfTheme.radii.md),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Search),
            keyboardActions = go,
        )
        OutlinedTextField(
            value = search.isbn,
            onValueChange = actions.onIsbn,
            modifier = Modifier.width(150.dp),
            placeholder = { Text(stringResource(R.string.bookedit_match_isbn), maxLines = 1) },
            singleLine = true,
            shape = RoundedCornerShape(OttershelfTheme.radii.md),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Search),
            keyboardActions = go,
        )
    }
    val canSearch = search.title.isNotBlank() || search.author.isNotBlank() || search.isbn.isNotBlank()
    AccentButton(
        stringResource(R.string.bookedit_search),
        onClick = actions.onSearch,
        icon = "Search",
        enabled = canSearch,
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
    )
    val results = search.results.orEmpty()
    val area = Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 200.dp, max = 560.dp)
    when {
        search.error != null && results.isEmpty() -> Box(area, contentAlignment = Alignment.Center) {
            ErrorState(actions.onSearch, message = stringResource(R.string.bookedit_search_failed, errorText(search.error)))
        }
        results.isEmpty() && search.searching -> Box(area, contentAlignment = Alignment.Center) { Spinner(stringResource(R.string.bookedit_searching)) }
        results.isEmpty() && search.results != null -> Box(area, contentAlignment = Alignment.Center) {
            EmptyState(stringResource(R.string.bookedit_match_none), icon = "SearchX")
        }
        results.isNotEmpty() -> LazyColumn(area, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(results) { c -> CandidateRow(state, c, actions.onPick) }
            if (search.searching) item {
                Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Spinner(null, size = 16.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.bookedit_match_more), style = MaterialTheme.typography.bodyMedium, color = colors.mutedForeground)
                }
            }
        }
    }
}

/** A candidate: its cover, title, authors, and the provider, year and series. */
@Composable
private fun CandidateRow(state: BookEditUiState, candidate: MatchCandidate, onPick: (MatchCandidate) -> Unit) {
    val colors = OttershelfTheme.colors
    val shape = RoundedCornerShape(OttershelfTheme.radii.md)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.background)
            .border(1.dp, colors.border, shape)
            .clickable(role = Role.Button) { onPick(candidate) }
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CandidateCover(candidate, 44.dp)
        Spacer(Modifier.width(12.dp))
        CandidateText(state, candidate.data, Modifier.weight(1f))
        LucideIcon("ChevronRight", contentDescription = null, tint = colors.mutedForeground, size = 18.dp)
    }
}

@Composable
private fun CandidateText(state: BookEditUiState, data: ProviderMetadata, modifier: Modifier = Modifier) {
    val colors = OttershelfTheme.colors
    Column(modifier) {
        Text(
            data.shownTitle ?: stringResource(R.string.bookedit_match_untitled),
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
            color = colors.foreground,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        data.authors?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() }?.let {
            Text(it.joinToString(", "), style = MaterialTheme.typography.bodyMedium, color = colors.mutedForeground, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val series = data.seriesName?.takeIf { it.isNotBlank() }?.let { name -> listOfNotNull(name, data.seriesIndex?.takeIf { it.isNotBlank() }).joinToString(" #") }
        val line = listOfNotNull(state.providerLabel(data.provider).takeIf { it.isNotEmpty() }, data.year?.toString(), series).joinToString(" · ")
        if (line.isNotEmpty()) {
            Text(line, style = MaterialTheme.typography.bodySmall, color = colors.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun CandidateCover(candidate: MatchCandidate, width: Dp) {
    val colors = OttershelfTheme.colors
    val shape = RoundedCornerShape(OttershelfTheme.radii.sm)
    Box(Modifier.size(width, width * 1.5f).clip(shape).background(colors.coverSurface), contentAlignment = Alignment.Center) {
        var failed by remember(candidate.preview) { mutableStateOf(false) }
        if (candidate.preview == null || failed) {
            LucideIcon("BookOpen", contentDescription = null, tint = colors.mutedForeground, size = 18.dp)
        } else {
            FittedCoverImage(candidate.preview, contentDescription = null, modifier = Modifier.matchParentSize(), onError = { failed = true })
        }
    }
}

@Composable
private fun MatchPickedPart(state: BookEditUiState, search: MatchSearchUi, picked: MatchCandidate, actions: MatchActions) {
    val colors = OttershelfTheme.colors
    Row(
        Modifier
            .clip(RoundedCornerShape(OttershelfTheme.radii.sm))
            .clickable(role = Role.Button, onClick = actions.onUnpick)
            .padding(vertical = 6.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LucideIcon("ChevronLeft", contentDescription = null, tint = colors.primary, size = 18.dp)
        Spacer(Modifier.width(4.dp))
        Text(stringResource(R.string.bookedit_match_back), style = MaterialTheme.typography.labelLarge, color = colors.primary)
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        CandidateCover(picked, 56.dp)
        Spacer(Modifier.width(12.dp))
        CandidateText(state, picked.data, Modifier.weight(1f))
    }
    val changes = state.matchChanges
    val coverOffered = state.matchCoverOffered
    if (changes.isEmpty() && !coverOffered) {
        Text(
            stringResource(R.string.bookedit_match_same),
            modifier = Modifier.padding(top = 16.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.mutedForeground,
        )
        return
    }
    Text(
        stringResource(R.string.bookedit_match_pick_fields),
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
        style = MaterialTheme.typography.labelLarge,
        color = colors.mutedForeground,
    )
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp)) {
        items(changes, key = { it.group.name }) { change ->
            ChangeRow(
                label = fieldLabel(change.group),
                found = change.found,
                now = change.now,
                checked = change.group in search.chosen && !change.locked,
                locked = change.locked,
                onToggle = { actions.onToggle(change.group) },
            )
        }
        if (coverOffered) item(key = "cover") {
            ChangeRow(
                label = stringResource(R.string.bookedit_cover),
                found = null,
                cover = picked,
                now = null,
                checked = search.useCover,
                locked = false,
                onToggle = actions.onToggleCover,
            )
        }
    }
    val count = changes.count { !it.locked && it.group in search.chosen }
    val text = when {
        count > 0 -> pluralStringResource(R.plurals.bookedit_match_use, count, count)
        else -> stringResource(R.string.bookedit_match_use_cover)
    }
    AccentButton(text, onClick = actions.onApply, icon = "Check", enabled = count > 0 || search.useCover, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
}

/** One part of the form the match would change: ticked to take it; the value now under it. [cover]: shown instead of [found]. */
@Composable
private fun ChangeRow(
    label: String,
    found: String?,
    now: String?,
    checked: Boolean,
    locked: Boolean,
    onToggle: () -> Unit,
    cover: MatchCandidate? = null,
) {
    val colors = OttershelfTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(OttershelfTheme.radii.md))
            .clickable(enabled = !locked, role = Role.Checkbox, onClick = onToggle)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = null,
            enabled = !locked,
            modifier = Modifier.padding(horizontal = 4.dp),
            colors = CheckboxDefaults.colors(checkedColor = colors.primary, checkmarkColor = colors.onPrimary),
        )
        Column(Modifier.weight(1f).padding(top = 2.dp, end = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = MaterialTheme.typography.labelLarge, color = colors.mutedForeground)
                if (locked) {
                    Spacer(Modifier.width(6.dp))
                    LucideIcon("Lock", contentDescription = stringResource(R.string.bookedit_locked), tint = colors.mutedForeground, size = 12.dp)
                }
            }
            if (found != null) {
                Text(
                    found,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (locked) colors.mutedForeground else colors.foreground,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (cover != null) Box(Modifier.padding(top = 6.dp)) { CandidateCover(cover, 48.dp) }
            if (now != null) {
                Text(
                    stringResource(R.string.bookedit_match_now, now.ifEmpty { stringResource(R.string.bookedit_match_empty) }),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.mutedForeground,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** A part of the form by name, as its field is labelled. */
@Composable
private fun fieldLabel(group: LockGroup): String = stringResource(
    when (group) {
        LockGroup.TITLE -> R.string.bookedit_field_title
        LockGroup.SUBTITLE -> R.string.bookedit_field_subtitle
        LockGroup.AUTHORS -> R.string.bookedit_field_authors
        LockGroup.SERIES -> R.string.bookedit_field_series
        LockGroup.DESCRIPTION -> R.string.bookedit_field_description
        LockGroup.PUBLISHER -> R.string.bookedit_field_publisher
        LockGroup.PUBLISHED -> R.string.bookedit_field_published
        LockGroup.LANGUAGE -> R.string.bookedit_field_language
        LockGroup.PAGES -> R.string.bookedit_field_pages
        LockGroup.ISBN13 -> R.string.bookedit_field_isbn13
        LockGroup.ISBN10 -> R.string.bookedit_field_isbn10
        LockGroup.GENRES -> R.string.bookedit_field_genres
        LockGroup.TAGS -> R.string.bookedit_field_tags
        LockGroup.COVER -> R.string.bookedit_cover
        LockGroup.COMIC_ISSUE -> R.string.bookedit_field_issue
        LockGroup.COMIC_VOLUME -> R.string.bookedit_field_volume
        LockGroup.COMIC_STORY_ARCS -> R.string.bookedit_field_story_arcs
        LockGroup.COMIC_PENCILLERS -> R.string.bookedit_field_pencillers
        LockGroup.COMIC_INKERS -> R.string.bookedit_field_inkers
        LockGroup.COMIC_COLORISTS -> R.string.bookedit_field_colorists
        LockGroup.COMIC_LETTERERS -> R.string.bookedit_field_letterers
        LockGroup.COMIC_COVER_ARTISTS -> R.string.bookedit_field_cover_artists
        LockGroup.COMIC_CHARACTERS -> R.string.bookedit_field_characters
        LockGroup.COMIC_TEAMS -> R.string.bookedit_field_teams
        LockGroup.COMIC_LOCATIONS -> R.string.bookedit_field_locations
    },
)
