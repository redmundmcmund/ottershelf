package io.github.ottershelf.feature.requests.manage

import io.github.ottershelf.core.model.BookRequestItem
import io.github.ottershelf.core.model.BookRequestPage
import io.github.ottershelf.core.model.BulkRequestResult
import io.github.ottershelf.core.model.DownloadClientOption
import io.github.ottershelf.core.model.FulfilBookPage
import io.github.ottershelf.core.model.FulfilChoice
import io.github.ottershelf.core.model.FulfilDockPage
import io.github.ottershelf.core.model.Release
import io.github.ottershelf.core.model.ReleaseInspection
import io.github.ottershelf.core.model.ReleaseSearchResult
import io.github.ottershelf.core.model.RequestDownload
import io.github.ottershelf.core.model.RequestLibrary
import io.github.ottershelf.core.model.RequestRequester
import io.github.ottershelf.core.model.RequestReview
import io.github.ottershelf.core.model.RequestSeed
import io.github.ottershelf.core.model.RequestViewCounts
import io.github.ottershelf.core.network.Api
import io.github.ottershelf.core.network.ApiJson
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.net.URLEncoder

/** One section of everyone's requests (the web's views); [wire] is the server's name for it. */
enum class RequestView(val wire: String) {
    NeedsAction("needs_action"),
    InProgress("in_progress"),
    Finished("finished"),
    Closed("closed"),
    Hidden("hidden"),
}

enum class RequestSort(val by: String, val dir: String) {
    Newest("createdAt", "desc"),
    Oldest("createdAt", "asc"),
    Title("title", "asc"),
    Requester("requester", "asc"),
}

/** What the list of everyone's requests is narrowed to. A null [view] is every section. */
data class RequestFilter(
    val view: RequestView? = RequestView.NeedsAction,
    val query: String = "",
    val sort: RequestSort = RequestSort.Newest,
    val mediaKind: String? = null,
    val requesterId: Long? = null,
)

/** What a release search is run with instead of the request's own details. */
data class ReleaseQuery(val title: String, val authors: List<String>, val isbn: String?, val language: String?, val formats: List<String>)

/** What to send to a download client: a found release or a magnet link. */
sealed interface Grab {
    data class Found(val release: Release) : Grab
    data class Magnet(val link: String) : Grab
}

/**
 * Every server call of managing requests, behind an interface so the ViewModels are tested against
 * a fake. [ApiRequestsRemote] is the real one. Calls throw ApiException for an HTTP error and
 * IOException offline. `base` is [RequestAccess.base].
 */
interface RequestsRemote {
    /** [legacy]: a server before 3.9, which knows neither the views nor searching. */
    suspend fun list(filter: RequestFilter, page: Int, legacy: Boolean): BookRequestPage
    suspend fun viewCounts(filter: RequestFilter): RequestViewCounts
    suspend fun requesters(): List<RequestRequester>
    suspend fun request(id: Long): BookRequestItem

    suspend fun approve(id: Long, libraryId: Long?, folderId: Long?, note: String?): BookRequestItem
    suspend fun reject(id: Long, note: String?): BookRequestItem
    suspend fun approveAll(ids: List<Long>): BulkRequestResult
    suspend fun rejectAll(ids: List<Long>, note: String?): BulkRequestResult
    suspend fun deleteAll(ids: List<Long>): BulkRequestResult
    suspend fun delete(id: Long, deleteFiles: Boolean)
    suspend fun close(id: Long, choice: FulfilChoice?, note: String?): BookRequestItem

    suspend fun cancel(id: Long, deleteFiles: Boolean): BookRequestItem
    suspend fun cancelDownload(id: Long, downloadId: Long, deleteFiles: Boolean): BookRequestItem
    suspend fun dismiss(id: Long): BookRequestItem
    suspend fun restore(id: Long): BookRequestItem
    suspend fun leave(id: Long)
    suspend fun setLanguage(id: Long, language: String?): BookRequestItem

