package io.github.ottershelf.feature.wanttoread

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonPrimitive
import io.github.ottershelf.core.model.BookCard
import io.github.ottershelf.core.model.BookSource
import io.github.ottershelf.core.model.BooksPage
import io.github.ottershelf.core.model.ReadStatusInfo
import io.github.ottershelf.core.network.ApiException
import io.github.ottershelf.feature.library.BookListLoader
import io.github.ottershelf.feature.library.BookListRemote
import io.github.ottershelf.feature.library.ListQueryBody
import io.github.ottershelf.feature.library.ListSort
import io.github.ottershelf.feature.library.SortField
import io.github.ottershelf.feature.library.WantToReadOffline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class WantToReadShelfTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun book(id: Long, title: String? = "Book $id", author: String? = null, series: String? = null, index: String? = null, added: String? = null) =
        BookCard(id, title, authors = listOfNotNull(author), seriesName = series, seriesIndex = index, addedAt = added, readStatus = ReadStatusInfo("want_to_read"))

    /** The server's Want to read list as [books], paged; [failWith] makes every call fail. */
    private class Server(var books: List<BookCard>) {
        var failWith: IOException? = null
        val bodies = mutableListOf<ListQueryBody>()

        suspend fun fetch(body: ListQueryBody): BooksPage {
            failWith?.let { throw it }
            bodies += body
            val from = body.pagination.page * body.pagination.size
            return BooksPage(books.drop(from).take(body.pagination.size), books.size, body.pagination.page, body.pagination.size)
        }
    }

    private fun TestScope.shelf(server: Server, account: () -> String = { "me@server" }) =
        WantToReadShelf(folder.root, account, server::fetch, this, io = UnconfinedTestDispatcher(testScheduler), now = { 42L })

    @Test
    fun theWholeListIsKeptAndOutlivesTheApp() = runTest {
        val server = Server((1L..450L).map { book(it) })
        assertNull(shelf(server).read())
        assertTrue(shelf(server).refresh())
        // Pages of 200, filtered to Want to read, newest added first.
        assertEquals(listOf(0, 1, 2), server.bodies.map { it.pagination.page })
        val body = server.bodies.first()
        assertEquals(200, body.pagination.size)
        assertEquals("addedAt", body.sort.first().field)
        assertEquals("desc", body.sort.first().dir)
        val rule = body.filter!!.rules.single()
        assertEquals(listOf("want_to_read"), (rule.value as JsonArray).map { it.jsonPrimitive.content })

        // A new shelf (the app started again) reads the file.
        val copy = shelf(server).read()!!
        assertEquals(450, copy.books.size)
        assertEquals(42L, copy.savedAt)
        // Each account has its own.
        assertNull(shelf(server) { "other@server" }.read())
    }

    @Test
    fun aFailedRefreshKeepsTheCopy() = runTest {
        val server = Server(listOf(book(1), book(2)))
        val shelf = shelf(server)
        shelf.refresh()
        server.failWith = IOException("offline")
        assertFalse(shelf.refresh())
        server.failWith = ApiException(500, "boom")
        assertFalse(shelf.refresh())
        assertEquals(listOf(1L, 2L), shelf(server).read()!!.books.map { it.id })
    }

    @Test
    fun lengthsAreKeptWhenAskedForAndOutliveAFailure() = runTest {
        val pages = mapOf(1L to 250, 2L to 251, 3L to 1178)
        val server = Server((1L..4L).map { book(it) })
        var on = false
        var lengthsFail = false
        val shelf = WantToReadShelf(folder.root, { "me@server" }, { body ->
            val rule = body.filter!!.rules.firstOrNull { it.field == "pageCount" }
            if (rule == null) {
                server.fetch(body)
            } else {
                if (lengthsFail) throw IOException("gone")
                val range = rule.value!!.jsonPrimitive.content.toInt()..rule.valueTo!!.jsonPrimitive.content.toInt()
                val found = server.books.filter { pages[it.id]?.let { p -> p in range } == true }
                BooksPage(found, found.size, 0, 200)
            }
        }, this, io = UnconfinedTestDispatcher(testScheduler), withLengths = { on })
        assertTrue(shelf.refresh())
        assertTrue(shelf.read()!!.lengths.isEmpty())
        on = true
        assertTrue(shelf.refresh())
        // Book 4's pages aren't known.
        val expected = mapOf(1L to BookLength.SHORT, 2L to BookLength.STANDARD, 3L to BookLength.EPIC)
        assertEquals(expected, shelf.read()!!.lengths)
        lengthsFail = true
        assertTrue(shelf.refresh())
        assertEquals(expected, shelf(server).read()!!.lengths)
    }

    @Test
    fun everyPageCountHasOneLength() {
        assertNull(BookLength.of(null))
        assertNull(BookLength.of(0))
        assertEquals(
            listOf(BookLength.SHORT, BookLength.SHORT, BookLength.STANDARD, BookLength.STANDARD, BookLength.LONG, BookLength.LONG, BookLength.EPIC),
            listOf(1, 250, 251, 375, 376, 799, 800).map(BookLength::of),
        )
    }

    @Test
    fun aListFetchedForAnAccountThatSignedOutMeanwhileIsNotKept() = runTest {
        var account = "me@server"
        val server = Server(listOf(book(1)))
        val shelf = WantToReadShelf(folder.root, { account }, { body -> account = "other@server"; server.fetch(body) }, this, io = UnconfinedTestDispatcher(testScheduler))
        assertFalse(shelf.refresh())
        assertNull(shelf.read())
    }

    @Test
    fun statusesSetOnThePhoneChangeTheCopy() = runTest {
        val server = Server(listOf(book(1), book(2), book(3)))
        val shelf = shelf(server)
        shelf.refresh()
        val overrides = MutableStateFlow<Map<Long, String>>(emptyMap())
        val following = launch(UnconfinedTestDispatcher(testScheduler)) { shelf.follow(overrides) }

        // Started reading: off the list at once, on disk too (offline, nothing to ask).
        server.failWith = IOException("offline")
        overrides.value = mapOf(2L to "reading")
        assertEquals(listOf(1L, 3L), shelf(server).read()!!.books.map { it.id })

        // Put on the list: only the server has its card, so the list is fetched again.
        server.failWith = null
        server.books = listOf(book(1), book(3), book(4))
        overrides.value = mapOf(2L to "reading", 4L to "want_to_read")
        testScheduler.advanceUntilIdle()
        assertEquals(listOf(1L, 3L, 4L), shelf.read()!!.books.map { it.id })
        following.cancel()
    }

    @Test
    fun offlineTheListIsSearchedAndSortedOnThePhone() {
        val books = listOf(
            book(1, "Dune", "Herbert", "Dune", "1", "2024-01-03"),
            book(2, "Emma", "Austen", added = "2024-01-01"),
            book(3, "Children of Dune", "Herbert", "Dune", "3", "2024-01-02"),
            book(4, "Dune Messiah", "Herbert", "Dune", "2"),
            book(5, null),
        )
        fun ids(sort: ListSort, query: String? = null) = WantToReadShelf.offlineList(books, sort, query).map { it.id }
        assertEquals(listOf(3L, 1L, 4L, 2L, 5L), ids(ListSort(SortField.TITLE)))
        assertEquals(listOf(2L, 4L, 1L, 3L, 5L), ids(ListSort(SortField.TITLE, descending = true)))
        assertEquals(listOf(2L, 3L, 1L, 4L, 5L), ids(ListSort(SortField.AUTHOR)))
        // A series in order whichever way round; books without one last.
        assertEquals(listOf(1L, 4L, 3L, 2L, 5L), ids(ListSort(SortField.SERIES, descending = true)))
        assertEquals(listOf(1L, 3L, 2L, 4L, 5L), ids(ListSort(SortField.ADDED, descending = true)))
        // Cards carry no published date: by title, A to Z.
        assertEquals(ids(ListSort(SortField.TITLE)), ids(ListSort(SortField.PUBLISHED, descending = true)))
        assertEquals(listOf(3L, 1L, 4L), ids(ListSort(SortField.TITLE), " dune "))
        assertEquals(listOf(2L), ids(ListSort(SortField.TITLE), "austen"))
    }

    @Test
    fun theDrawerListFallsBackToTheCopyWhenTheServerCantBeReached() = runTest {
        var failure: IOException? = IOException("offline")
        var fresh = 0
        val remote = object : BookListRemote {
            override suspend fun query(path: String, body: ListQueryBody): BooksPage {
                failure?.let { throw it }
                return BooksPage(listOf(book(9)), 1, 0, body.pagination.size)
            }

            override suspend fun routeBooks(path: String, page: Int, size: Int, sort: String, order: String, collapseLinked: Boolean) = error("unused")
        }
        val offline = object : WantToReadOffline {
            override suspend fun copy() = listOf(book(2, "B"), book(1, "A"))
            override fun loadedFromServer() { fresh++ }
        }
        val source = BookSource.WantToRead("Want to read")
        val loader = BookListLoader(remote, source, ListSort(SortField.TITLE), null, offline)
        // The whole copy on page 0, and nothing after it.
        assertEquals(listOf(1L, 2L) to 2, loader.load(0, 60).let { (items, total) -> items.map { it.id } to total })
        assertEquals(emptyList<BookCard>() to 2, loader.load(1, 60))
        assertEquals(0, fresh)

        // The server answered (an error of its own): that shows, not the copy.
        failure = ApiException(500, "boom")
        assertTrue(runCatching { BookListLoader(remote, source, ListSort(), null, offline).load(0, 60) }.exceptionOrNull() is ApiException)

        // Back online: the server's list, and a fresh copy asked for.
        failure = null
        assertEquals(listOf(9L), loader.load(0, 60).first.map { it.id })
        assertEquals(1, fresh)
    }
}
