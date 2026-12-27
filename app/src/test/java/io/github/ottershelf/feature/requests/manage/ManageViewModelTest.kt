package io.github.ottershelf.feature.requests.manage

import io.github.ottershelf.core.model.BulkRequestFailure
import io.github.ottershelf.core.model.BulkRequestResult
import io.github.ottershelf.core.network.ApiException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ManageViewModelTest {
    private val scheduler = TestCoroutineScheduler()
    private val manager = RequestAccess(meId = 1, canManage = true)

    @Before fun setUp() = Dispatchers.setMain(StandardTestDispatcher(scheduler))
    @After fun tearDown() = Dispatchers.resetMain()

    private fun vm(remote: RequestsRemote) = ManageViewModel(remote) { manager }

    @Test
    fun loadsTheListItsCountsAndWhoAsked() = runTest(scheduler) {
        val remote = FakeRequestsRemote(request(1), request(2))
        val vm = vm(remote)
        vm.reload(); advanceUntilIdle()
        val s = vm.state.value
        assertEquals(listOf(1L, 2L), s.items.map { it.id })
        assertEquals(2, s.counts!!.needs_action)
        assertEquals(listOf("Amy", "zoe"), s.requesters.map { it.shownName })
        assertFalse(s.hasMore)
    }

    @Test
    fun aServerBeforeTheViewsIsAskedTheOldWay() = runTest(scheduler) {
        val remote = FakeRequestsRemote(request(1)).apply { refuseCounts = ApiException(404, "Not found") }
        val vm = vm(remote)
        vm.reload(); advanceUntilIdle()
        assertTrue(vm.state.value.legacy)
        assertTrue("no request with a view the server would refuse", remote.lists.all { it.third })
        assertEquals(1, vm.state.value.items.size)
    }

    @Test
    fun typingAsksOnceAndStartsFromTheFirstPage() = runTest(scheduler) {
        val remote = FakeRequestsRemote(*(1L..5L).map { request(it) }.toTypedArray()).apply { pageSize = 2 }
        val vm = vm(remote)
        vm.reload(); advanceUntilIdle()
        vm.loadMore(); advanceUntilIdle()
        assertEquals(4, vm.state.value.items.size)
        remote.lists.clear()
        vm.setQuery("a"); vm.setQuery("ab"); vm.setQuery("abc"); advanceUntilIdle()
        assertEquals(listOf("abc" to 1), remote.lists.map { it.first.query to it.second })
    }

    @Test
    fun itFollowsWhatMovesOnlyWhileShown() = runTest(scheduler) {
        val remote = FakeRequestsRemote(request(1, "downloading"))
        val vm = vm(remote)
        vm.setShown(true); runCurrent()
        val before = remote.lists.size
        advanceTimeBy(25_000)
        assertEquals(before + 2, remote.lists.size)
        vm.setShown(false)
        advanceTimeBy(60_000)
        assertEquals(before + 2, remote.lists.size)
    }

    @Test
    fun nothingMovingIsNotAskedAgain() = runTest(scheduler) {
        val remote = FakeRequestsRemote(request(1, "available"))
        val vm = vm(remote)
        vm.setShown(true); runCurrent()
        advanceTimeBy(60_000)
        assertEquals(1, remote.lists.size)
        vm.setShown(false)
    }

    @Test
    fun approvingWithNowhereToGoOpensItsPage() = runTest(scheduler) {
        val remote = FakeRequestsRemote(request(1))
        val vm = vm(remote)
        vm.reload(); advanceUntilIdle()
        remote.refuse = ApiException(400, "Pick a destination", "BOOK_REQUEST_DESTINATION_REQUIRED")
        vm.approve(vm.state.value.items[0]); advanceUntilIdle()
        assertEquals(1L, vm.needsDestination.first())
    }

    @Test
    fun approvingSaysWhatWentWrong() = runTest(scheduler) {
        val remote = FakeRequestsRemote(request(1))
        val vm = vm(remote)
        vm.reload(); advanceUntilIdle()
        remote.refuse = ApiException(409, "Already decided")
        vm.approve(vm.state.value.items[0]); advanceUntilIdle()
        assertEquals("Already decided", vm.notices.first().detail)
        assertTrue(vm.state.value.busy.isEmpty())
        assertEquals("what was listed stays", 1, vm.state.value.items.size)
    }

    @Test
    fun aSelectionActsOnlyOnWhatAllOfItAllows() = runTest(scheduler) {
        val remote = FakeRequestsRemote(request(1), request(2, "rejected"), request(3))
        val vm = vm(remote)
        vm.reload(); advanceUntilIdle()
        vm.toggle(1); vm.toggle(2)
        assertFalse(vm.allowed(BulkAction.Approve))
        assertFalse(vm.allowed(BulkAction.Delete))
        vm.ask(BulkAction.Delete)
        assertNull(vm.state.value.asking)
        vm.runOnSelection(BulkAction.Delete); advanceUntilIdle()
        assertTrue(remote.calls.isEmpty())
        vm.toggle(2); vm.toggle(3)
        vm.ask(BulkAction.Reject)
        vm.runOnSelection(BulkAction.Reject, "no"); advanceUntilIdle()
        assertEquals(listOf("reject 2 no"), remote.calls)
        assertTrue(vm.state.value.selected.isEmpty())
        assertNull(vm.state.value.asking)
    }

    @Test
    fun aBigSelectionGoesInTheServersBatchesAndKeepsWhatFailed() = runTest(scheduler) {
        val remote = FakeRequestsRemote(*(1L..150L).map { request(it) }.toTypedArray())
        remote.pageSize = 200
        val vm = vm(remote)
        vm.reload(); advanceUntilIdle()
        (1L..150L).forEach(vm::toggle)
        remote.bulkResult = BulkRequestResult(listOf(BulkRequestFailure(3, "Book 3", "No library")))
        vm.runOnSelection(BulkAction.Approve); advanceUntilIdle()
        assertEquals(listOf("approve 100", "approve 50"), remote.calls)
        assertEquals(setOf(3L), vm.state.value.selected)
        assertEquals("Book 3: No library", vm.notices.first().detail)
    }
}
