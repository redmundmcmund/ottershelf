package io.github.ottershelf.feature.nextread

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ottershelf.R
import io.github.ottershelf.feature.seriesnext.CloseButton
import io.github.ottershelf.feature.seriesnext.CompactButton
import io.github.ottershelf.feature.seriesnext.EndSurface
import io.github.ottershelf.ui.components.AccentButton
import io.github.ottershelf.ui.components.BookCover
import io.github.ottershelf.ui.components.DashCard
import io.github.ottershelf.ui.components.SecondaryButton
import io.github.ottershelf.ui.components.belowStatusBar
import io.github.ottershelf.ui.icons.LucideIcon
import io.github.ottershelf.ui.nav.Route
import io.github.ottershelf.ui.theme.OttershelfTheme

/**
 * "Your next read": a few covers from the user's Want to read list, how many there are, Choose (the
 * whole list in a sheet) and Spin (the cover wheel, with two books or more). Nothing until the list is
 * in, and nothing when it is empty or [visible] is false. [onOpen]: a book's reader or page.
 * [compact]: the reader's last page (the end-of-book card's surface and buttons, with Close: [onClose]).
 */
@Composable
fun NextReadCard(
    ui: NextReadUi,
    onOpen: (Route) -> Unit,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
    compact: Boolean = false,
    onClose: () -> Unit = {},
    /** Over the card's content (not [compact]): the Dashboard's Finished line. */
    header: (@Composable () -> Unit)? = null,
) {
    val books = (ui.state as? NextReadState.Books)?.books.orEmpty()
    var choosing by rememberSaveable { mutableStateOf(false) }
    var spinning by rememberSaveable { mutableStateOf(false) }
    // The last list shown stays while the card folds away.
    val last = remember { arrayOf(books) }
    if (books.isNotEmpty()) last[0] = books
    val shown = last[0]

    AnimatedVisibility(
        visible = visible && books.isNotEmpty(),
        modifier = modifier,
        enter = if (compact) slideInVertically { it / 2 } + fadeIn() else expandVertically() + fadeIn(),
        exit = if (compact) slideOutVertically { it / 2 } + fadeOut() else shrinkVertically() + fadeOut(),
    ) {
        if (compact) {
            NextReadEndCardContent(shown, onChoose = { choosing = true }, onSpin = { spinning = true }, onClose = onClose)
        } else {
            NextReadCardContent(shown, onChoose = { choosing = true }, onSpin = { spinning = true }, header = header)
        }
    }

    if (choosing && books.isNotEmpty()) {
        WantToReadSheet(books, onDismiss = { choosing = false }, onPick = { choosing = false; onOpen(ui.detailsRoute(it)) })
    }
    if (spinning && books.size >= Wheel.MIN_SLICES) {
        CoverWheelDialog(
            books = books,
            byLength = (ui.state as? NextReadState.Books)?.byLength == true,
            onDismiss = { spinning = false },
            onRead = { book -> ui.readRoute(book)?.let { spinning = false; onOpen(it) } },
            onDetails = { book -> spinning = false; onOpen(ui.detailsRoute(book)) },
        )
    }
}

/**
 * The Dashboard's card for [book], finished somewhere else: "Finished <title>" and Close over the
 * Want to read list ([ui]). Opening a book from it, or Close, is [onDone] (it isn't offered again).
 */
@Composable
fun FinishedNextReadCard(book: FinishedBook, ui: NextReadUi, onOpen: (Route) -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier) {
    NextReadCard(
        ui,
        onOpen = {
            onDone()
            onOpen(it)
        },
        modifier = modifier,
        header = { FinishedHeader(book, onClose = onDone) },
    )
}

/** Stateless: the Finished line, the book's cover, its title and Close. */
@Composable
fun FinishedHeader(book: FinishedBook, onClose: () -> Unit) {
    val colors = OttershelfTheme.colors
    val title = book.title ?: stringResource(R.string.nextread_untitled)
    Row(verticalAlignment = Alignment.CenterVertically) {
        BookCover(model = book.cover, title = book.title, seed = book.title ?: book.bookId.toString(), modifier = Modifier.width(28.dp))
        Text(
            text = stringResource(R.string.nextread_finished, title),
            modifier = Modifier.weight(1f).padding(start = 12.dp),
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = colors.foreground,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        CloseButton(onClose, Modifier.padding(start = 4.dp))
    }
}

/** Stateless: the reader's end-of-book card for [books] (at least one). */
@Composable
fun NextReadEndCardContent(books: List<WantToReadBook>, onChoose: () -> Unit, onSpin: () -> Unit, onClose: () -> Unit) {
    EndSurface {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CoverFan(books.take(3), width = 36.dp)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Eyebrow()
                    CountLine(books.size, Modifier.padding(top = 2.dp))
                }
                CloseButton(onClose, Modifier.padding(start = 4.dp))
            }
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                val choose = stringResource(R.string.nextread_choose)
                CompactButton(choose, accent = false, onClick = onChoose, onClickLabel = choose)
                if (books.size >= Wheel.MIN_SLICES) {
                    val spin = stringResource(R.string.nextread_spin)
                    CompactButton(spin, accent = true, onClick = onSpin, onClickLabel = spin, icon = "Dices")
                }
            }
        }
    }
}

