package io.github.ottershelf.feature.nextread

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import io.github.ottershelf.AppContainer
import io.github.ottershelf.feature.book.BookPreview
import io.github.ottershelf.feature.wanttoread.BookLength
import io.github.ottershelf.feature.wanttoread.WantToReadCopy
import io.github.ottershelf.ui.components.coverModel
import io.github.ottershelf.ui.nav.ReaderRouter
import io.github.ottershelf.ui.nav.Route
import io.github.ottershelf.ui.nav.appViewModel

/** What the next-read card shows. */
sealed interface NextReadState {
    /** Nothing: still looking, the list is empty, or it couldn't be fetched and none is kept. */
    data object Hidden : NextReadState

    /** The user's Want to read books, newest added first; [byLength]: the wheel offers the lengths. */
    data class Books(val books: List<WantToReadBook>, val byLength: Boolean = false) : NextReadState
}

/**
 * The user's Want to read list, offered when the user finishes [bookId] (the finish celebration, the
 * book page after Read is picked, the timer's result, the reader's last page). The list kept on the
 * phone (AppContainer.wantToRead) shows at once, offline too; once online the shelf refreshes it. It only
 * reads: opening a book is the user's to do, and nothing here changes a status.
 */
class NextReadViewModel(
    private val container: AppContainer,
    private val bookId: Long,
    /** Where the list is offered after [bookId] here, recorded so the Dashboard doesn't offer it again; null not to. */
    private val offered: OfferedBooks?,
) : ViewModel() {

    private val account = runCatching { container.session.accountKey() }.getOrNull()
    private val loader = WantToReadLoader(
        cover = { card -> runCatching { container.api.coverModel(card) }.getOrNull() },
        downloaded = container.downloads::get,
        statusOf = container.readingChanges::statusOf,
    )

    private val _state = MutableStateFlow<NextReadState>(NextReadState.Hidden)
    val state: StateFlow<NextReadState> = _state.asStateFlow()

    private var job: Job? = null
    private var loaded = false

    init {
        // Switched on in Settings after the list was loaded without the lengths (or off again).
        viewModelScope.launch {
            container.appSettings.settings.map { it.wheelLengths }.distinctUntilChanged().drop(1).collect { on ->
                if (!loaded) return@collect
                if (on) container.wantToRead.refresh()
                show(container.wantToRead.read())
            }
        }
    }

    /** Shows the kept list, then refreshes it once the phone is online (again only after a failure). */
    fun load() {
        if (loaded || job?.isActive == true) return
        account?.let { offered?.add(it, bookId) }
        val shelf = container.wantToRead
        job = viewModelScope.launch {
            if (_state.value is NextReadState.Hidden) show(shelf.read())
            container.online.first { it }
            if (!shelf.refresh()) return@launch
            loaded = true
            show(shelf.read())
        }
    }

    private suspend fun show(copy: WantToReadCopy?) {
        val settings = container.appSettings.settings.value
        // The user's own page total for a book wins over the server's count, as everywhere.
        val books = loader.books(copy?.books.orEmpty(), excludeId = bookId) { id ->
            BookLength.of(settings.pageTotals[id]) ?: copy?.lengths?.get(id)
        }
        _state.value = if (books.isEmpty()) NextReadState.Hidden else NextReadState.Books(books, byLength = settings.wheelLengths)
    }

    /** [book]'s reader, or null when no reader here opens any of its files. */
    fun readRoute(book: WantToReadBook): Route? {
        val file = book.file ?: return null
        return ReaderRouter.route(book.bookId, file, book.title.orEmpty())
    }

    /** [book]'s page (its card left for the page to show at once). */
    fun detailsRoute(book: WantToReadBook): Route {
        account?.let { runCatching { BookPreview.put(it, book.card) } }
        return Route.BookDetail(book.bookId)
    }
}

/** The Want to read list for a screen, and the routes a book's Read and Details open. */
@Stable
class NextReadUi(
    val state: NextReadState,
    val readRoute: (WantToReadBook) -> Route?,
    val detailsRoute: (WantToReadBook) -> Route,
)

/**
 * The user's Want to read list for after [bookId], once [active] (the user has finished it). [record]:
 * remember it was offered, so the Dashboard's Finished card leaves the book out (the card itself doesn't).
 */
@Composable
fun rememberNextRead(bookId: Long, active: Boolean, record: Boolean = true): NextReadUi {
    val viewModel = appViewModel(key = "next-read:$bookId:$record") {
        NextReadViewModel(it, bookId, if (record) this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]?.let(::OfferedBooks) else null)
    }
    LaunchedEffect(viewModel, active) { if (active) viewModel.load() }
    val state by viewModel.state.collectAsStateWithLifecycle()
    return remember(viewModel, state) { NextReadUi(state, viewModel::readRoute, viewModel::detailsRoute) }
}