    suspend fun libraries(): List<RequestLibrary>
    suspend fun defaultLibrary(mediaKind: String): Long?
    suspend fun findBooks(query: String): List<FulfilChoice>
    suspend fun findDockFiles(query: String): List<FulfilChoice>

    suspend fun releases(base: String, id: Long, refresh: Boolean): ReleaseSearchResult
    suspend fun searchReleases(base: String, id: Long, query: ReleaseQuery): ReleaseSearchResult
    suspend fun inspect(base: String, id: Long, release: Release): ReleaseInspection
    suspend fun downloadClients(base: String): List<DownloadClientOption>
    suspend fun grab(base: String, id: Long, grab: Grab, clientId: Long?, hold: Boolean): BookRequestItem

    suspend fun review(base: String, id: Long): RequestReview
    suspend fun fileImport(base: String, id: Long): BookRequestItem
    suspend fun discardImport(base: String, id: Long): BookRequestItem
    suspend fun attempts(base: String, id: Long): List<RequestDownload>
    suspend fun seed(base: String, id: Long): RequestSeed?
    suspend fun chooseUnit(base: String, id: Long, downloadId: Long, unitIndex: Int)
    suspend fun removeDownload(id: Long, downloadId: Long, deleteFiles: Boolean)
}

class ApiRequestsRemote(private val api: Api) : RequestsRemote {

    private suspend fun <T> json(method: String, path: String, de: DeserializationStrategy<T>, body: JsonObject? = null, slow: Boolean = false): T =
        api.send(method, path, body, slow) { ApiJson.decodeFromString(de, it) }

    private suspend fun item(path: String, body: JsonObject? = null, slow: Boolean = false) =
        json("POST", path, BookRequestItem.serializer(), body, slow)

    override suspend fun list(filter: RequestFilter, page: Int, legacy: Boolean): BookRequestPage =
        json("GET", RequestPaths.list(filter, page, legacy), BookRequestPage.serializer())

    override suspend fun viewCounts(filter: RequestFilter) = json("GET", RequestPaths.counts(filter), RequestViewCounts.serializer())

    override suspend fun requesters() = json("GET", "$ADMIN/requesters", ListSerializer(RequestRequester.serializer()))

    override suspend fun request(id: Long) = json("GET", "book-requests/$id", BookRequestItem.serializer())

    override suspend fun approve(id: Long, libraryId: Long?, folderId: Long?, note: String?) =
        item("$ADMIN/$id/approve", RequestBodies.decide(libraryId, folderId, note))

    override suspend fun reject(id: Long, note: String?) = item("$ADMIN/$id/reject", RequestBodies.decide(null, null, note))

    override suspend fun approveAll(ids: List<Long>) = bulk("approve", ids)
    override suspend fun rejectAll(ids: List<Long>, note: String?) = bulk("reject", ids, note)
    override suspend fun deleteAll(ids: List<Long>) = bulk("delete", ids)

    private suspend fun bulk(action: String, ids: List<Long>, note: String? = null) =
        json("POST", "$ADMIN/$action", BulkRequestResult.serializer(), RequestBodies.bulk(ids, note), slow = true)

    override suspend fun delete(id: Long, deleteFiles: Boolean) =
        api.send("DELETE", "$ADMIN/$id" + if (deleteFiles) "?deleteFiles=true" else "", null) { }

    override suspend fun close(id: Long, choice: FulfilChoice?, note: String?) =
        item("$ADMIN/$id/fulfill", RequestBodies.close(choice, note), slow = true)

    override suspend fun cancel(id: Long, deleteFiles: Boolean) = item("book-requests/$id/cancel", RequestBodies.deleteFiles(deleteFiles))

    override suspend fun cancelDownload(id: Long, downloadId: Long, deleteFiles: Boolean) =
        item("book-requests/$id/downloads/$downloadId/cancel", RequestBodies.deleteFiles(deleteFiles))

