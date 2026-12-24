package io.github.ottershelf.feature.nextread

import kotlinx.coroutines.test.runTest
import io.github.ottershelf.core.model.BookCard
import io.github.ottershelf.core.model.BookFile
import io.github.ottershelf.core.model.ReadStatusInfo
import io.github.ottershelf.feature.wanttoread.BookLength
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NextReadTest {

    // --- the wheel ---

    @Test
    fun `at rest slice 0 is under the pointer`() {
        assertEquals(0, Wheel.sliceAt(0f, 6))
    }

    @Test
    fun `turning clockwise brings the slices before it under the pointer`() {
        // Six slices of 60°: turned 60° clockwise, the slice centred at -60° (slice 5) is at the top.
        assertEquals(5, Wheel.sliceAt(60f, 6))
        assertEquals(4, Wheel.sliceAt(120f, 6))
        assertEquals(1, Wheel.sliceAt(-60f, 6))
    }

    @Test
    fun `a slice holds the pointer up to its edges`() {
        assertEquals(0, Wheel.sliceAt(29.9f, 6))
        assertEquals(5, Wheel.sliceAt(30.1f, 6))
        assertEquals(0, Wheel.sliceAt(-29.9f, 6))
        assertEquals(1, Wheel.sliceAt(-30.1f, 6))
    }

    @Test
    fun `whole turns either way change nothing`() {
        for (turns in -3..3) assertEquals(1, Wheel.sliceAt(-80f + 360f * turns, 4))
    }

    @Test
    fun `the next border is the one the turn brings to the pointer`() {
        // Six slices of 60°: at rest the borders are 30° either way.
        assertEquals(30f, Wheel.toNextBorder(0f, 6, 1f), 0.001f)
        assertEquals(30f, Wheel.toNextBorder(0f, 6, -1f), 0.001f)
        assertEquals(5f, Wheel.toNextBorder(25f, 6, 1f), 0.001f)
        assertEquals(55f, Wheel.toNextBorder(25f, 6, -1f), 0.001f)
    }

    @Test
    fun `left against a peg the wheel gets just enough push to coast off it`() {
        // Six slices: at 25° the clockwise border is 5° away, 1° into its 6° zone.
        val push = Wheel.pushOff(25f, 6, entered = 0f)!!
        assertEquals(-(Wheel.DECAY_RATE + Wheel.STOP_SPEED), push, 0.001f)
        // Decaying from there it runs (speed - stop) / rate: the 1° back out of the zone.
        assertEquals(1f, (kotlin.math.abs(push) - Wheel.STOP_SPEED) / Wheel.DECAY_RATE, 0.001f)
        assertEquals(Wheel.DECAY_RATE + Wheel.STOP_SPEED, Wheel.pushOff(-25f, 6, entered = 0f)!!, 0.001f)
    }

    @Test
    fun `clear of a peg, or past one it just crossed, nothing pushes`() {
        assertNull(Wheel.pushOff(20f, 6, entered = 0f))
        assertNull(Wheel.pushOff(0f, 24, entered = 0f))
        assertNull(Wheel.pushOff(25f, 6, entered = -1f))
    }

    @Test
    fun `the pointer bends away from the peg pressing it, more the deeper it is`() {
        assertEquals(-3f, Wheel.bend(25f, 6, entered = 0f), 0.001f)
        assertEquals(3f, Wheel.bend(-25f, 6, entered = 0f), 0.001f)
        assertEquals(0f, Wheel.bend(20f, 6, entered = 0f), 0.001f)
        // The peg it crossed to get into this slice has passed: it presses nothing.
        assertEquals(0f, Wheel.bend(25f, 6, entered = -1f), 0.001f)
        // Thin slices catch closer to the border.
        assertEquals(4.5f, Wheel.catchZone(24), 0.001f)
    }

    @Test
    fun `a long list puts a random handful on the wheel`() {
        val books = (1..30).toList()
        assertEquals(books.take(5), Wheel.slices(books.take(5)))
        val picked = Wheel.slices(books) { it.reversed() }
        assertEquals(Wheel.MAX_SLICES, picked.size)
        assertEquals(30, picked.first())
    }

    @Test
    fun `a flick spins at least a few turns, at most so many, its own way`() {
        assertNull(Wheel.spinSpeed(20f))
        assertEquals(Wheel.MIN_SPEED, Wheel.spinSpeed(200f))
        assertEquals(-Wheel.MIN_SPEED, Wheel.spinSpeed(-200f))
        assertEquals(1500f * Wheel.FLICK_GAIN, Wheel.spinSpeed(1500f))
        assertEquals(-Wheel.MAX_SPEED, Wheel.spinSpeed(-90_000f))
    }

    @Test
    fun `flicks on a turning wheel build its speed up`() {
        var speed = 2000f
        repeat(3) { speed = Wheel.boost(speed, 600f)!! }
        assertEquals(2000f + 3 * 600f * Wheel.FLICK_GAIN, speed, 0.001f)
        assertEquals(Wheel.MAX_BOOSTED, Wheel.boost(8000f, 2000f))
        assertEquals(-Wheel.MAX_BOOSTED, Wheel.boost(-8000f, -2000f))
    }

    @Test
    fun `a flick against the turn brakes it, a touch leaves it`() {
        assertEquals(500f, Wheel.boost(2000f, -600f)!!, 0.001f)
        assertNull(Wheel.boost(2000f, 30f))
    }

    @Test
    fun `a wheel nearly out of momentum is caught at the next peg and thrown back`() {
        // Six slices: the border is 30° ahead and its catch zone starts 6° before it, at 24°.
        // At 30°/s the wheel reaches 24° at 30 - 0.84 × 24 ≈ 9.8°/s: too slow to pass.
        val c = Wheel.caught(0f, 30f, 6)!!
        assertEquals(28.2f, c.at, 0.01f)
        assertEquals(30f - Wheel.DECAY_RATE * 28.2f, c.speedAt, 0.01f)
        assertEquals(Wheel.sliceAt(0f, 6), Wheel.sliceAt(c.at, 6))
    }

    @Test
    fun `thrown back with what it has left, it coasts to a stop in its slice`() {
        val c = Wheel.caught(0f, 30f, 6)!!
        val back = -c.speedAt * Wheel.RESTITUTION
        // Not enough to reach the peg behind it, 60° back.
        assertNull(Wheel.caught(c.at, back, 6))
        val stop = c.at + back / kotlin.math.abs(back) * (kotlin.math.abs(back) - Wheel.STOP_SPEED) / Wheel.DECAY_RATE
        assertEquals(Wheel.sliceAt(0f, 6), Wheel.sliceAt(stop, 6))
    }

    @Test
    fun `turning the other way it's caught the other way`() {
        val c = Wheel.caught(0f, -30f, 6)!!
        assertEquals(-28.2f, c.at, 0.01f)
        assertTrue(c.speedAt < 0f)
    }

    @Test
    fun `a fast spin is caught at the peg where its speed runs out`() {
        val c = Wheel.caught(0f, 3000f, 6)!!
        assertTrue(kotlin.math.abs(c.speedAt) < Wheel.PASS_SPEED)
        // The peg before it (60° back) was met faster than PASS_SPEED: its zone starts 4.2° before
        // where this one stops it (70% of the 6° zone in), less a slice.
        assertTrue(3000f - Wheel.DECAY_RATE * (c.at - 4.2f - 60f) >= Wheel.PASS_SPEED)
    }

    @Test
    fun `a wheel that stops short of the next peg isn't caught`() {
        assertNull(Wheel.caught(0f, 20f, 6))
    }

    // --- the list ---

    private fun card(id: Long, status: String? = "want_to_read", hasCover: Boolean = true, files: List<BookFile> = listOf(BookFile(id * 10, "epub", "primary"))) =
        BookCard(id, "Book $id", authors = listOf("A", "B"), readStatus = status?.let { ReadStatusInfo(it) }, hasCover = hasCover, files = files)

    private val loader = WantToReadLoader(cover = { if (it.hasCover) "cover:${it.id}" else null })

    @Test
    fun `the list leaves out the finished book and anything no longer on Want to read`() = runTest {
        val books = loader.books(listOf(card(1), card(2), card(3, status = "reading"), card(2), card(4, status = null)), excludeId = 1)
        assertEquals(listOf(2L, 4L), books.map { it.bookId })
    }

    @Test
    fun `a book carries its cover, its authors and the file Read opens`() = runTest {
        val books = loader.books(listOf(card(5), card(6, hasCover = false, files = emptyList())), excludeId = null)
        assertEquals("cover:5", books[0].cover)
        assertEquals("A, B", books[0].authors)
        assertEquals(50L, books[0].file?.id)
        assertNull(books[1].cover)
        assertNull(books[1].file)
    }

    @Test
    fun `a status changed on the phone since takes the book off the list`() = runTest {
        val changed = mapOf(2L to "reading")
        val loader = WantToReadLoader(cover = { null }, statusOf = { id, server -> changed[id] ?: server })
        assertEquals(listOf(1L), loader.books(listOf(card(1), card(2)), excludeId = null).map { it.bookId })
    }

    // --- finished somewhere else ---

    private val today = java.time.LocalDate.of(2026, 12, 9)

    private fun finished(on: String?, status: String = "read") =
        BookCard(7, "Done", readStatus = ReadStatusInfo(status, finishedAt = on))

    @Test
    fun `a book finished in the last few days is offered once`() {
        assertTrue(JustFinished.offer(finished("2026-12-09"), today) { false })
        assertTrue(JustFinished.offer(finished("2026-12-06T00:00:00.000Z"), today) { false })
        assertFalse(JustFinished.offer(finished("2026-12-09"), today) { it == 7L })
    }

    @Test
    fun `an older finish, another status or no book is not offered`() {
        assertFalse(JustFinished.offer(finished("2026-12-05"), today) { false })
        assertFalse(JustFinished.offer(finished("2026-12-09", status = "reading"), today) { false })
        assertFalse(JustFinished.offer(finished(null), today) { false })
        assertFalse(JustFinished.offer(null, today) { false })
    }

    @Test
    fun `the wheel takes the books of one length, or all when too few are`() = runTest {
        val lengths = mapOf(1L to BookLength.SHORT, 2L to BookLength.SHORT, 3L to BookLength.EPIC)
        val books = loader.books((1L..4L).map { card(it) }, excludeId = null) { lengths[it] }
        assertEquals(listOf(1L, 2L), Wheel.ofLength(books, BookLength.SHORT).map { it.bookId })
        assertEquals(4, Wheel.ofLength(books, BookLength.EPIC).size)
        assertEquals(4, Wheel.ofLength(books, null).size)
    }
}