@Composable
private fun Eyebrow() {
    val colors = OttershelfTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        LucideIcon("BookMarked", contentDescription = null, tint = colors.primary, size = 13.dp)
        Spacer(Modifier.width(6.dp))
        Text(
            text = stringResource(R.string.nextread_eyebrow).uppercase(LocalConfiguration.current.locales[0]),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp),
            color = colors.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CountLine(count: Int, modifier: Modifier = Modifier) {
    Text(
        text = pluralStringResource(R.plurals.nextread_count, count, count),
        modifier = modifier,
        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold, lineHeight = 20.sp),
        color = OttershelfTheme.colors.foreground,
    )
}

/** Stateless: the card for [books] (at least one). */
@Composable
fun NextReadCardContent(
    books: List<WantToReadBook>,
    onChoose: () -> Unit,
    onSpin: () -> Unit,
    modifier: Modifier = Modifier,
    header: (@Composable () -> Unit)? = null,
) {
    DashCard(modifier.widthIn(max = CARD_MAX_WIDTH).fillMaxWidth(), contentPadding = PaddingValues(12.dp)) {
        header?.let {
            it()
            HorizontalDivider(Modifier.padding(vertical = 12.dp), color = OttershelfTheme.colors.border)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            CoverFan(books.take(3))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Eyebrow()
                CountLine(books.size, Modifier.padding(top = 4.dp))
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (books.size >= Wheel.MIN_SLICES) {
                        AccentButton(stringResource(R.string.nextread_spin), onClick = onSpin, icon = "Dices")
                    }
                    SecondaryButton(stringResource(R.string.nextread_choose), onClick = onChoose)
                }
            }
        }
    }
}

/** Up to three covers, fanned. */
@Composable
private fun CoverFan(books: List<WantToReadBook>, width: Dp = 48.dp) {
    val colors = OttershelfTheme.colors
    val shape = RoundedCornerShape(OttershelfTheme.radii.sm)
    Box {
        books.asReversed().forEachIndexed { reversed, book ->
            val i = books.size - 1 - reversed
            BookCover(
                model = book.cover,
                title = book.title,
                authors = book.authors,
                seed = book.title ?: book.bookId.toString(),
                modifier = Modifier
                    .padding(start = 14.dp * i, top = 4.dp * i)
                    .width(width - 4.dp * i)
                    .border(1.dp, colors.background, shape),
                shape = shape,
            )
        }
    }
}

/** Every book on Want to read, as covers; tapping one opens its page. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WantToReadSheet(books: List<WantToReadBook>, onDismiss: () -> Unit, onPick: (WantToReadBook) -> Unit) {
    val colors = OttershelfTheme.colors
    ModalBottomSheet(
        modifier = Modifier.belowStatusBar(),
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.card,
    ) {
        Text(
            stringResource(R.string.nextread_sheet_title),
            modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 12.dp),
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
            color = colors.foreground,
        )
        LazyVerticalGrid(
            columns = GridCells.Adaptive(96.dp),
            modifier = Modifier.fillMaxWidth().navigationBarsPadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(books, key = { it.bookId }) { book ->
                val title = book.title ?: stringResource(R.string.nextread_untitled)
                Column(
                    Modifier
                        .clip(RoundedCornerShape(OttershelfTheme.radii.md))
                        .clickable(role = Role.Button, onClickLabel = stringResource(R.string.nextread_details_desc, title)) { onPick(book) },
                ) {
                    BookCover(
                        model = book.cover,
                        title = book.title,
                        authors = book.authors,
                        seed = book.title ?: book.bookId.toString(),
                        modifier = Modifier.fillMaxWidth(),
                        requestWidth = 120.dp,
                    )
                    Text(
                        title,
                        modifier = Modifier.padding(top = 6.dp),
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = colors.foreground,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private val CARD_MAX_WIDTH = 448.dp