    override suspend fun dismiss(id: Long) = item("book-requests/$id/dismiss")
    override suspend fun restore(id: Long) = item("book-requests/$id/restore")
    override suspend fun leave(id: Long) = api.send("DELETE", "book-requests/$id/subscription", null) { }
    override suspend fun setLanguage(id: Long, language: String?) = item("book-requests/$id/language", RequestBodies.language(language))

    override suspend fun libraries() = json("GET", "libraries", ListSerializer(RequestLibrary.serializer()))
        .filter { it.type != "podcasts" && !it.readOnly }
        .sortedBy { it.displayOrder }

    override suspend fun defaultLibrary(mediaKind: String) = api.requestDestinations()[mediaKind]?.libraryId

    override suspend fun findBooks(query: String): List<FulfilChoice> =
        json("POST", "books/query", FulfilBookPage.serializer(), RequestBodies.findBooks(query)).items
            .map { FulfilChoice(bookId = it.id, title = it.title.orEmpty(), detail = it.authors.joinToString(", ").ifEmpty { null }) }

    override suspend fun findDockFiles(query: String): List<FulfilChoice> =
        json("GET", "book-dock/files?page=1&limit=6&sort=createdAt&order=desc&search=${enc(query)}", FulfilDockPage.serializer()).items
            .map { FulfilChoice(dockFileId = it.id, title = it.fileName, detail = it.format?.uppercase()) }

    override suspend fun releases(base: String, id: Long, refresh: Boolean) =
        json("GET", "$base/$id/releases" + if (refresh) "?refresh=true" else "", ReleaseSearchResult.serializer(), slow = true)

    override suspend fun searchReleases(base: String, id: Long, query: ReleaseQuery) =
        json("POST", "$base/$id/releases/search", ReleaseSearchResult.serializer(), RequestBodies.search(query), slow = true)

    override suspend fun inspect(base: String, id: Long, release: Release) =
        json("POST", "$base/$id/releases/inspect", ReleaseInspection.serializer(), RequestBodies.release(release), slow = true)

    override suspend fun downloadClients(base: String) =
        json("GET", "$base/download-clients", ListSerializer(DownloadClientOption.serializer()))

    override suspend fun grab(base: String, id: Long, grab: Grab, clientId: Long?, hold: Boolean) =
        item("$base/$id/grab", RequestBodies.grab(grab, clientId, hold), slow = true)

    override suspend fun review(base: String, id: Long) = json("GET", "$base/$id/review", RequestReview.serializer())
    override suspend fun fileImport(base: String, id: Long) = item("$base/$id/force-file", slow = true)
    override suspend fun discardImport(base: String, id: Long) = item("$base/$id/discard-import")
    override suspend fun attempts(base: String, id: Long) = json("GET", "$base/$id/attempts", ListSerializer(RequestDownload.serializer()))

    override suspend fun seed(base: String, id: Long): RequestSeed? = api.send("GET", "$base/$id/seed", null) {
        if (it.isBlank() || it == "null") null else ApiJson.decodeFromString(RequestSeed.serializer(), it)
    }

    override suspend fun chooseUnit(base: String, id: Long, downloadId: Long, unitIndex: Int) =
        api.send("POST", "$base/$id/downloads/$downloadId/select-unit", buildJsonObject { put("unitIndex", unitIndex) }, slow = true) { }

    override suspend fun removeDownload(id: Long, downloadId: Long, deleteFiles: Boolean) =
        api.send("POST", "$ADMIN/$id/downloads/$downloadId/remove", RequestBodies.deleteFiles(deleteFiles)) { }

    private companion object {
        const val ADMIN = RequestAccess.ADMIN
    }
}

private fun enc(text: String): String = URLEncoder.encode(text, "UTF-8")

/** The list's paths, built here so a test can check them: the server refuses a parameter it doesn't know. */
internal object RequestPaths {
    const val PAGE_SIZE = 50

