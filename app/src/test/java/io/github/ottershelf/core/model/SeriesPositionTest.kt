package io.github.ottershelf.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SeriesPositionTest {

    @Test
    fun eachUnitReadsAsTheWebWritesIt() {
        assertEquals("#4", seriesPosition("4", null, null))
        assertEquals("#4.5", seriesPosition("04.5", null, null))
        assertEquals("Vol. 3", seriesPosition("3", "volume", null))
        assertEquals("Ch. 93", seriesPosition("093", "chapter", "10"))
        assertEquals("#5", seriesPosition("5", "issue", null))
        assertEquals("v2 #3", seriesPosition("3", "issue", "2.0"))
        assertEquals("#3", seriesPosition("3", "issue", " "))
        assertEquals("#7", seriesPosition("7", "something-new", null))
    }

    @Test
    fun aCardAndABookPage() {
        assertEquals("Vol. 2", BookCard(1, "T", seriesIndex = "2", seriesUnit = "volume").seriesPosition())
        assertNull(BookCard(1, "T").seriesPosition())
        val detail = BookDetail(
            id = 1, seriesId = 8, seriesIndex = "12",
            seriesMemberships = listOf(SeriesMembership(9, "Other", "1", "volume"), SeriesMembership(8, "Main", "12", "chapter")),
        )
        assertEquals("Ch. 12", detail.seriesPosition())
        assertEquals("#12", detail.copy(seriesMemberships = emptyList()).seriesPosition())
    }

    @Test
    fun theRatingShownIsTheHalfWhereThereIsOne() {
        assertEquals(3.5, BookCard(1, "T", rating = 4, ratingExact = 3.5).personalRating)
        assertEquals(4.0, BookCard(1, "T", rating = 4).personalRating)
        assertNull(BookCard(1, "T").personalRating)
    }
}
