package io.github.ottershelf.feature.nextread

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import io.github.ottershelf.AppContainer
import io.github.ottershelf.feature.book.BookPreview
import io.github.ottershelf.ui.nav.ReaderRouter
import io.github.ottershelf.ui.nav.Route
import io.github.ottershelf.ui.nav.appViewModel

/** What the next-read card shows. */
sealed interface NextReadState {
    /** Nothing: still looking, offline, the list is empty, or it couldn't be fetched. */
    data object Hidden : NextReadState

    /** The user's Want to read books, newest added first. */
    data class Books(val books: List<WantToReadBook>) : NextReadState
}

/**
 * The user's Want to read list, offered when the user finishes [bookId] (the finish celebration).
 * It only reads: opening a book is the user's to do, and nothing here changes a status.
 */
class NextReadViewModel(private val container: AppContainer, private val bookId: Long) : ViewModel() {

    private val loader = WantToReadLoader(ApiWantToReadRemote(container.api), downloaded = container.downloads::get)
    private val account = runCatching { container.session.accountKey() }.getOrNull()

    private val _state = MutableStateFlow<NextReadState>(NextReadState.Hidden)
    val state: StateFlow<NextReadState> = _state.asStateFlow()

    private var job: Job? = null
    private var loaded = false

    /** Looks the list up once (again only after a failure). */
    fun load() {
        if (loaded || job?.isActive == true || !container.online.value) return
        job = viewModelScope.launch {
            val books = try {
                loader.load(excludeId = bookId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@launch
            }
            loaded = true
            _state.value = if (books.isEmpty()) NextReadState.Hidden else NextReadState.Books(books)
        }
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

/** The finish celebration: the user's Want to read list once [active] (the celebration is up). */
@Composable
fun rememberNextRead(bookId: Long, active: Boolean): NextReadUi {
    val viewModel = appViewModel(key = "next-read:$bookId") { NextReadViewModel(it, bookId) }
    LaunchedEffect(viewModel, active) { if (active) viewModel.load() }
    val state by viewModel.state.collectAsStateWithLifecycle()
    return remember(viewModel, state) { NextReadUi(state, viewModel::readRoute, viewModel::detailsRoute) }
}
