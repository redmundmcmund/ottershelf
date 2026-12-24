package io.github.ottershelf.feature.wanttoread

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import io.github.ottershelf.core.model.BookCard
import io.github.ottershelf.core.model.BooksPage
import io.github.ottershelf.core.model.ReadStatus
import io.github.ottershelf.core.network.ApiJson
import io.github.ottershelf.feature.library.ListQueryBody
import io.github.ottershelf.feature.library.ListSort
import io.github.ottershelf.feature.library.QueryGroup
import io.github.ottershelf.feature.library.QueryPage
import io.github.ottershelf.feature.library.QueryRule
import io.github.ottershelf.feature.library.SortField
import io.github.ottershelf.feature.library.querySegments
import java.io.File
import java.io.IOException

/**
 * The Want to read list as kept on the phone: every book on it, newest added first, and when it was
 * fetched. [lengths]: how long each is, by book id, for those whose page count the server knows
 * (empty until the lengths are asked for).
 */
@Serializable
data class WantToReadCopy(val savedAt: Long, val books: List<BookCard>, val lengths: Map<Long, BookLength> = emptyMap())

/**
 * The signed-in account's Want to read list, kept on the phone so it is there offline: the drawer's
 * Want to read list falls back to it, and the next-read picker (feature.nextread) can read it.
 *
 * One JSON file per account in the app's files dir ([wantToReadFile]; not the cache dir, which
 * Android may clear). [refresh] fetches the whole list (pages of [PAGE], at most [MAX_BOOKS]) and
 * replaces the copy; a failed fetch keeps the copy as it was. A status set on this phone
 * ([statusChanged]) takes a book off at once, and a book put on the list asks for a refresh (only the
 * server has its card).
 *
 * @param fetch `POST books/query` with [body] (`ApiBookListRemote.query`).
 */
