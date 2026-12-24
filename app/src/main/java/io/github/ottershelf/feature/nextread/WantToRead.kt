package io.github.ottershelf.feature.nextread

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.ottershelf.core.download.DownloadedBook
import io.github.ottershelf.core.format.BookFormats
import io.github.ottershelf.core.model.BookCard
import io.github.ottershelf.core.model.BookFile
import io.github.ottershelf.core.model.ReadStatus
import io.github.ottershelf.feature.wanttoread.BookLength
import kotlin.math.floor

/**
 * A book on the user's Want to read list, as the next-read picker and the wheel show it: [card] from
 * the books query, its [cover] (a thumbnail URL, or null for the generated one) and [file], the file
 * Read opens (null when no reader here opens any, or its files are missing from the server); its
 * [length], when its page count is known.
 */
data class WantToReadBook(val card: BookCard, val cover: Any?, val file: BookFile?, val length: BookLength? = null) {
    val bookId: Long get() = card.id
    val title: String? get() = card.title?.takeIf { it.isNotBlank() }
    val authors: String? get() = card.authors.joinToString(", ").ifEmpty { null }
}

/**
 * The user's Want to read list for what to read next, from [cards] (the list kept on the phone,
 * WantToReadShelf), without [excludeId] (the book just finished) and anything whose status [statusOf]
 * (the server's, or one set on this phone since: ReadingChanges.statusOf) says is no longer Want to
 * read. [cover] gives a card's cover model; [downloaded] the copy kept on this phone (Downloads.get,
 * read on [io]), so Read opens a comic's kept CBZ, as the book page does.
 */
class WantToReadLoader(
    private val cover: (BookCard) -> Any?,
    private val downloaded: (bookId: Long) -> DownloadedBook? = { null },
    private val statusOf: (bookId: Long, fromServer: String?) -> String? = { _, s -> s },
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /** [lengthOf]: a book's length by its id, null when unknown. */
    suspend fun books(cards: List<BookCard>, excludeId: Long?, lengthOf: (Long) -> BookLength? = { null }): List<WantToReadBook> =
        cards
            .filter { it.id != excludeId && statusOf(it.id, it.readStatus?.status).let { s -> s == null || s == ReadStatus.WANT_TO_READ.value } }
            .distinctBy { it.id }
            .map { card -> WantToReadBook(card, cover(card), serverFile(card)?.let { readFile(card, it) }, lengthOf(card.id)) }

    private fun serverFile(card: BookCard): BookFile? =
        if (card.status == null || card.status == PRESENT) BookFormats.pickFile(card.files) else null

    private suspend fun readFile(card: BookCard, file: BookFile): BookFile {
        if (BookFormats.canKeepOffline(file.format)) return file
        val copy = withContext(io) { runCatching { downloaded(card.id) }.getOrNull() } ?: return file
        if (copy.fileId == file.id || !BookFormats.readsKeptCopyInstead(file.format, copy.format)) return file
        return card.files.firstOrNull { it.id == copy.fileId } ?: file
    }

    private companion object {
        const val PRESENT = "present"
    }
}

/**
 * The wheel's arithmetic. Slice 0 is centred under the pointer (at the top) when the wheel is at
 * rest; slice i is centred [sweep] × i degrees clockwise from it. Turning the wheel clockwise by
 * `rotation` degrees brings the slice centred at `-rotation` under the pointer. Pure.
 */
internal object Wheel {
    /** More slices than this and the covers become slivers: the wheel takes a random handful. */
    const val MAX_SLICES = 24

    /** Fewer than this and there's nothing to spin for. */
    const val MIN_SLICES = 2

    /** The [books] of [length] (null: all); all of them when too few are that long to spin for. */
    fun ofLength(books: List<WantToReadBook>, length: BookLength?): List<WantToReadBook> =
        if (length == null) books else books.filter { it.length == length }.takeIf { it.size >= MIN_SLICES } ?: books

    fun sweep(slices: Int): Float = 360f / slices

    /** The slice under the pointer once the wheel has turned [rotation] degrees clockwise. */
    fun sliceAt(rotation: Float, slices: Int): Int {
        require(slices > 0)
        val s = sweep(slices)
        val underPointer = ((-rotation % 360f) + 360f) % 360f
        return (floor((underPointer + s / 2f) / s).toInt()) % slices
    }

    /** Which books go on the wheel: all of them, or [MAX_SLICES] picked by [shuffle]. */
    fun <T> slices(books: List<T>, shuffle: (List<T>) -> List<T> = { it.shuffled() }): List<T> =
        if (books.size <= MAX_SLICES) books else shuffle(books).take(MAX_SLICES)

    /**
     * A flick's speed (the finger's, degrees a second round the centre, signed) made into a spin: the
     * finger's speed times [FLICK_GAIN] (a quick swipe near the rim is only a few hundred degrees a
     * second), at least [MIN_SPEED] so a lazy flick still goes round several times, at most
     * [MAX_SPEED]. A still release (no flick) is null.
     */
    fun spinSpeed(flick: Float): Float? {
        if (kotlin.math.abs(flick) < STILL_SPEED) return null
        val sign = if (flick < 0f) -1f else 1f
        return sign * (kotlin.math.abs(flick) * FLICK_GAIN).coerceIn(MIN_SPEED, MAX_SPEED)
    }

