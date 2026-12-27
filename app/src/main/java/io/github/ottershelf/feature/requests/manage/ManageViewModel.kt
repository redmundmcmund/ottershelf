package io.github.ottershelf.feature.requests.manage

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.ottershelf.R
import io.github.ottershelf.core.model.BookRequestItem
import io.github.ottershelf.core.model.BulkRequestFailure
import io.github.ottershelf.core.model.BulkRequestResult
import io.github.ottershelf.core.model.RequestRequester
import io.github.ottershelf.core.model.RequestStatus
import io.github.ottershelf.core.model.RequestViewCounts
import io.github.ottershelf.core.network.ApiException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A snackbar: [text], with the server's own words in it when it takes them ([detail]). */
data class RequestNotice(@param:StringRes val text: Int, val detail: String? = null) {
    fun text(res: Resources): String = listOfNotNull(res.getString(text), detail?.takeIf { it.isNotBlank() }).joinToString("\n")
}

enum class BulkAction { Approve, Reject, Delete }

data class ManageUiState(
    val filter: RequestFilter = RequestFilter(),
    val counts: RequestViewCounts? = null,
    /** A server before 3.9: no views but what's pending, no search. */
    val legacy: Boolean = false,
    val requesters: List<RequestRequester> = emptyList(),
    val items: List<BookRequestItem> = emptyList(),
    val total: Int = 0,
    val loaded: Boolean = false,
    val refreshing: Boolean = false,
    val loadingMore: Boolean = false,
    /** Shown only while there is nothing to list. */
    val error: String? = null,
    val failed: Boolean = false,
    val selected: Set<Long> = emptySet(),
    /** Requests with an action on its way, and whether a bulk one is. */
    val busy: Set<Long> = emptySet(),
    val bulkBusy: Boolean = false,
    /** The action on the selection waiting for its confirmation. */
    val asking: BulkAction? = null,
) {
    val selectedItems: List<BookRequestItem> get() = items.filter { it.id in selected }
    val hasMore: Boolean get() = items.size < total
}

/** Everyone's requests, for an account that manages them (`manage_book_requests`): the Requests screen's third tab. */
class ManageViewModel(private val remote: RequestsRemote, private val access: () -> RequestAccess) : ViewModel() {

    private val _state = MutableStateFlow(ManageUiState())
    val state: StateFlow<ManageUiState> = _state.asStateFlow()

    private val _notices = Channel<RequestNotice>(Channel.BUFFERED)
    val notices: Flow<RequestNotice> = _notices.receiveAsFlow()

    /** A request to approve that has nowhere to go yet: its page asks where. */
    private val _needsDestination = Channel<Long>(Channel.CONFLATED)
    val needsDestination: Flow<Long> = _needsDestination.receiveAsFlow()

    private var pages = 1
    private var loading: Job? = null
    private var polling: Job? = null

    /** The tab is on screen: load it, and follow what moves. */
    fun setShown(shown: Boolean) {
        polling?.cancel()
        if (!shown) return
        reload()
        polling = viewModelScope.launch {
            while (true) {
                delay(POLL_MS)
                val s = _state.value
                if (loading?.isActive != true && s.busy.isEmpty() && !s.bulkBusy && s.items.any { RequestStatus.isActive(it.status) }) reload()
            }
        }
    }

    fun setView(view: RequestView?) = filter { it.copy(view = view) }
    fun setSort(sort: RequestSort) = filter { it.copy(sort = sort) }
    fun setMediaKind(kind: String?) = filter { it.copy(mediaKind = kind) }
    fun setRequester(id: Long?) = filter { it.copy(requesterId = id) }
    fun setQuery(query: String) = filter(wait = SEARCH_WAIT_MS) { it.copy(query = query) }

    private fun filter(wait: Long = 0, change: (RequestFilter) -> RequestFilter) {
        val before = _state.value.filter
        val after = change(before)
        if (after == before) return
        pages = 1
        _state.update { it.copy(filter = after, selected = emptySet()) }
        reload(clear = true, wait = wait)
    }

    fun refresh() {
        _state.update { it.copy(refreshing = true) }
        reload()
    }