class WantToReadShelf(
    private val dir: File,
    private val account: () -> String,
    private val fetch: suspend (body: ListQueryBody) -> BooksPage,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
    /** Whether the server folds linked editions into one card (core.network.ServerFeatures). */
    private val collapseLinked: suspend () -> Boolean = { false },
    /** Whether to fetch the books' lengths too (AppSettings.wheelLengths): a query more per length. */
    private val withLengths: () -> Boolean = { false },
) {
    private val lock = Mutex()

    /** The last copy read or written, with the account it is for. */
    @Volatile
    private var memory: Pair<String, WantToReadCopy>? = null

    private var refreshing: Job? = null

    /** This account's copy, or null if it has none yet. Never touches the network. */
    suspend fun read(): WantToReadCopy? {
        val key = account()
        memory?.takeIf { it.first == key }?.let { return it.second }
        return lock.withLock { load(key) }
    }

    /**
     * Fetches the whole list and keeps it; true if it did. A failure (offline, or the server
     * refused) keeps the copy as it was. Throws only cancellation.
     */
    suspend fun refresh(): Boolean {
        val key = account()
        val books = try {
            fetchAll()
        } catch (e: IOException) {
            return false
        }
        val lengths = if (withLengths()) {
            try {
                fetchLengths()
            } catch (e: IOException) {
                null // the list itself came: keep the lengths known before
            }
        } else {
            null
        }
        // Signed out or switched account meanwhile: the list isn't this account's.
        if (account() != key) return false
        lock.withLock { save(key, WantToReadCopy(now(), books, lengths ?: load(key)?.lengths.orEmpty())) }
        return true
    }

    /** [refresh] in the background; a refresh already under way is left to finish. */
    fun refreshLater() {
        if (refreshing?.isActive == true) return
        refreshing = scope.launch { refresh() }
    }

    /** A status set on this phone for [bookId]: off the list at once, or (put on it) a refresh. */
    suspend fun statusChanged(bookId: Long, status: String?) {
        if (status == ReadStatus.WANT_TO_READ.value) {
            refreshLater()
            return
        }
        val key = account()
        lock.withLock {
            val copy = load(key) ?: return
            if (copy.books.none { it.id == bookId }) return
            save(key, copy.copy(books = copy.books.filter { it.id != bookId }))
        }
    }

    /**
     * Follows statuses set on this phone ([io.github.ottershelf.core.sync.ReadingChanges.statusOverrides]):
     * each new or changed one goes to [statusChanged]. Runs until cancelled.
     */
    suspend fun follow(overrides: Flow<Map<Long, String>>) {
        var seen = emptyMap<Long, String>()
        overrides.collect { current ->
            current.forEach { (id, status) -> if (seen[id] != status) statusChanged(id, status) }
            seen = current
        }
    }

    private suspend fun fetchAll(): List<BookCard> {
        val segment = querySegments(ListSort(SortField.ADDED, descending = true), ReadStatus.WANT_TO_READ).single()
        val fold = runCatching { collapseLinked() }.getOrDefault(false)
        val books = ArrayList<BookCard>()
        var page = 0
        while (books.size < MAX_BOOKS) {
            val result = fetch(ListQueryBody(segment.sort, QueryPage(page, PAGE), segment.filter, collapseLinked = fold.takeIf { it }))
            books += result.items
            if (result.items.size < PAGE || books.size >= result.total) break
            page++
        }
        return books.distinctBy { it.id }.take(MAX_BOOKS)
    }

    /**
     * The books' lengths, by id. Cards carry no page count, so each length is asked for as a filter.
     * Linked editions aren't folded here: the card standing for them may have any of their ids.
     */
    private suspend fun fetchLengths(): Map<Long, BookLength> {
        val segment = querySegments(ListSort(SortField.ADDED, descending = true), ReadStatus.WANT_TO_READ).single()
        val lengths = HashMap<Long, BookLength>()
        for (length in BookLength.entries) {
            val filter = QueryGroup(rules = segment.filter?.rules.orEmpty() + QueryRule.between("pageCount", length.pages))
            var page = 0
            while (page * PAGE < MAX_BOOKS) {
                val result = fetch(ListQueryBody(segment.sort, QueryPage(page, PAGE), filter))
                result.items.forEach { lengths[it.id] = length }
                page++
                if (result.items.size < PAGE || page * PAGE >= result.total) break
            }
        }
        return lengths
    }

    private suspend fun load(key: String): WantToReadCopy? {
        memory?.takeIf { it.first == key }?.let { return it.second }
        val copy = withContext(io) {
            try {
                wantToReadFile(dir, key).takeIf { it.isFile }?.readText()?.let { ApiJson.decodeFromString(WantToReadCopy.serializer(), it) }
            } catch (_: Exception) {
                null
            }
        }
        if (copy != null) memory = key to copy
        return copy
    }

    private suspend fun save(key: String, copy: WantToReadCopy) {
        memory = key to copy
        withContext(io) {
            try {
                val file = wantToReadFile(dir, key)
                file.parentFile?.mkdirs()
                val tmp = File(file.parentFile, "${file.name}.${System.nanoTime()}.tmp")
                tmp.writeText(ApiJson.encodeToString(WantToReadCopy.serializer(), copy))
                try {
                    java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
                } catch (e: Exception) {
                    tmp.delete()
                    throw e
                }
            } catch (_: Exception) {
                // Kept in memory; the next refresh writes it again.
            }
        }
    }

    companion object {
        /** The books query's largest page. */
        const val PAGE = 200

        /** Far more than anyone keeps on the list, and a bound on a runaway total. */
        const val MAX_BOOKS = 2000

        /**
         * [books] as the Want to read list shows them offline: searched by title, author or series
         * ([query]), then in [sort]'s order where a card has the field (title otherwise).
         */
        fun offlineList(books: List<BookCard>, sort: ListSort, query: String?): List<BookCard> {
            val q = query?.trim()?.lowercase().orEmpty()
            val found = if (q.isEmpty()) books else books.filter { card ->
                card.title?.lowercase()?.contains(q) == true ||
                    card.authors.any { it.lowercase().contains(q) } ||
                    card.seriesName?.lowercase()?.contains(q) == true
            }
            // The field this card can be sorted by on the phone (cards carry no last-read or published date: by title).
            val field = sort.field.takeIf { it in setOf(SortField.TITLE, SortField.AUTHOR, SortField.SERIES, SortField.ADDED) } ?: SortField.TITLE
            val descending = sort.descending && field == sort.field
            val key: (BookCard) -> String? = when (field) {
                SortField.AUTHOR -> { card -> card.authors.firstOrNull()?.lowercase() }
                SortField.SERIES -> { card -> card.seriesName?.lowercase() }
                SortField.ADDED -> { card -> card.addedAt }
                else -> { card -> card.title?.lowercase() }
            }
            // Books without the field last either way, as on the server; then series order and titles A to Z.
            val primary = Comparator<BookCard> { a, b ->
                val ka = key(a)
                val kb = key(b)
                when {
                    ka == null && kb == null -> 0
                    ka == null -> 1
                    kb == null -> -1
                    descending -> kb.compareTo(ka)
                    else -> ka.compareTo(kb)
                }
            }
            return found.sortedWith(
                primary
                    .thenBy { if (field == SortField.SERIES) it.seriesIndex?.toDoubleOrNull() ?: Double.MAX_VALUE else 0.0 }
                    .thenBy(nullsLast()) { it.title?.lowercase() },
            )
        }
    }
}

/** The Want to read copy for [account]: `<dir>/<account>.json`. */
internal fun wantToReadFile(dir: File, account: String): File =
    File(dir, "${account.replace(Regex("[^A-Za-z0-9._-]"), "_")}.json")
