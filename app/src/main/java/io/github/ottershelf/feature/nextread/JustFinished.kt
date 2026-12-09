package io.github.ottershelf.feature.nextread

import android.content.Context
import android.os.SystemClock
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import io.github.ottershelf.AppContainer
import io.github.ottershelf.core.model.BookCard
import io.github.ottershelf.core.model.BooksPage
import io.github.ottershelf.core.model.ReadStatus
import io.github.ottershelf.core.network.Api
import io.github.ottershelf.core.network.ApiJson
import io.github.ottershelf.core.tracking.PageMath
import io.github.ottershelf.feature.achievements.model.FilteredBookQuery
import io.github.ottershelf.feature.achievements.model.QueryGroup
import io.github.ottershelf.feature.achievements.model.QueryPage
import io.github.ottershelf.feature.achievements.model.QueryRule
import io.github.ottershelf.feature.achievements.model.QuerySort
import io.github.ottershelf.ui.components.coverModel
import java.time.LocalDate

/**
 * The books the user has been offered the Want to read list after (on finishing it here, or on the
 * Dashboard's Finished card, closed or picked from), so a book finished elsewhere is offered once.
 * Per account; the most recent [KEEP] only.
 */
class OfferedBooks(context: Context) {
    private val prefs = context.getSharedPreferences("next-read", Context.MODE_PRIVATE)

    fun has(account: String, bookId: Long): Boolean = bookId.toString() in ids(account)

    fun add(account: String, bookId: Long) {
        val ids = ids(account).filter { it != bookId.toString() } + bookId.toString()
        prefs.edit { putString(key(account), ids.takeLast(KEEP).joinToString(",")) }
    }

    private fun ids(account: String): List<String> =
        prefs.getString(key(account), null)?.split(',')?.filter { it.isNotEmpty() }.orEmpty()

    private fun key(account: String) = "offered:$account"

    private companion object {
        const val KEEP = 100
    }
}

/** The book the user finished last, and when (a fake in the tests). */
fun interface JustFinishedRemote {
    /** The book with the latest finish date on or after [since] that the user has read, or null. */
    suspend fun latest(since: LocalDate): BookCard?
}

class ApiJustFinishedRemote(private val api: Api) : JustFinishedRemote {
    override suspend fun latest(since: LocalDate): BookCard? {
        val body = FilteredBookQuery(
            filter = QueryGroup(
                rules = listOf(
                    QueryRule.includesAny("readStatus", listOf(ReadStatus.READ.value)),
                    // after is exclusive: the day before [since].
                    QueryRule.after("finishedAt", since.minusDays(1).toString()),
                ),
            ),
            sort = listOf(QuerySort("finishedAt", "desc")),
            pagination = QueryPage(0, 1),
        )
        return api.send("POST", "books/query", ApiJson.encodeToJsonElement(FilteredBookQuery.serializer(), body)) {
            ApiJson.decodeFromString(BooksPage.serializer(), it)
        }.items.firstOrNull()
    }
}

object JustFinished {
    /** How far back a finish still counts as just now: today and the [DAYS] before it. */
    const val DAYS = 3L

    fun since(today: LocalDate): LocalDate = today.minusDays(DAYS)

    /**
     * Whether [card] is a book to offer the Want to read list after: read, finished on or after
     * [since] (the server's answer is checked again), and not offered yet ([offered]).
     */
    fun offer(card: BookCard?, today: LocalDate, offered: (Long) -> Boolean): Boolean {
        if (card == null || card.readStatus?.status != ReadStatus.READ.value) return false
        val finished = PageMath.dateOf(card.readStatus?.finishedAt) ?: return false
        return !finished.isBefore(since(today)) && !finished.isAfter(today.plusDays(1)) && !offered(card.id)
    }
}

/** The Dashboard's Finished card: the book, and its cover. */
data class FinishedBook(val card: BookCard, val cover: Any?) {
    val bookId: Long get() = card.id
    val title: String? get() = card.title?.takeIf { it.isNotBlank() }
}

/**
 * A book the user finished somewhere else (the web, another phone) in the last few days, for the
 * Dashboard to offer the Want to read list after, once ([OfferedBooks]). Looked up each time the
 * Dashboard shows (at most every [CHECK_GAP_MS]) while online; a book shown stays until the user
 * closes it or picks a next book from it.
 */
class JustFinishedViewModel(
    private val container: AppContainer,
    private val remote: JustFinishedRemote = ApiJustFinishedRemote(container.api),
    private val offered: OfferedBooks,
) : ViewModel() {

    private val account = runCatching { container.session.accountKey() }.getOrNull()

    private val _state = MutableStateFlow<FinishedBook?>(null)
    val state: StateFlow<FinishedBook?> = _state.asStateFlow()

    private var job: Job? = null
    private var checkedAt = Long.MIN_VALUE

    fun check() {
        val key = account ?: return
        if (_state.value != null || job?.isActive == true || !container.online.value) return
        if (checkedAt != Long.MIN_VALUE && SystemClock.elapsedRealtime() - checkedAt < CHECK_GAP_MS) return
        job = viewModelScope.launch {
            val today = LocalDate.now()
            val card = try {
                remote.latest(JustFinished.since(today))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@launch
            }
            checkedAt = SystemClock.elapsedRealtime()
            if (JustFinished.offer(card, today) { offered.has(key, it) } && card != null) {
                _state.value = FinishedBook(card, runCatching { container.api.coverModel(card) }.getOrNull())
            }
        }
    }

    /** Closed, or a next book picked from it: not offered again. */
    fun done() {
        val book = _state.value ?: return
        account?.let { offered.add(it, book.bookId) }
        _state.value = null
    }

    private companion object {
        const val CHECK_GAP_MS = 60_000L
    }
}
