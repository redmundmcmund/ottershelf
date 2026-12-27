package io.github.ottershelf.feature.requests.manage

import io.github.ottershelf.core.model.Release
import io.github.ottershelf.core.model.ReleaseCriteria
import io.github.ottershelf.core.model.ReleaseInspection
import io.github.ottershelf.core.model.ReleaseSearchResult
import io.github.ottershelf.core.model.RequestDownload
import io.github.ottershelf.core.model.RequestReview
import io.github.ottershelf.core.model.RequestSeed
import io.github.ottershelf.core.network.ApiException
import io.github.ottershelf.core.network.ServerFeatures
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** A request's page and the release picker, against a server that keeps what it is told. */
@OptIn(ExperimentalCoroutinesApi::class)
class RequestDetailViewModelTest {
    private val scheduler = TestCoroutineScheduler()
    private val main = StandardTestDispatcher(scheduler)
    private val manager = RequestAccess(meId = 1, canManage = true)
    private val all = setOf(ServerFeatures.REQUEST_REVIEW_HOLD)

    @Before fun setUp() = Dispatchers.setMain(main)
    @After fun tearDown() = Dispatchers.resetMain()

    private fun vm(remote: FakeRequestsRemote, access: RequestAccess = manager, approving: Boolean = false) =
        RequestDetailViewModel(1, remote, { access }, approving)

    @Test
    fun approvingPreselectsWhereItGoes() = runTest(scheduler) {
        val remote = FakeRequestsRemote(request(1).copy(targetLibraryId = 1, targetFolderId = 12))
        val vm = vm(remote, approving = true)
        advanceUntilIdle()
        assertEquals(RequestAsk.Approve, vm.state.value.ask)
        assertEquals(1L to 12L, vm.state.value.libraryId to vm.state.value.folderId)
        vm.setLibrary(2)
        assertEquals(21L, vm.state.value.folderId)
        vm.approve("fine"); advanceUntilIdle()
        assertEquals(listOf("approve 1 2 21 fine"), remote.calls)
        assertEquals("approved", vm.state.value.item!!.status)
        assertNull(vm.state.value.ask)
    }

    @Test
    fun withNoDefaultNothingIsPicked() = runTest(scheduler) {
        val remote = FakeRequestsRemote(request(1)).apply { library = null }
        val vm = vm(remote, approving = true)
        advanceUntilIdle()
        assertNull(vm.state.value.libraryId)
    }

    @Test
    fun stoppingDeletesFilesOnlyWhereTheClientAlwaysDoes() = runTest(scheduler) {
        val moving = RequestDownload(9, "downloading", alwaysDeletesRemote = true)
        val remote = FakeRequestsRemote(request(1, "downloading", download = moving))
        val vm = vm(remote)
        advanceUntilIdle()
        vm.cancelDownload(); advanceUntilIdle()
        remote.requests[1] = request(1, "downloading", download = moving.copy(alwaysDeletesRemote = false))
        vm.refresh(); advanceUntilIdle()
        vm.cancel(); advanceUntilIdle()
        assertEquals(listOf("cancelDownload 1 9 true", "cancel 1 false"), remote.calls)
    }

    @Test
    fun aHeldImportIsReviewedAndFiled() = runTest(scheduler) {
        val remote = FakeRequestsRemote(request(1, "needs_review")).apply { reviewed = RequestReview(1, bookDockFileId = 4, canFile = true) }
        val vm = vm(remote)
        advanceUntilIdle()
        assertTrue(vm.state.value.review!!.canFile)
        vm.fileImport(); advanceUntilIdle()
        assertEquals("available", vm.state.value.item!!.status)
        assertNull(vm.state.value.review)
    }

    @Test
    fun onlyATorrentIsAskedAboutSeeding() = runTest(scheduler) {
        val remote = FakeRequestsRemote(request(1, "available", download = RequestDownload(9, "completed", source = "nzb_file")))
        remote.seeding = RequestSeed(9, seeding = true)
        val vm = vm(remote)
        advanceUntilIdle()
        assertNull(vm.state.value.seed)
        remote.requests[1] = request(1, "available", download = RequestDownload(9, "completed", source = "magnet"))
        vm.refresh(); advanceUntilIdle()
        assertNotNull(vm.state.value.seed)
        vm.removeDownload(deleteFiles = false); advanceUntilIdle()
        assertTrue("remove 1 9 false" in remote.calls)
    }