    private fun narrowing(f: RequestFilter, legacy: Boolean) = listOfNotNull(
        f.query.trim().take(200).takeIf { it.isNotEmpty() && !legacy }?.let { "q=${enc(it)}" },
        f.mediaKind?.let { "mediaKind=${enc(it)}" },
        f.requesterId?.let { "requesterUserId=$it" },
    )

    fun list(f: RequestFilter, page: Int, legacy: Boolean): String {
        val section = when {
            !legacy -> f.view?.let { "view=${it.wire}" }
            // Before the views: only what waits for a decision can be asked for on its own.
            f.view == RequestView.NeedsAction -> "status=pending"
            else -> null
        }
        val params = listOf("page=$page", "limit=$PAGE_SIZE", "sortBy=${f.sort.by}", "sortDir=${f.sort.dir}") +
            listOfNotNull(section) + narrowing(f, legacy)
        return "${RequestAccess.ADMIN}?" + params.joinToString("&")
    }

    fun counts(f: RequestFilter): String {
        val params = narrowing(f, legacy = false)
        return "${RequestAccess.ADMIN}/view-counts" + if (params.isEmpty()) "" else "?" + params.joinToString("&")
    }
}

/** The request bodies: exactly the server's DTOs (server/src/modules/book-request/dto), which refuse any other field. */
internal object RequestBodies {
    fun decide(libraryId: Long?, folderId: Long?, note: String?) = buildJsonObject {
        note?.trim()?.takeIf { it.isNotEmpty() }?.let { put("decisionNote", it.take(2000)) }
        libraryId?.let { put("targetLibraryId", it) }
        folderId?.let { put("targetFolderId", it) }
    }

    fun bulk(ids: List<Long>, note: String?) = buildJsonObject {
        putJsonArray("ids") { ids.forEach { add(it) } }
        note?.trim()?.takeIf { it.isNotEmpty() }?.let { put("decisionNote", it.take(2000)) }
    }

    fun close(choice: FulfilChoice?, note: String?) = buildJsonObject {
        choice?.bookId?.let { put("matchedBookId", it) }
        choice?.dockFileId?.let { put("bookDockFileId", it) }
        note?.trim()?.takeIf { it.isNotEmpty() }?.let { put("note", it.take(2000)) }
    }

    fun deleteFiles(delete: Boolean) = buildJsonObject { if (delete) put("deleteFiles", true) }

    fun language(language: String?) = buildJsonObject { put("language", language) }

    fun findBooks(query: String) = buildJsonObject {
        put("q", query)
        putJsonArray("sort") { addJsonObject { put("field", "title"); put("dir", "asc") } }
        putJsonObject("pagination") { put("page", 0); put("size", 6) }
    }

    /** All of it, set or not: what is left out is taken from the request again. */
    fun search(q: ReleaseQuery) = buildJsonObject {
        put("title", q.title.trim().take(500))
        putJsonArray("authors") { q.authors.take(50).forEach { add(it.take(255)) } }
        put("isbn", q.isbn?.trim()?.takeIf { it.isNotEmpty() }?.take(20))
        put("language", q.language?.trim()?.takeIf { it.isNotEmpty() }?.take(20))
        putJsonArray("preferredFormats") { q.formats.take(20).forEach { add(it.take(20)) } }
    }

    fun release(r: Release) = buildJsonObject {
        put("indexerId", r.indexerId)
        put("releaseGuid", r.guid)
    }

    fun grab(grab: Grab, clientId: Long?, hold: Boolean) = buildJsonObject {
        when (grab) {
            is Grab.Found -> release(grab.release).forEach { (k, v) -> put(k, v) }
            is Grab.Magnet -> put("magnet", grab.link.trim())
        }
        clientId?.let { put("downloadClientId", it) }
        if (hold) put("holdForReview", true)
    }
}
