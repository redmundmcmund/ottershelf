package io.github.ottershelf.feature.book

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ottershelf.R
import io.github.ottershelf.core.model.BookDetail
import io.github.ottershelf.core.model.LinkedBook
import io.github.ottershelf.ui.components.BookCover
import io.github.ottershelf.ui.theme.OttershelfTheme
import java.time.Instant

/**
 * A book's other editions as BookOrbit lists them (packages/types book-link.ts): each named by
 * [labels], in [sorted] order, the same on every edition's page.
 */
object Editions {
    private const val SEPARATOR = " · "
    private val AUDIO = setOf("m4b", "mp3", "m4a", "opus", "ogg", "flac")

    private fun audioOnly(formats: List<String>) = formats.isNotEmpty() && formats.all { it.lowercase() in AUDIO }

    /** One edition's own name: its edition name, the narrator of an audiobook, publisher and year, else its library. */
    fun label(e: LinkedBook): String {
        e.editionName?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val narrator = e.narrators.firstOrNull { it.isNotBlank() }?.trim()
        if (narrator != null && audioOnly(e.formats)) return narrator
        val publisher = e.publisher?.trim()?.takeIf { it.isNotEmpty() }
        val year = e.publishedYear
        return when {
            publisher != null && year != null -> "$publisher$SEPARATOR$year"
            publisher != null -> publisher
            year != null -> year.toString()
            else -> e.libraryName
        }
    }

    /** Each edition's name, with its library added where two would read the same. */
    fun labels(editions: List<LinkedBook>): Map<Long, String> {
        val bases = editions.map(::label)
        val counts = bases.groupingBy { it.lowercase() }.eachCount()
        return editions.zip(bases).associate { (e, base) ->
            val collides = (counts[base.lowercase()] ?: 0) > 1 && base != e.libraryName
            e.bookId to if (collides) "$base$SEPARATOR${e.libraryName}" else base
        }
    }

    /**
     * The main edition, then the ones read, most recently first, then ones finished without a
     * reading to date them, then ebooks before audiobooks, newest first.
     */
    fun sorted(editions: List<LinkedBook>): List<LinkedBook> {
        fun readRank(e: LinkedBook) = if (e.lastReadAt != null) 0 else if (e.progress?.finished == true) 1 else 2
        fun readAt(e: LinkedBook) = e.lastReadAt?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
        return editions.sortedWith { a, b ->
            when {
                a.isLead != b.isLead -> if (a.isLead) -1 else 1
                readRank(a) != readRank(b) -> readRank(a) - readRank(b)
                readAt(a) != null && readAt(b) != null && readAt(a) != readAt(b) -> readAt(b)!!.compareTo(readAt(a)!!)
                audioOnly(a.formats) != audioOnly(b.formats) -> if (audioOnly(a.formats)) 1 else -1
                a.publishedYear != b.publishedYear -> when {
                    a.publishedYear == null -> 1
                    b.publishedYear == null -> -1
                    else -> b.publishedYear.compareTo(a.publishedYear)
                }
                else -> a.bookId.compareTo(b.bookId)
            }
        }
    }

    /** [book]'s other editions in order, each with its name (names are told apart among all, this book's included). */
    fun others(book: BookDetail): List<Pair<LinkedBook, String>> {
        val others = book.linkedBooks.filter { it.bookId != book.id }
        if (others.isEmpty()) return emptyList()
        val self = book.linkSelf ?: LinkedBook(
            bookId = book.id,
            libraryId = book.libraryId,
            libraryName = book.libraryName.orEmpty(),
            title = book.title,
            formats = book.files.mapNotNull { it.format?.lowercase() }.distinct(),
            editionName = book.editionName,
            publisher = book.publisher,
            publishedYear = book.publishedYear,
        )
        val names = labels(listOf(self) + others)
        return sorted(others).map { it to (names[it.bookId] ?: it.libraryName) }
    }
}

/** "Other editions": a row of covers, each named, that opens that edition's page. */
@Composable
internal fun OtherEditions(book: BookDetail, cover: (LinkedBook) -> Any?, onOpen: (Long) -> Unit) {
    val editions = Editions.others(book)
    if (editions.isEmpty()) return
    val colors = OttershelfTheme.colors
    Column(Modifier.padding(top = 24.dp)) {
        Text(
            stringResource(R.string.book_other_editions),
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = colors.foreground,
        )
        Row(
            Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            editions.forEach { (edition, name) ->
                Column(
                    Modifier
                        .width(EDITION_WIDTH)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button) { onOpen(edition.bookId) },
                ) {
                    BookCover(
                        model = cover(edition),
                        title = edition.title,
                        modifier = Modifier.size(EDITION_WIDTH, EDITION_WIDTH * 1.5f),
                    )
                    Text(
                        name,
                        modifier = Modifier.padding(top = 6.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.foreground,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    edition.formats.firstOrNull()?.let {
                        Text(
                            it.uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.mutedForeground,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

private val EDITION_WIDTH = 88.dp
