package io.github.ottershelf.feature.book

import io.github.ottershelf.core.model.BookDetail
import io.github.ottershelf.core.model.BookFile
import io.github.ottershelf.core.model.LinkedBook
import io.github.ottershelf.core.model.LinkedProgress
import org.junit.Assert.assertEquals
import org.junit.Test

class EditionsTest {

    private fun e(
        id: Long,
        library: String = "Books",
        formats: List<String> = listOf("epub"),
        lead: Boolean = false,
        name: String? = null,
        publisher: String? = null,
        year: Int? = null,
        narrators: List<String> = emptyList(),
        lastReadAt: String? = null,
        finished: Boolean = false,
    ) = LinkedBook(
        bookId = id, libraryName = library, formats = formats, isLead = lead, editionName = name,
        publisher = publisher, publishedYear = year, narrators = narrators, lastReadAt = lastReadAt,
        progress = if (finished) LinkedProgress(100.0, true) else null,
    )

    @Test
    fun labelsFollowTheWebsOrder() {
        assertEquals("Full Cast", Editions.label(e(1, name = " Full Cast ", narrators = listOf("N"), formats = listOf("m4b"))))
        assertEquals("Stephen Fry", Editions.label(e(1, narrators = listOf(" ", "Stephen Fry"), formats = listOf("m4b", "mp3"))))
        assertEquals("Penguin · 2004", Editions.label(e(1, narrators = listOf("N"), formats = listOf("m4b", "epub"), publisher = "Penguin", year = 2004)))
        assertEquals("Penguin", Editions.label(e(1, publisher = "Penguin")))
        assertEquals("1999", Editions.label(e(1, year = 1999)))
        assertEquals("Audio", Editions.label(e(1, library = "Audio")))
    }

    @Test
    fun namesThatWouldMatchGetTheirLibrary() {
        val labels = Editions.labels(listOf(e(1, "Main", publisher = "Penguin"), e(2, "Kids", publisher = "penguin"), e(3, "Main")))
        assertEquals("Penguin · Main", labels[1])
        assertEquals("penguin · Kids", labels[2])
        assertEquals("Main", labels[3])
    }

    @Test
    fun orderIsMainThenReadThenFinishedThenEbooksNewestFirst() {
        val sorted = Editions.sorted(
            listOf(
                e(1, formats = listOf("m4b"), year = 2020),
                e(2, year = 2001),
                e(3, finished = true),
                e(4, lastReadAt = "2026-01-01T00:00:00Z"),
                e(5, lastReadAt = "2026-03-01T00:00:00Z"),
                e(6, lead = true),
                e(7, year = 2010),
                e(8),
            ),
        )
        assertEquals(listOf(6L, 5L, 4L, 3L, 7L, 2L, 8L, 1L), sorted.map { it.bookId })
    }

    @Test
    fun aBooksOtherEditionsLeaveItOut() {
        val book = BookDetail(
            id = 10, libraryName = "Main", publisher = "Penguin",
            files = listOf(BookFile(1, "EPUB")),
            linkedBooks = listOf(e(11, "Kids", publisher = "Penguin"), e(12, "Audio", formats = listOf("m4b"), narrators = listOf("N"), lead = true)),
        )
        val others = Editions.others(book)
        assertEquals(listOf(12L, 11L), others.map { it.first.bookId })
        assertEquals(listOf("N", "Penguin · Kids"), others.map { it.second })
        assertEquals(emptyList<Pair<LinkedBook, String>>(), Editions.others(book.copy(linkedBooks = emptyList())))
    }
}
