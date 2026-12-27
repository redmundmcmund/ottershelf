package io.github.ottershelf.feature.requests.manage

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.ottershelf.R
import io.github.ottershelf.core.model.DownloadClientOption
import io.github.ottershelf.core.model.Release
import io.github.ottershelf.core.model.ReleaseInspection
import io.github.ottershelf.core.model.ReleaseSearchResult
import io.github.ottershelf.core.network.ServerFeatures
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ReleaseSort { Match, Seeders, Size, Newest }

data class ReleasesUiState(
    val searching: Boolean = true,
    val failed: Boolean = false,
    val error: String? = null,
    val result: ReleaseSearchResult? = null,
    val sort: ReleaseSort = ReleaseSort.Match,
    val format: String? = null,
    /** The search's fields, open for changing. */
    val editing: ReleaseQuery? = null,
    /** The release opened, and what the server read in it (null while reading). */
    val open: Release? = null,
    val inspection: ReleaseInspection? = null,
    val inspectionFailed: Boolean = false,
    val inspectionError: String? = null,
    val clients: List<DownloadClientOption> = emptyList(),
    val clientId: Long? = null,
    val canHold: Boolean = false,
    val hold: Boolean = false,
    val sending: Boolean = false,
    val manual: Boolean = false,
) {
    val formats: List<String> get() = result?.releases.orEmpty().flatMap { it.shownFormats }.map { it.lowercase() }.distinct().sorted()

    /** The releases as sorted and narrowed; the server's own ranking is by match. */
    val shown: List<Release>
        get() {
            val all = result?.releases.orEmpty().filter { r -> format == null || r.shownFormats.any { it.equals(format, ignoreCase = true) } }
            return when (sort) {
                ReleaseSort.Match -> all
                ReleaseSort.Seeders -> all.sortedByDescending { it.seeders ?: -1 }
                ReleaseSort.Size -> all.sortedBy { it.sizeBytes ?: Long.MAX_VALUE }
                ReleaseSort.Newest -> all.sortedByDescending { it.publishedAt.orEmpty() }
            }
        }

    val canSend: Boolean get() = !sending && inspection != null && !inspection.blocksGrab
}

/** Picking the release a request is fulfilled with: the server's indexers searched, one inspected, then sent. */
class ReleasesViewModel(
    private val id: Long,
    private val remote: RequestsRemote,
    private val access: suspend () -> RequestAccess,
    private val features: suspend () -> Set<String>,
) : ViewModel() {

    private val _state = MutableStateFlow(ReleasesUiState())
    val state: StateFlow<ReleasesUiState> = _state.asStateFlow()

    private val _notices = Channel<RequestNotice>(Channel.BUFFERED)
    val notices: Flow<RequestNotice> = _notices.receiveAsFlow()

    /** A release was sent: back to the request. */
    private val _sent = Channel<Unit>(Channel.CONFLATED)
    val sent: Flow<Unit> = _sent.receiveAsFlow()

    private var base = RequestAccess.ADMIN
    private var search: Job? = null
    private var inspect: Job? = null

    init {
        search = viewModelScope.launch {
            base = access().base
            launch {
                val clients = attempt { remote.downloadClients(base) }.orEmpty()
                val hold = ServerFeatures.REQUEST_REVIEW_HOLD in features()
                _state.update { it.copy(clients = clients, canHold = hold) }
            }
            load { remote.releases(base, id, refresh = false) }
        }
    }

    private suspend fun load(ask: suspend () -> ReleaseSearchResult) {
        _state.update { it.copy(searching = true, failed = false, error = null) }
        try {
            val result = ask()
            _state.update { it.copy(result = result, format = null) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(failed = true, error = e.message) }
        }
        _state.update { it.copy(searching = false) }
    }

    fun searchAgain() {
        search?.cancel()
        search = viewModelScope.launch { load { remote.releases(base, id, refresh = true) } }
    }

    fun edit(open: Boolean) = _state.update { s ->
        val c = s.result?.criteria
        s.copy(editing = if (open) ReleaseQuery(c?.title.orEmpty(), c?.authors.orEmpty(), c?.activeIsbn, c?.language, c?.preferredFormats.orEmpty()) else null)
    }

    fun searchFor(query: ReleaseQuery) {
        if (query.title.isBlank()) return
        search?.cancel()
        _state.update { it.copy(editing = null) }
        search = viewModelScope.launch { load { remote.searchReleases(base, id, query) } }
    }

    fun setSort(sort: ReleaseSort) = _state.update { it.copy(sort = sort) }
    fun setFormat(format: String?) = _state.update { it.copy(format = format) }
    fun setClient(clientId: Long?) = _state.update { it.copy(clientId = clientId) }
    fun setHold(hold: Boolean) = _state.update { it.copy(hold = hold) }
    fun setManual(open: Boolean) = _state.update { it.copy(manual = open) }

    /** Opens [release] and has the server read its files: what it holds is known before it is sent. */
    fun open(release: Release?) {
        if (_state.value.sending) return
        inspect?.cancel()
        _state.update { it.copy(open = release, inspection = null, inspectionFailed = false, inspectionError = null) }
        if (release == null) return
        inspect = viewModelScope.launch {
            try {
                val inspection = remote.inspect(base, id, release)
                _state.update { it.copy(inspection = inspection) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(inspectionFailed = true, inspectionError = e.message) }
            }
        }
    }

    fun sendOpen() {
        val s = _state.value
        val release = s.open ?: return
        if (s.canSend) send(Grab.Found(release))
    }

    /** One at a time: a second tap mustn't send a second release. */
    fun send(grab: Grab) {
        val s = _state.value
        if (s.sending) return
        _state.update { it.copy(sending = true) }
        viewModelScope.launch {
            try {
                remote.grab(base, id, grab, s.clientId, s.hold && s.canHold)
                _state.update { it.copy(open = null, manual = false) }
                _sent.trySend(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(open = null, manual = false) }
                _notices.trySend(RequestNotice(R.string.requests_msg_grab_failed, e.message))
            } finally {
                _state.update { it.copy(sending = false) }
            }
        }
    }
}