    @Test
    fun aDeletedRequestsPageCloses() = runTest(scheduler) {
        val remote = FakeRequestsRemote(request(1, "rejected"))
        val vm = vm(remote)
        advanceUntilIdle()
        vm.delete(); advanceUntilIdle()
        vm.closed.first()
        assertEquals(listOf("delete 1 false"), remote.calls)
    }

    @Test
    fun aRefusalIsToldAndTheRequestReadAgain() = runTest(scheduler) {
        val remote = FakeRequestsRemote(request(1))
        val vm = vm(remote)
        advanceUntilIdle()
        remote.refuse = ApiException(409, "Someone was first")
        remote.requests[1] = request(1, "approved")
        vm.reject(null); advanceUntilIdle()
        assertEquals("Someone was first", vm.notices.first().detail)
        assertEquals("approved", vm.state.value.item!!.status)
        assertFalse(vm.state.value.busy)
    }

    @Test
    fun closingFindsBooksThoughTheDockIsRefused() = runTest(scheduler) {
        val remote = FakeRequestsRemote(request(1, "approved"))
        val vm = vm(remote)
        advanceUntilIdle()
        vm.ask(RequestAsk.Close); advanceUntilIdle()
        assertEquals(listOf(7L), vm.state.value.closeChoices.map { it.bookId })
        vm.close(vm.state.value.closeChoices[0]); advanceUntilIdle()
        assertEquals(listOf("close 1 7 null"), remote.calls)
    }

    // --- picking a release ---

    private val release = Release(indexerId = 2, indexerName = "I", guid = "g", title = "R", formats = listOf("epub"), seeders = 1, score = 90.0)
    private fun picker(remote: FakeRequestsRemote, features: Set<String> = all) = ReleasesViewModel(1, remote, { manager }, { features })

    @Test
    fun aReleaseIsReadBeforeItIsSentAndSentOnce() = runTest(scheduler) {
        val remote = FakeRequestsRemote(request(1, "approved")).apply { releases = ReleaseSearchResult(listOf(release), ReleaseCriteria("R")) }
        val vm = picker(remote)
        advanceUntilIdle()
        vm.open(release)
        vm.sendOpen()
        advanceUntilIdle()
        assertTrue("not before its files are known", remote.calls.none { it.startsWith("grab") })
        vm.setHold(true); vm.setClient(2)
        vm.sendOpen(); vm.sendOpen(); advanceUntilIdle()
        assertEquals(listOf("grab admin/book-requests 1 2:g 2 true"), remote.calls.filter { it.startsWith("grab") })
        vm.sent.first()
    }

    @Test
    fun aReleaseWithNoBookIsNotSent() = runTest(scheduler) {
        val remote = FakeRequestsRemote(request(1, "approved")).apply { inspection = ReleaseInspection("no_supported_file") }
        val vm = picker(remote)
        advanceUntilIdle()
        vm.open(release); advanceUntilIdle()
        vm.sendOpen(); advanceUntilIdle()
        assertTrue(remote.calls.none { it.startsWith("grab") })
    }

    @Test
    fun anOlderServerIsNeverAskedToHold() = runTest(scheduler) {
        val remote = FakeRequestsRemote(request(1, "approved"))
        val vm = picker(remote, features = emptySet())
        advanceUntilIdle()
        vm.setHold(true)
        vm.send(Grab.Magnet("magnet:?x")); advanceUntilIdle()
        assertTrue("grab admin/book-requests 1 Magnet null false" in remote.calls)
    }

    @Test
    fun releasesSortAndNarrow() {
        val b = release.copy(guid = "b", formats = listOf("PDF"), seeders = 9, sizeBytes = 5, publishedAt = "2026-01-01")
        val s = ReleasesUiState(searching = false, result = ReleaseSearchResult(listOf(release, b)))
        assertEquals(listOf("epub", "pdf"), s.formats)
        assertEquals(listOf("g", "b"), s.shown.map { it.guid })
        for (sort in listOf(ReleaseSort.Seeders, ReleaseSort.Size, ReleaseSort.Newest)) assertEquals("$sort", "b", s.copy(sort = sort).shown[0].guid)
        assertEquals(listOf("b"), s.copy(format = "pdf").shown.map { it.guid })
    }
}
