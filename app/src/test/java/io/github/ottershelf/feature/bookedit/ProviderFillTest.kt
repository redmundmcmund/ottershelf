package io.github.ottershelf.feature.bookedit

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import io.github.ottershelf.core.model.AuthorRef
import io.github.ottershelf.core.model.BookDetail
import io.github.ottershelf.core.model.BookFile
import io.github.ottershelf.core.network.ApiJson
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException

/**
 * Filling the full editor's form from the metadata providers: Auto-fill (`refresh-metadata?preview=true`)
 * and Find a match (`metadata-fetch/stream`). Nothing is saved by either; Save sends what changed.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ProviderFillTest {

    private val book = BookDetail(
        id = 5,
        title = "A Study in Scarlet",
        authors = listOf(AuthorRef(1, "Arthur Conan Doyle")),
        publisher = "Ward Lock",
        isbn13 = "9780140439083",
        coverSource = "extracted",
        files = listOf(BookFile(10, format = "epub", role = "primary")),
        updatedAt = "2026-09-01T00:00:00.000Z",
    )

    private val found = ProviderMetadata(
        provider = "hardcover",
        providerId = "42",
        title = "A Study in Scarlet",
        subtitle = "A Sherlock Holmes Novel",
        authors = listOf("Arthur  Conan Doyle"),
        description = "<p>Holmes &amp; Watson</p><p>meet.</p>",
        publisher = "Penguin",
        publishedDate = "2001-02-27T00:00:00Z",
        pageCount = 176,
        isbn13 = "978-0-14-043908-3",
        seriesName = "Sherlock Holmes",
        seriesIndex = "1",
        seriesMemberships = listOf(ProviderSeries("Sherlock Holmes", "1"), ProviderSeries("Penguin Classics", "12")),
        genres = listOf("Mystery", "mystery", "Crime"),
        coverUrl = "https://covers.example.com/42.jpg",
    )

    // --- the pure part ------------------------------------------------------------------------------

    @Test
    fun changesListOnlyWhatDiffersAsSaveWouldSeeIt() {
        val form = EditForm.of(book)
        val changes = ProviderFill.changes(form, found, locked = emptyList(), comic = false)
        // The same title, the same author but for spacing, and the same ISBN with hyphens are no change.
        assertEquals(
            listOf(LockGroup.SUBTITLE, LockGroup.SERIES, LockGroup.DESCRIPTION, LockGroup.PUBLISHER, LockGroup.PUBLISHED, LockGroup.PAGES, LockGroup.GENRES),
            changes.map { it.group },
        )
        val publisher = changes.first { it.group == LockGroup.PUBLISHER }
        assertEquals("Ward Lock", publisher.now)
        assertEquals("Penguin", publisher.found)
        assertEquals("Sherlock Holmes #1; Penguin Classics #12", changes.first { it.group == LockGroup.SERIES }.found)
    }

    @Test
    fun applyFillsTheFormInTheServersShapes() {
        val form = EditForm.of(book)
        val all = ProviderFill.changes(form, found, emptyList(), comic = false).map { it.group }
        val next = ProviderFill.apply(form, found, all, locked = emptyList())
        assertEquals("Holmes & Watson\n\nmeet.", next.description)
        assertEquals("2001-02-27", next.published) // a timestamp's date part
        assertEquals("176", next.pages)
        assertEquals(listOf("Mystery", "Crime"), next.genres) // repeats in any case dropped
        assertEquals(listOf(SeriesEntry("Penguin Classics", "12")), next.otherSeries)
        val body = ApiJson.encodeToString(JsonObject.serializer(), MetadataChanges.of(form, next).body())
        assertTrue(body, "\"publishedDate\":\"2001-02-27\"" in body)
        assertTrue(body, "\"pageCount\":176" in body)
        assertFalse(body, "\"title\"" in body)
        assertFalse(body, "\"isbn13\"" in body)
    }

    @Test
    fun aLockedFieldIsShownButNeverTaken() {
        val form = EditForm.of(book)
        val locked = listOf("publisher")
        val changes = ProviderFill.changes(form, found, locked, comic = false)
        assertTrue(changes.first { it.group == LockGroup.PUBLISHER }.locked)
        val next = ProviderFill.apply(form, found, changes.map { it.group }, locked)
        assertEquals("Ward Lock", next.publisher)
    }

    @Test
    fun anEmptyValueNeverClearsAField() {
        val form = EditForm.of(book)
        val bare = ProviderMetadata(title = "  ", publisher = "", authors = emptyList(), pageCount = 0)
        assertTrue(ProviderFill.changes(form, bare, emptyList(), comic = false).isEmpty())
    }

    @Test
    fun aYearAloneFillsPublished() {
        val form = EditForm.of(book)
        val next = ProviderFill.filled(form, ProviderMetadata(publishedDate = "March 1887", publishedYear = 1887), LockGroup.PUBLISHED)
        assertEquals("1887", next?.published)
        assertNull(ProviderFill.filled(form, ProviderMetadata(publishedDate = "someday"), LockGroup.PUBLISHED))
    }

    @Test
    fun theServersJsonDecodes() {
        // A candidate as the stream sends it: seriesIndex a string now, a number from older servers.
        val candidate = ApiJson.decodeFromString(
            ProviderMetadata.serializer(),
            """{"provider":"google","providerId":"x1","title":"Dune","authors":["Frank Herbert"],"seriesIndex":2,"seriesTotalBooks":6,"cache":{"servedAt":"x"}}""",
        )
        assertEquals("2", candidate.seriesIndex)
        val preview = ApiJson.decodeFromString(
            RefreshPreview.serializer(),
            """{"metadata":{"title":"Dune","seriesIndex":"2.5","communityRatings":[]},"diagnostics":{"reason":null,"activeProviders":["google"],"candidateProviders":["google"],"candidateCount":3,"resolvedFieldCount":2}}""",
        )
        assertEquals("2.5", preview.metadata.seriesIndex)
        assertEquals(listOf("google"), preview.diagnostics.candidateProviders)
    }

    // --- the screen -----------------------------------------------------------------------------------

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class Fake(var book: BookDetail) : BookEditRemote {
        var preview = RefreshPreview()
        var previewError: Exception? = null
        var candidates = listOf<ProviderMetadata>()
        val searched = mutableListOf<String>()
        val saved = mutableListOf<JsonObject>()

        override suspend fun book(bookId: Long) = book
        override suspend fun saveMetadata(bookId: Long, body: JsonObject): BookDetail {
            saved += body
            return book
        }
        override suspend fun setLocks(bookId: Long, lockedFields: List<String>) = book.copy(lockedFields = lockedFields).also { book = it }
        override suspend fun authors(query: String) = emptyList<AuthorSuggestion>()
        override suspend fun series(query: String) = emptyList<SeriesSuggestion>()
        override suspend fun coverProvider(): String? = null
        override suspend fun searchCovers(title: String, author: String?, audiobook: Boolean, provider: String) = emptyList<CoverResult>()
        override suspend fun uploadCover(bookId: Long, jpeg: ByteArray) = Unit
        override suspend fun coverFromUrl(bookId: Long, url: String) = Unit
        override suspend fun removeCustomCover(bookId: Long): String? = null
        override suspend fun extractCover(bookId: Long) = false

        override suspend fun previewRefresh(bookId: Long): RefreshPreview {
            previewError?.let { throw it }
            return preview
        }

        override fun searchProviders(bookId: Long, title: String, author: String, isbn: String): Flow<ProviderMetadata> = flow {
            searched += "$title|$author|$isbn"
            candidates.forEach { emit(it) }
        }

        override suspend fun providerLabels(bookId: Long) = mapOf("hardcover" to "Hardcover")
    }

    private object NoPhotos : CoverPhotos {
        override suspend fun fromPicker(uri: android.net.Uri) = error("unused")
        override suspend fun fromCamera(photo: File, frame: CameraFrame?) = error("unused")
        override suspend fun bytes(file: File) = ByteArray(0)
        override fun discard(file: File) = Unit
    }

    private fun vm(fake: Fake) = BookEditViewModel(
        bookId = 5,
        remote = fake,
        canEdit = true,
        coverOf = { null },
        publish = { _, _, _ -> },
        photos = NoPhotos,
        debounceMs = 10,
        coverPreview = { "proxy:$it" },
    )

    @Test
    fun autoFillFillsTheFormSavesNothingAndOffersTheCover() = runTest(dispatcher) {
        val fake = Fake(book).apply { preview = RefreshPreview(found, FillDiagnostics(candidateProviders = listOf("hardcover"))) }
        val vm = vm(fake)
        advanceUntilIdle()
        vm.autoFill()
        advanceUntilIdle()
        val s = vm.state.value
        assertEquals("Penguin", s.form.publisher)
        assertEquals(FillMessage.Filled(7, listOf("hardcover")), s.fillMessage)
        assertTrue(fake.saved.isEmpty())
        assertTrue(s.dirty)
        val cover = s.pendingCover as PendingCover.Online
        assertEquals("https://covers.example.com/42.jpg", cover.result.url)
        assertEquals("proxy:https://covers.example.com/42.jpg", cover.result.preview)
        assertEquals("Hardcover", cover.result.source)

        vm.save()
        advanceUntilIdle()
        assertEquals(1, fake.saved.size)
        assertEquals("Penguin", (fake.saved.single()["publisher"] as kotlinx.serialization.json.JsonPrimitive).content)
    }

    @Test
    fun autoFillWithNothingSaysWhy() = runTest(dispatcher) {
        val fake = Fake(book).apply { preview = RefreshPreview(diagnostics = FillDiagnostics(reason = "no_candidates")) }
        val vm = vm(fake)
        advanceUntilIdle()
        vm.autoFill()
        advanceUntilIdle()
        assertEquals(FillMessage.Empty("no_candidates"), vm.state.value.fillMessage)
        assertFalse(vm.state.value.dirty)
    }

    @Test
    fun autoFillOfflineSaysSoAndKeepsTheForm() = runTest(dispatcher) {
        val fake = Fake(book).apply { previewError = IOException("offline") }
        val vm = vm(fake)
        advanceUntilIdle()
        vm.setTitle("Typed")
        vm.autoFill()
        advanceUntilIdle()
        assertEquals(FillMessage.Failed(EditError.Offline), vm.state.value.fillMessage)
        assertEquals("Typed", vm.state.value.form.title)
        assertFalse(vm.state.value.autoFilling)
    }

    @Test
    fun aMatchTakesOnlyTheTickedFieldsAndItsCoverOnlyIfTicked() = runTest(dispatcher) {
        val fake = Fake(book).apply { candidates = listOf(found, found.copy(), found.copy(providerId = "43", title = "Other")) }
        val vm = vm(fake)
        advanceUntilIdle()
        vm.openMatchSearch()
        advanceUntilIdle()
        assertEquals(listOf("A Study in Scarlet|Arthur Conan Doyle|9780140439083"), fake.searched)
        val results = vm.state.value.matchSearch!!.results!!
        assertEquals(2, results.size) // the same record twice shows once
        assertEquals("proxy:https://covers.example.com/42.jpg", results.first().preview)

        vm.pickMatch(results.first())
        assertEquals(7, vm.state.value.matchSearch!!.chosen.size) // every change ticked
        vm.toggleMatchField(LockGroup.PUBLISHER)
        vm.applyMatch()
        val s = vm.state.value
        assertNull(s.matchSearch)
        assertEquals("Ward Lock", s.form.publisher) // unticked
        assertEquals("A Sherlock Holmes Novel", s.form.subtitle)
        assertEquals(FillMessage.Filled(6, listOf("hardcover")), s.fillMessage)
        assertNull(s.pendingCover) // the cover wasn't ticked
        assertTrue(fake.saved.isEmpty())
    }

    @Test
    fun aMatchsTickedCoverIsShownToConfirm() = runTest(dispatcher) {
        val fake = Fake(book).apply { candidates = listOf(found) }
        val vm = vm(fake)
        advanceUntilIdle()
        vm.openMatchSearch()
        advanceUntilIdle()
        vm.pickMatch(vm.state.value.matchSearch!!.results!!.single())
        vm.toggleMatchCover()
        vm.applyMatch()
        assertEquals("https://covers.example.com/42.jpg", (vm.state.value.pendingCover as PendingCover.Online).result.url)
    }

    @Test
    fun aLockedCoverIsNotOffered() = runTest(dispatcher) {
        val fake = Fake(book.copy(lockedFields = listOf("cover"))).apply { preview = RefreshPreview(found) }
        val vm = vm(fake)
        advanceUntilIdle()
        vm.autoFill()
        advanceUntilIdle()
        assertNull(vm.state.value.pendingCover)
    }
}