    /** Loads again what is listed. [clear]: other requests than the ones listed are asked for. */
    fun reload(clear: Boolean = false, wait: Long = 0) {
        loading?.cancel()
        loading = viewModelScope.launch {
            delay(wait)
            if (clear) _state.update { it.copy(items = emptyList(), total = 0, loaded = false, failed = false, error = null) }
            try {
                coroutineScope {
                    val counts = async { counts() }
                    if (_state.value.requesters.isEmpty()) launch { loadRequesters() }
                    // Whether the server knows the views is the counts' to say, once.
                    val first = _state.value
                    if (first.counts == null && !first.legacy) counts.await()
                    val s = _state.value
                    val items = ArrayList<BookRequestItem>()
                    var total = 0
                    for (page in 1..pages) {
                        val got = remote.list(s.filter, page, s.legacy)
                        items += got.items
                        total = got.total
                        if (got.items.isEmpty()) break
                    }
                    val listed = items.distinctBy { it.id }
                    val ids = listed.mapTo(HashSet()) { it.id }
                    _state.update {
                        it.copy(items = listed, total = total, loaded = true, failed = false, error = null, selected = it.selected.filterTo(HashSet()) { id -> id in ids })
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val s = _state.value
                if (s.refreshing && s.items.isNotEmpty()) _notices.trySend(RequestNotice(R.string.requests_manage_failed, e.message))
                _state.update { it.copy(failed = true, error = e.message) }
            } finally {
                _state.update { it.copy(refreshing = false, loadingMore = false) }
            }
        }
    }

    private suspend fun counts() {
        if (_state.value.legacy) return
        try {
            val counts = remote.viewCounts(_state.value.filter)
            _state.update { it.copy(counts = counts) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            // Before 3.9 the path reads as a request named "view-counts": a 400 or 404.
            if (e.code == 404 || e.code == 400) _state.update { it.copy(legacy = true, counts = null) }
        } catch (_: Exception) {
        }
    }

    private suspend fun loadRequesters() {
        val people = attempt { remote.requesters() } ?: return
        _state.update { s -> s.copy(requesters = people.sortedBy { it.shownName.lowercase() }) }
    }

    /** The end of the list is near. */
    fun loadMore() {
        val s = _state.value
        if (!s.hasMore || s.loadingMore || loading?.isActive == true) return
        _state.update { it.copy(loadingMore = true) }
        pages++
        reload()
    }

    // --- one request -----------------------------------------------------------------------------

    /** To the library it was asked for, or else the server's default one. */
    fun approve(item: BookRequestItem) = act(item, R.string.requests_msg_approve_failed) {
        try {
            remote.approve(item.id, null, null, null)
        } catch (e: ApiException) {
            if (e.errorCode != "BOOK_REQUEST_DESTINATION_REQUIRED") throw e
            _needsDestination.trySend(item.id)
        }
    }

    private fun act(item: BookRequestItem, @StringRes failure: Int, block: suspend () -> Unit) {
        if (item.id in _state.value.busy) return
        _state.update { it.copy(busy = it.busy + item.id) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _notices.trySend(RequestNotice(failure, e.message))
            } finally {
                _state.update { it.copy(busy = it.busy - item.id) }
            }
            reload()
        }
    }

    // --- the selection -----------------------------------------------------------------------------

    fun toggle(id: Long) = _state.update { it.copy(selected = if (id in it.selected) it.selected - id else it.selected + id) }
    fun clearSelection() = _state.update { it.copy(selected = emptySet(), asking = null) }

    /** What the whole selection allows: the web offers an action on the ones it fits; here all must. */
    fun allowed(action: BulkAction): Boolean {
        val items = _state.value.selectedItems
        val a = access()
        return items.isNotEmpty() && when (action) {
            BulkAction.Approve, BulkAction.Reject -> items.all(a::canDecide)
            BulkAction.Delete -> items.all(a::canDelete)
        }
    }

    fun ask(action: BulkAction?) = _state.update { it.copy(asking = action?.takeIf(::allowed)) }

    fun runOnSelection(action: BulkAction, note: String? = null) {
        val ids = _state.value.selectedItems.map { it.id }
        if (!allowed(action) || _state.value.bulkBusy) return
        _state.update { it.copy(asking = null, bulkBusy = true) }
        viewModelScope.launch {
            try {
                val failed = ArrayList<BulkRequestFailure>()
                for (batch in ids.chunked(BULK_MAX)) {
                    val result: BulkRequestResult = when (action) {
                        BulkAction.Approve -> remote.approveAll(batch)
                        BulkAction.Reject -> remote.rejectAll(batch, note)
                        BulkAction.Delete -> remote.deleteAll(batch)
                    }
                    failed += result.failed
                }
                // What couldn't be done stays selected.
                _state.update { it.copy(selected = failed.mapTo(HashSet()) { f -> f.id }) }
                failed.firstOrNull()?.let { f ->
                    _notices.trySend(RequestNotice(R.string.requests_msg_bulk_failed, listOfNotNull(f.title, f.reason).joinToString(": ")))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _notices.trySend(RequestNotice(R.string.requests_msg_bulk_failed, e.message))
            } finally {
                _state.update { it.copy(bulkBusy = false) }
            }
            reload()
        }
    }

    private companion object {
        const val POLL_MS = 10_000L
        const val SEARCH_WAIT_MS = 350L
        /** The server's limit for one bulk action. */
        const val BULK_MAX = 100
    }
}

/** [block]'s result, or null if it failed; unlike runCatching, being cancelled still cancels. */
internal inline fun <T> attempt(block: () -> T): T? =
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
