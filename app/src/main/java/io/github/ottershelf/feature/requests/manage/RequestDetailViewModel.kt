package io.github.ottershelf.feature.requests.manage

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.ottershelf.R
import io.github.ottershelf.core.model.BookRequestItem
import io.github.ottershelf.core.model.FulfilChoice
import io.github.ottershelf.core.model.RequestDownload
import io.github.ottershelf.core.model.RequestLibrary
import io.github.ottershelf.core.model.RequestReview
import io.github.ottershelf.core.model.RequestSeed
import io.github.ottershelf.core.model.RequestStatus
import io.github.ottershelf.core.network.ApiException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the request page is asking about before it acts. */
enum class RequestAsk { Approve, Reject, Cancel, CancelDownload, Delete, Discard, Leave, RemoveDownload, Close, Language }

data class RequestDetailUiState(
    val item: BookRequestItem? = null,
    val access: RequestAccess = RequestAccess(),
    val failed: Boolean = false,
    val error: String? = null,
    val refreshing: Boolean = false,
    val busy: Boolean = false,
    val ask: RequestAsk? = null,
    // Approving
    val libraries: List<RequestLibrary> = emptyList(),
    val libraryId: Long? = null,
    val folderId: Long? = null,
    // What a fulfiller sees
    val review: RequestReview? = null,
    val reviewFailed: Boolean = false,
    val attempts: List<RequestDownload> = emptyList(),
    val seed: RequestSeed? = null,
    // Closing against a book the server has
    val closeQuery: String = "",
    val closeChoices: List<FulfilChoice> = emptyList(),
    val closeSearching: Boolean = false,
) {
    val library: RequestLibrary? get() = libraries.firstOrNull { it.id == libraryId }
}

/**
 * One request, for whoever can fulfil it (a moderator, or a self-fulfiller on their own): the
 * decision, its review, transfer and files. What an action needs asked first goes through [ask].
 */