    /**
     * A flick on a wheel already turning at [current]: its push ([flick] times [FLICK_GAIN]) adds to
     * the speed (against the turn, it brakes), so flick after flick builds it up, to [MAX_BOOSTED].
     * A touch without a flick is null (the wheel turns on).
     */
    fun boost(current: Float, flick: Float): Float? {
        if (kotlin.math.abs(flick) < STILL_SPEED) return null
        return (current + flick * FLICK_GAIN).coerceIn(-MAX_BOOSTED, MAX_BOOSTED)
    }

    const val STILL_SPEED = 90f
    const val FLICK_GAIN = 2.5f
    const val MIN_SPEED = 1500f
    const val MAX_SPEED = 5400f

    /** The fastest flick after flick can take it (degrees a second: under half a turn a frame at 60 Hz). */
    const val MAX_BOOSTED = 9000f

    /** How quickly a spin slows (Compose's exponentialDecay friction): lower spins longer. */
    const val FRICTION = 0.2f

    /**
     * The speed (degrees a second) a spin loses per degree it turns: Compose's exponential decay
     * slows by 4.2 × friction per second, so speed falls in a straight line with distance.
     */
    const val DECAY_RATE = 4.2f * FRICTION

    /** Slower than this (degrees a second) at a peg, the wheel can't push the pointer past it. */
    const val PASS_SPEED = 20f

    /** How much of its speed into the peg the wheel keeps, thrown back the other way. */
    const val RESTITUTION = 0.7f

    /**
     * A spin that runs out of momentum against a peg: it turns on to [at] (the pointer bent most of
     * the way back), arriving at [speedAt] (signed, the spin's way). The pointer then throws it back
     * with [RESTITUTION] of that speed, and it coasts on from there.
     */
    data class Catch(val at: Float, val speedAt: Float)

    /**
     * Where a spin from [rotation] at [speed] gets caught: the first border whose catch zone it
     * reaches slower than [PASS_SPEED]. Null when it slows to a stop before reaching one at that pace.
     */
    fun caught(rotation: Float, speed: Float, slices: Int): Catch? {
        val dir = if (speed < 0f) -1f else 1f
        val v0 = kotlin.math.abs(speed)
        val zone = catchZone(slices)
        var border = toNextBorder(rotation, slices, dir)
        while (true) {
            val entry = maxOf(border - zone, 0f)
            val atEntry = v0 - DECAY_RATE * entry
            if (atEntry <= STOP_SPEED) return null
            if (atEntry < PASS_SPEED) {
                // On into the zone, the pointer bending, as far as 70% of it (or as far as it gets).
                val depth = minOf(maxOf(entry, border - 0.3f * zone), entry + (atEntry - STOP_SPEED) / DECAY_RATE)
                val atDepth = v0 - DECAY_RATE * depth
                return Catch(at = rotation + dir * depth, speedAt = dir * atDepth)
            }
            border += sweep(slices)
        }
    }

    /** Below this speed (degrees a second) the wheel has stopped: the slow tail is too slow to see. */
    const val STOP_SPEED = 4f

    /**
     * Degrees from the pointer to the next border the wheel would bring under it, turning
     * [direction] (positive: clockwise). A border is where the pointer's peg sits.
     */
    fun toNextBorder(rotation: Float, slices: Int, direction: Float): Float {
        val s = sweep(slices)
        val underPointer = ((-rotation % 360f) + 360f) % 360f
        // From the slice's edge that clockwise turning brings to the pointer.
        val fromEdge = (((underPointer + s / 2f) % s) + s) % s
        return if (direction >= 0f) fromEdge else s - fromEdge
    }

    /** How close to a border the pointer starts to bend against its peg: a few degrees, less on thin slices. */
    fun catchZone(slices: Int): Float = minOf(sweep(slices) * 0.3f, CATCH_DEGREES)

    /**
     * The peg pressing the pointer at [rotation]: one within [catchZone] of it that the pointer
     * hasn't crossed. [entered] is the way the pointer last crossed a border into its slice (1
     * clockwise, -1 the other way, 0 not yet): that border's peg has passed and presses nothing.
     * Returns how far into the zone it is, signed: positive when the peg is the one clockwise turning
     * brings, negative for the other side; 0 for none.
     */
    private fun pressing(rotation: Float, slices: Int, entered: Float): Float {
        val zone = catchZone(slices)
        val clockwise = toNextBorder(rotation, slices, 1f)
        if (clockwise < zone && entered != -1f) return zone - clockwise
        val other = toNextBorder(rotation, slices, -1f)
        if (other < zone && entered != 1f) return -(zone - other)
        return 0f
    }

    /** How far the pointer bends (degrees, clockwise positive): away from the peg pressing it, more the deeper it is. */
    fun bend(rotation: Float, slices: Int, entered: Float): Float =
        -MAX_BEND * pressing(rotation, slices, entered) / catchZone(slices)

    /**
     * Left at rest against a peg (let go there by hand): the speed (degrees a second, signed) the
     * bent pointer gives the wheel, just enough for it to coast out of the zone as the decay slows it.
     * Null when no peg presses it.
     */
    fun pushOff(rotation: Float, slices: Int, entered: Float): Float? {
        val depth = pressing(rotation, slices, entered)
        if (depth == 0f) return null
        return -(if (depth > 0f) 1f else -1f) * (DECAY_RATE * kotlin.math.abs(depth) + STOP_SPEED)
    }

    const val CATCH_DEGREES = 6f

    /** The pointer's furthest bend against a peg, and its kick as a peg snaps past it (degrees). */
    const val MAX_BEND = 18f
    const val FLICK = 24f
}
