package io.github.ottershelf.feature.requests.manage

import io.github.ottershelf.core.model.BookRequestItem
import io.github.ottershelf.core.model.BookRequestPage
import io.github.ottershelf.core.model.BulkRequestResult
import io.github.ottershelf.core.model.DownloadClientOption
import io.github.ottershelf.core.model.FulfilChoice
import io.github.ottershelf.core.model.Release
import io.github.ottershelf.core.model.ReleaseInspection
import io.github.ottershelf.core.model.ReleaseSearchResult
import io.github.ottershelf.core.model.RequestDownload
import io.github.ottershelf.core.model.RequestLibrary
import io.github.ottershelf.core.model.RequestLibraryFolder
import io.github.ottershelf.core.model.RequestRequester
import io.github.ottershelf.core.model.RequestReview
import io.github.ottershelf.core.model.RequestSeed
import io.github.ottershelf.core.model.RequestViewCounts

/** A server with [requests] in it; every changing call is noted in [calls], and [refuse] makes the next ones fail. */
internal class FakeRequestsRemote(vararg items: BookRequestItem) : RequestsRemote {
    val requests = LinkedHashMap<Long, BookRequestItem>().apply { items.forEach { put(it.id, it) } }
    val calls = mutableListOf<String>()
    val lists = mutableListOf<Triple<RequestFilter, Int, Boolean>>()
    var refuse: Exception? = null
    var refuseCounts: Exception? = null
    var bulkResult = BulkRequestResult()
    var pageSize = 50
    var library: Long? = 1

    private fun call(what: String) {
        calls += what
        refuse?.let { throw it }
    }

    private fun set(id: Long, change: (BookRequestItem) -> BookRequestItem): BookRequestItem =
        change(requests.getValue(id)).also { requests[id] = it }

    override suspend fun list(filter: RequestFilter, page: Int, legacy: Boolean): BookRequestPage {
        lists += Triple(filter, page, legacy)
        refuse?.let { throw it }
        val all = requests.values.toList()
        return BookRequestPage(all.drop((page - 1) * pageSize).take(pageSize), all.size)
    }

    override suspend fun viewCounts(filter: RequestFilter): RequestViewCounts {
        refuseCounts?.let { throw it }
        return RequestViewCounts(active = requests.size, needs_action = requests.size)
    }

    override suspend fun requesters() = listOf(RequestRequester(2, "zoe"), RequestRequester(1, "amy", "Amy"))
    override suspend fun request(id: Long) = requests[id] ?: throw io.github.ottershelf.core.network.ApiException(404, "Not found")

    override suspend fun approve(id: Long, libraryId: Long?, folderId: Long?, note: String?): BookRequestItem {
        call("approve $id $libraryId $folderId $note")
        return set(id) { it.copy(status = "approved") }
    }
    override suspend fun reject(id: Long, note: String?): BookRequestItem {
        call("reject $id $note")
        return set(id) { it.copy(status = "rejected") }
    }
    override suspend fun approveAll(ids: List<Long>): BulkRequestResult { call("approve ${ids.size}"); return bulkResult }
    override suspend fun rejectAll(ids: List<Long>, note: String?): BulkRequestResult { call("reject ${ids.size} $note"); return bulkResult }
    override suspend fun deleteAll(ids: List<Long>): BulkRequestResult { call("delete ${ids.size}"); return bulkResult }
    override suspend fun delete(id: Long, deleteFiles: Boolean) { call("delete $id $deleteFiles"); requests.remove(id) }
    override suspend fun close(id: Long, choice: FulfilChoice?, note: String?): BookRequestItem {
        call("close $id ${choice?.bookId} ${choice?.dockFileId}")
        return set(id) { it.copy(status = "available", matchedBookId = choice?.bookId) }
    }
    override suspend fun cancel(id: Long, deleteFiles: Boolean): BookRequestItem {
        call("cancel $id $deleteFiles")
        return set(id) { it.copy(status = "cancelled", download = null) }
    }
    override suspend fun cancelDownload(id: Long, downloadId: Long, deleteFiles: Boolean): BookRequestItem {
        call("cancelDownload $id $downloadId $deleteFiles")
        return set(id) { it.copy(status = "approved", download = null) }
    }
    override suspend fun dismiss(id: Long): BookRequestItem { call("dismiss $id"); return set(id) { it.copy(dismissed = true) } }
    override suspend fun restore(id: Long): BookRequestItem { call("restore $id"); return set(id) { it.copy(dismissed = false) } }
    override suspend fun leave(id: Long) = call("leave $id")
    override suspend fun setLanguage(id: Long, language: String?): BookRequestItem {
        call("language $id $language")
        return set(id) { it.copy(language = language) }
    }

    override suspend fun libraries() = listOf(
        RequestLibrary(1, "Books", folders = listOf(RequestLibraryFolder(11, "/books"), RequestLibraryFolder(12, "/more"))),
        RequestLibrary(2, "Comics", folders = listOf(RequestLibraryFolder(21, "/comics"))),
    )
    override suspend fun defaultLibrary(mediaKind: String) = library
    override suspend fun findBooks(query: String) = listOf(FulfilChoice(bookId = 7, title = "Found $query"))
    /** The account may not open the Library Dock. */
    override suspend fun findDockFiles(query: String): List<FulfilChoice> = throw io.github.ottershelf.core.network.ApiException(403, "Forbidden")

    var releases = ReleaseSearchResult()
    var inspection = ReleaseInspection("contents_verified")
    override suspend fun releases(base: String, id: Long, refresh: Boolean): ReleaseSearchResult { call("releases $base $id $refresh"); return releases }
    override suspend fun searchReleases(base: String, id: Long, query: ReleaseQuery): ReleaseSearchResult { call("search $id ${query.title}"); return releases }
    override suspend fun inspect(base: String, id: Long, release: Release): ReleaseInspection { call("inspect ${release.key}"); return inspection }
    override suspend fun downloadClients(base: String) = listOf(DownloadClientOption(1, "qBittorrent"), DownloadClientOption(2, "SABnzbd"))
    override suspend fun grab(base: String, id: Long, grab: Grab, clientId: Long?, hold: Boolean): BookRequestItem {
        call("grab $base $id ${(grab as? Grab.Found)?.release?.key ?: grab::class.simpleName} $clientId $hold")
        return set(id) { it.copy(status = "grabbed") }
    }

    var reviewed: RequestReview? = null
    var seeding: RequestSeed? = null
    var tried: List<RequestDownload> = emptyList()
    override suspend fun review(base: String, id: Long): RequestReview { calls += "review $id"; return reviewed ?: error("no review") }
    override suspend fun fileImport(base: String, id: Long): BookRequestItem { call("file $id"); return set(id) { it.copy(status = "available", matchedBookId = 5) } }
    override suspend fun discardImport(base: String, id: Long): BookRequestItem { call("discard $id"); return set(id) { it.copy(status = "approved") } }
    override suspend fun attempts(base: String, id: Long) = tried
    override suspend fun seed(base: String, id: Long): RequestSeed? { calls += "seed $id"; return seeding }
    override suspend fun chooseUnit(base: String, id: Long, downloadId: Long, unitIndex: Int) = call("unit $id $downloadId $unitIndex")
    override suspend fun removeDownload(id: Long, downloadId: Long, deleteFiles: Boolean) = call("remove $id $downloadId $deleteFiles")
}

internal fun request(id: Long, status: String = "pending", userId: Long = 2, download: RequestDownload? = null) =
    BookRequestItem(id = id, userId = userId, title = "Book $id", authors = listOf("An Author"), status = status, download = download)
