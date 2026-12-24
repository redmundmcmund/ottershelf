package io.github.ottershelf.feature.nextread

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.ottershelf.core.model.BookCard
import io.github.ottershelf.core.model.BookFile
import io.github.ottershelf.core.model.ReadStatusInfo
import io.github.ottershelf.feature.book.BookTrackingActions
import io.github.ottershelf.feature.book.BookTrackingUiState
import io.github.ottershelf.feature.book.CelebrationStep
import io.github.ottershelf.feature.book.FinishCelebrationContent
import io.github.ottershelf.feature.wanttoread.BookLength
import io.github.ottershelf.testing.WithFakeCovers
import io.github.ottershelf.testing.captureLightAndDark
import io.github.ottershelf.testing.fakeCover
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Picking the next book from Want to read: the card on the finish celebration, the reader's end-of-book
 * card and the cover wheel,
 * at rest and stopped on a pick. Record with `--tests "*NextReadScreenshotTest"`.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "xxhdpi")
class NextReadScreenshotTest {

    private val titles = listOf(
        "The Left Hand of Darkness", "Piranesi", "A Wizard of Earthsea", "The Dispossessed",
        "Station Eleven", "Circe", "Klara and the Sun", "The Overstory", "Middlemarch",
    )

    private val books = titles.mapIndexed { i, title ->
        val id = i + 1L
        // A couple without a cover, so the generated one shows on its slice.
        val cover = if (i % 4 == 3) null else fakeCover(i + 2)
        WantToReadBook(
            card = BookCard(id, title, authors = listOf("Author $id"), readStatus = ReadStatusInfo("want_to_read"), hasCover = cover != null),
            cover = cover,
            file = BookFile(id * 10, "epub", "primary"),
        )
    }

    @Test
    fun celebration() = captureLightAndDark("nextread/celebration") {
        WithFakeCovers {
            FinishCelebrationContent(
                step = CelebrationStep.Done(days = 12),
                title = "The Lathe of Heaven",
                cover = fakeCover(1),
                tracking = BookTrackingUiState(loading = false),
                actions = BookTrackingActions.None,
            ) {
                NextReadCardContent(books, onChoose = {}, onSpin = {})
            }
        }
    }

    @Test
    fun endOfBook() = captureLightAndDark("nextread/end_of_book") {
        WithFakeCovers {
            Box(Modifier.fillMaxWidth().padding(12.dp)) {
                NextReadEndCardContent(books, onChoose = {}, onSpin = {}, onClose = {})
            }
        }
    }

    @Test
    fun finishedOnHome() = captureLightAndDark("nextread/finished_home") {
        WithFakeCovers {
            Box(Modifier.fillMaxWidth().padding(12.dp)) {
                NextReadCardContent(
                    books,
                    onChoose = {},
                    onSpin = {},
                    header = { FinishedHeader(FinishedBook(BookCard(99, "The Lathe of Heaven"), fakeCover(1)), onClose = {}) },
                )
            }
        }
    }

    @Test
    fun wheel() = captureLightAndDark("nextread/wheel") {
        WithFakeCovers {
            CoverWheelContent(books, onClose = {}, onRead = {}, onDetails = {})
        }
    }

    @Test
    fun wheelLengths() = captureLightAndDark("nextread/wheel_lengths") {
        WithFakeCovers {
            val sized = books.mapIndexed { i, b -> b.copy(length = listOf(BookLength.SHORT, BookLength.STANDARD, BookLength.STANDARD, BookLength.LONG, null)[i % 5]) }
            CoverWheelContent(sized, onClose = {}, onRead = {}, onDetails = {}, byLength = true)
        }
    }

    @Test
    fun wheelPicked() = captureLightAndDark("nextread/wheel_picked") {
        WithFakeCovers {
            // Nine slices of 40°: turned 80° clockwise, slice 7 is under the pointer.
            CoverWheelContent(books, onClose = {}, onRead = {}, onDetails = {}, initialAngle = 80f, initialPick = books[7].bookId)
        }
    }

    @Test
    fun wheelFull() = captureLightAndDark("nextread/wheel_full") {
        WithFakeCovers {
            val many = (0 until Wheel.MAX_SLICES).map { i ->
                val book = books[i % books.size]
                book.copy(card = book.card.copy(id = i + 100L))
            }
            CoverWheelContent(many, onClose = {}, onRead = {}, onDetails = {})
        }
    }

    @Test
    fun wheelTwoBooks()= captureLightAndDark("nextread/wheel_two") {
        WithFakeCovers {
            CoverWheelContent(books.take(2), onClose = {}, onRead = {}, onDetails = {})
        }
    }
}
