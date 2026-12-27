package io.github.ottershelf.feature.requests.manage

import io.github.ottershelf.core.model.AuthUser
import io.github.ottershelf.core.model.BookRequestItem
import io.github.ottershelf.core.model.BookRequestSummary
import io.github.ottershelf.core.model.FulfilChoice
import io.github.ottershelf.core.model.Release
import io.github.ottershelf.core.model.ReleaseInspection
import io.github.ottershelf.core.model.RequestDownload
import io.github.ottershelf.core.model.RequestSubscriber
import io.github.ottershelf.core.network.ApiJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Who may do what, and what exactly is sent: the server refuses any field it doesn't know. */
class RequestRulesTest {

    private val manager = RequestAccess(meId = 1, canManage = true)
    private val fulfiller = RequestAccess(meId = 1, canSelfFulfil = true)
    private val reader = RequestAccess(meId = 1)

    @Test
    fun managingComesFromTheServersPermissions() {
        fun user(vararg permissions: String, superuser: Boolean = false) =
            ApiJson.decodeFromString(AuthUser.serializer(), """{"id":1,"username":"u","isSuperuser":$superuser,"permissions":[${permissions.joinToString { "\"$it\"" }}]}""")
        assertEquals(RequestAccess(), RequestAccess.of(null))
        assertEquals(reader, RequestAccess.of(user("book_request_access")))
        assertEquals(manager, RequestAccess.of(user("book_request_access", "manage_book_requests")))
        assertEquals(fulfiller, RequestAccess.of(user("book_request_access", "book_request_self_fulfill")))
        // Without plain access the server refuses all of it.
        assertEquals(reader, RequestAccess.of(user("manage_book_requests")))
        assertTrue(RequestAccess.of(user(superuser = true)).canManage)
    }

    @Test
    fun onlyAManagerDecidesClosesAndDeletes() {
        val pending = request(5, "pending", userId = 1)
        val done = request(6, "available", userId = 1)
        assertTrue(manager.canDecide(pending) && manager.canClose(pending) && manager.canDelete(done))
        for (a in listOf(fulfiller, reader)) assertFalse(a.canDecide(pending) || a.canClose(pending) || a.canDelete(done))
        assertFalse("a decided one can't be decided again", manager.canDecide(request(7, "approved")))
    }

    @Test
    fun aSelfFulfillerHasOnlyTheirOwn() {
        assertTrue(fulfiller.canPickRelease(request(1, "approved", userId = 1)))
        assertFalse(fulfiller.canPickRelease(request(2, "approved", userId = 2)))
        assertTrue("one they took on", fulfiller.canPickRelease(request(3, "approved", userId = 2).copy(fulfillerUserId = 1)))
        assertFalse("one another took on", fulfiller.canPickRelease(request(4, "approved", userId = 1).copy(fulfillerUserId = 2)))
        assertFalse(reader.canFulfil(request(5, "approved", userId = 1)))
        assertEquals("admin/book-requests", manager.base)
        assertEquals("book-request-fulfilment", fulfiller.base)
    }

    @Test
    fun cancellingLeavingAndHiding() {
        val moving = request(1, "downloading", userId = 1, download = RequestDownload(9, "downloading"))
        assertTrue(reader.canCancel(moving))
        assertFalse(reader.canCancel(moving.copy(userId = 2)))
        assertFalse(reader.canCancel(moving.copy(status = "available")))
        assertTrue(manager.canCancelDownload(moving))
        assertFalse(manager.canCancelDownload(moving.copy(download = null)))
        val joined = request(2, "approved", userId = 2).copy(subscribers = listOf(RequestSubscriber(1)))
        assertTrue(reader.canLeave(joined))
        assertFalse(reader.canLeave(joined.copy(userId = 1)))
        assertFalse(reader.canLeave(joined.copy(subscribers = emptyList())))
        assertTrue(reader.canDismiss(request(3, "rejected")))
        assertFalse(reader.canDismiss(request(3, "pending")))
    }

    @Test
    fun theBadgeCountsEveryonesForAManager() {
        val s = ApiJson.decodeFromString(BookRequestSummary.serializer(), """{"mine":2,"mineTotal":9,"active":7,"pending":3}""")
        assertEquals(7, s.badge(manages = true))
        assertEquals(2, s.badge(manages = false))
    }

    @Test
    fun listPaths() {
        val f = RequestFilter(RequestView.InProgress, " a&b ", RequestSort.Requester, "comic", 4)
        assertEquals(
            "admin/book-requests?page=2&limit=50&sortBy=requester&sortDir=asc&view=in_progress&q=a%26b&mediaKind=comic&requesterUserId=4",
            RequestPaths.list(f, 2, legacy = false),
        )
        assertEquals("admin/book-requests/view-counts?q=a%26b&mediaKind=comic&requesterUserId=4", RequestPaths.counts(f))
        assertEquals("admin/book-requests/view-counts", RequestPaths.counts(RequestFilter()))
        assertEquals("admin/book-requests?page=1&limit=50&sortBy=createdAt&sortDir=desc&status=pending", RequestPaths.list(RequestFilter(query = "x"), 1, legacy = true))
        assertEquals("admin/book-requests?page=1&limit=50&sortBy=createdAt&sortDir=desc", RequestPaths.list(RequestFilter(view = null), 1, legacy = true))
    }

    @Test
    fun bodies() {
        assertEquals("""{"decisionNote":"ok","targetLibraryId":3,"targetFolderId":4}""", RequestBodies.decide(3, 4, " ok ").toString())
        assertEquals("{}", RequestBodies.decide(null, null, "  ").toString())
        assertEquals("""{"ids":[1,2],"decisionNote":"no"}""", RequestBodies.bulk(listOf(1, 2), "no").toString())
        assertEquals("""{"matchedBookId":8}""", RequestBodies.close(FulfilChoice(bookId = 8, title = "T"), null).toString())
        assertEquals("""{"bookDockFileId":9}""", RequestBodies.close(FulfilChoice(dockFileId = 9, title = "T"), "").toString())
        assertEquals("{}", RequestBodies.deleteFiles(false).toString())
        assertEquals("""{"language":null}""", RequestBodies.language(null).toString())
        assertEquals(
            """{"title":"T","authors":["A"],"isbn":null,"language":"en","preferredFormats":["epub"]}""",
            RequestBodies.search(ReleaseQuery(" T ", listOf("A"), " ", "en", listOf("epub"))).toString(),
        )
        val release = Release(indexerId = 2, indexerName = "I", guid = "g", title = "R")
        assertEquals("""{"indexerId":2,"releaseGuid":"g","downloadClientId":5,"holdForReview":true}""", RequestBodies.grab(Grab.Found(release), 5, true).toString())
        assertEquals("""{"magnet":"magnet:?x"}""", RequestBodies.grab(Grab.Magnet("magnet:?x "), null, false).toString())
    }

    @Test
    fun whatTheServerLeavesOutParses() {
        val i = ApiJson.decodeFromString(
            ReleaseInspection.serializer(),
            """{"status":"metadata_unavailable","files":[],"totalFiles":null,"units":[{"mediaKind":"ebook","title":null,"contentFileCount":1,"sizeBytes":null}],"unitCount":1}""",
        )
        assertEquals(0, i.totalFiles)
        assertFalse(i.blocksGrab)
        val r = ApiJson.decodeFromString(BookRequestItem.serializer(), """{"id":1,"userId":2,"title":"T","status":"pending","download":null,"seriesIndex":1.5}""")
        assertEquals(1.5, r.seriesIndex!!, 0.0)
    }
}