class RequestDetailViewModel(
    private val id: Long,
    private val remote: RequestsRemote,
    private val access: suspend () -> RequestAccess,
    /** Opened to approve it: ask where it goes at once. */
    approving: Boolean = false,
) : ViewModel() {

    private val _state = MutableStateFlow(RequestDetailUiState())
    val state: StateFlow<RequestDetailUiState> = _state.asStateFlow()

    private val _notices = Channel<RequestNotice>(Channel.BUFFERED)
    val notices: Flow<RequestNotice> = _notices.receiveAsFlow()

    /** The request is gone (deleted, or left): its page closes. */
    private val _closed = Channel<Unit>(Channel.CONFLATED)
    val closed: Flow<Unit> = _closed.receiveAsFlow()

    private val base get() = _state.value.access.base
    private var polling: Job? = null
    private var searching: Job? = null

    /** What [loadAround] last loaded for: a request's review, attempts and seed change with these. */
    private var aroundKey: String? = null

    init {
        viewModelScope.launch {
            val a = access()
            _state.update { it.copy(access = a) }
            load()
            if (approving && _state.value.item?.let(a::canDecide) == true) ask(RequestAsk.Approve)
        }
    }

    fun setResumed(resumed: Boolean) {
        polling?.cancel()
        if (!resumed) return
        polling = viewModelScope.launch {
            // Back from picking a release, say.
            if (_state.value.item != null) load()
            while (true) {
                delay(POLL_MS)
                val s = _state.value
                if (!s.busy && s.item?.let { RequestStatus.isActive(it.status) } == true) load()
            }
        }
    }

    fun refresh() {
        _state.update { it.copy(refreshing = true) }
        aroundKey = null
        viewModelScope.launch { load() }
    }

    private suspend fun load() {
        try {
            show(remote.request(id))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if ((e as? ApiException)?.code == 404 && _state.value.item != null) _closed.trySend(Unit)
            _state.update { it.copy(failed = true, error = e.message) }
        } finally {
            _state.update { it.copy(refreshing = false) }
        }
    }

    private fun show(item: BookRequestItem) {
        _state.update { it.copy(item = item, failed = false, error = null) }
        if (!_state.value.access.canFulfil(item)) return
        val d = item.download
        val key = listOf(item.status, d?.id, d?.status).joinToString("/")
        if (key == aroundKey) return
        aroundKey = key
        viewModelScope.launch { loadAround(item) }
    }

    /** The review a held import waits for, the earlier attempts, and how the torrent is seeding. */
    private suspend fun loadAround(item: BookRequestItem) {
        if (item.status == "needs_review") {
            val review = attempt { remote.review(base, id) }
            _state.update { it.copy(review = review, reviewFailed = review == null) }
        } else {
            _state.update { it.copy(review = null, reviewFailed = false) }
        }
        val attempts = attempt { remote.attempts(base, id) }.orEmpty().filter { it.id != item.download?.id }
        val d = item.download
        val seeds = d != null && (d.source == "magnet" || d.source == "torrent_file") && !d.moving
        val seed = if (seeds) attempt { remote.seed(base, id) } else null
        _state.update { it.copy(attempts = attempts, seed = seed) }
    }

    // --- acting ------------------------------------------------------------------------------------

    fun ask(what: RequestAsk?) {
        _state.update { it.copy(ask = what) }
        when (what) {
            RequestAsk.Approve -> loadLibraries()
            RequestAsk.Close -> setCloseQuery(_state.value.item?.title.orEmpty())
            else -> Unit
        }
    }

    private fun act(@StringRes failure: Int, block: suspend () -> BookRequestItem?) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, ask = null) }
        viewModelScope.launch {
            try {
                val item = block()
                if (item != null) show(item) else load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _notices.trySend(RequestNotice(failure, e.message))
                // Someone else may have acted on it first.
                load()
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    private fun loadLibraries() {
        val item = _state.value.item ?: return
        viewModelScope.launch {
            val libraries = attempt { remote.libraries() } ?: _state.value.libraries
            val wanted = item.targetLibraryId ?: attempt { remote.defaultLibrary(item.mediaKind) }
            val library = libraries.firstOrNull { it.id == wanted } ?: libraries.singleOrNull()
            _state.update { s ->
                s.copy(
                    libraries = libraries,
                    libraryId = library?.id,
                    folderId = item.targetFolderId?.takeIf { f -> library?.folders?.any { it.id == f } == true } ?: library?.folders?.firstOrNull()?.id,
                )
            }
        }
    }

    fun setLibrary(libraryId: Long) = _state.update { s ->
        s.copy(libraryId = libraryId, folderId = s.libraries.firstOrNull { it.id == libraryId }?.folders?.firstOrNull()?.id)
    }

    fun setFolder(folderId: Long) = _state.update { it.copy(folderId = folderId) }

    fun approve(note: String?) {
        val s = _state.value
        act(R.string.requests_msg_approve_failed) { remote.approve(id, s.libraryId ?: return@act null, s.folderId, note) }
    }

    fun reject(note: String?) = act(R.string.requests_msg_reject_failed) { remote.reject(id, note) }

    fun cancel() {
        val item = _state.value.item ?: return
        act(R.string.requests_msg_cancel_this_failed) {
            remote.cancel(id, item.download?.alwaysDeletesRemote == true)
        }
    }

    fun cancelDownload() {
        val d = _state.value.item?.download ?: return
        act(R.string.requests_msg_cancel_download_failed) {
            remote.cancelDownload(id, d.id, d.alwaysDeletesRemote)
        }
    }

    fun dismiss() {
        val item = _state.value.item ?: return
        if (item.dismissed) act(R.string.requests_msg_restore_this_failed) { remote.restore(id) }
        else act(R.string.requests_msg_dismiss_this_failed) { remote.dismiss(id) }
    }

    fun leave() = act(R.string.requests_msg_leave_this_failed) {
        remote.leave(id)
        _closed.trySend(Unit)
        null
    }

    fun delete() {
        val item = _state.value.item ?: return
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, ask = null) }
        viewModelScope.launch {
            try {
                remote.delete(id, item.download?.alwaysDeletesRemote == true)
                _closed.trySend(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _notices.trySend(RequestNotice(R.string.requests_msg_delete_failed, e.message))
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    fun setLanguage(language: String?) =
        act(R.string.requests_msg_language_failed) { remote.setLanguage(id, language?.trim()?.takeIf { it.isNotEmpty() }) }

    fun fileImport() = act(R.string.requests_msg_file_failed) { remote.fileImport(base, id) }
    fun discardImport() = act(R.string.requests_msg_discard_failed) { remote.discardImport(base, id) }

    fun chooseUnit(index: Int) {
        val d = _state.value.item?.download ?: return
        act(R.string.requests_msg_unit_failed) { remote.chooseUnit(base, id, d.id, index); null }
    }

    fun removeDownload(deleteFiles: Boolean) {
        val seed = _state.value.seed ?: return
        aroundKey = null
        act(R.string.requests_msg_remove_failed) { remote.removeDownload(id, seed.downloadId, deleteFiles || seed.alwaysDeletesRemote); null }
    }

    // --- closing it against a book the server has -----------------------------------------------------

    fun setCloseQuery(query: String) {
        _state.update { it.copy(closeQuery = query, closeSearching = query.isNotBlank()) }
        searching?.cancel()
        if (query.isBlank()) return _state.update { it.copy(closeChoices = emptyList()) }
        searching = viewModelScope.launch {
            delay(SEARCH_WAIT_MS)
            val books = attempt { remote.findBooks(query.trim()) }.orEmpty()
            // The Library Dock needs a permission of its own; without it, only the books.
            val docked = attempt { remote.findDockFiles(query.trim()) }.orEmpty()
            _state.update { it.copy(closeChoices = books + docked, closeSearching = false) }
        }
    }

    fun close(choice: FulfilChoice?) = act(R.string.requests_msg_close_failed) { remote.close(id, choice, null) }

    private companion object {
        const val POLL_MS = 5_000L
        const val SEARCH_WAIT_MS = 350L
    }
}
