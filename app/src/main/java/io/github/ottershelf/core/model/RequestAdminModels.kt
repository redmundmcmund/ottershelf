package io.github.ottershelf.core.model

import kotlinx.serialization.Serializable

// Managing book requests (server module book-request; packages/types book-request.ts, indexer.ts,
// book-request-review.ts): the fields the app reads.

/** `GET admin/book-requests/view-counts` (BookOrbit 3.9). */
@Serializable
data class RequestViewCounts(
    val active: Int = 0,
    val needs_action: Int = 0,
    val in_progress: Int = 0,
    val finished: Int = 0,
    val closed: Int = 0,
    val hidden: Int = 0,
)

@Serializable
data class RequestRequester(val userId: Long, val username: String? = null, val name: String? = null) {
    val shownName: String get() = name?.takeIf { it.isNotBlank() } ?: username.orEmpty()
}

/** A bulk action's answer: what couldn't be done, and why. */
@Serializable
data class BulkRequestResult(val failed: List<BulkRequestFailure> = emptyList())

@Serializable
data class BulkRequestFailure(val id: Long, val title: String? = null, val reason: String? = null)

@Serializable
data class DownloadClientOption(val id: Long, val name: String)

/** Where a request can be filed (`GET libraries`: only what choosing one needs). */
@Serializable
data class RequestLibrary(
    val id: Long,
    val name: String,
    val type: String = "books",
    val displayOrder: Int = 0,
    val readOnly: Boolean = false,
    val folders: List<RequestLibraryFolder> = emptyList(),
)

@Serializable
data class RequestLibraryFolder(val id: Long, val path: String)

// --- releases ------------------------------------------------------------------------------------

@Serializable
data class ReleaseSearchResult(
    val releases: List<Release> = emptyList(),
    val criteria: ReleaseCriteria = ReleaseCriteria(),
    val indexers: List<IndexerOutcome> = emptyList(),
    val enabledIndexerCount: Int? = null,
    val configuredIndexerCount: Int? = null,
    val profileActive: Boolean = false,
    val cached: Boolean = false,
)

@Serializable
data class ReleaseCriteria(
    val title: String = "",
    val authors: List<String> = emptyList(),
    val activeIsbn: String? = null,
    val isbns: List<String> = emptyList(),
    val language: String? = null,
    val preferredFormats: List<String> = emptyList(),
)

@Serializable
data class IndexerOutcome(
    val indexerId: Long,
    val indexerName: String,
    val ok: Boolean = true,
    val count: Int = 0,
    val error: String? = null,
)

@Serializable
data class Release(
    val indexerId: Long,
    val indexerName: String,
    val guid: String,
    val title: String,
    val infoUrl: String? = null,
    val sizeBytes: Long? = null,
    val seeders: Int? = null,
    val format: String? = null,
    val formats: List<String> = emptyList(),
    val language: String? = null,
    val narrators: List<String> = emptyList(),
    val grabs: Int? = null,
    val fileCount: Int? = null,
    val freeleech: Boolean = false,
    val vipOnly: Boolean = false,
    val alreadyGrabbed: Boolean = false,
    val abridged: Boolean? = null,
    val publishedAt: String? = null,
    val score: Double = 0.0,
    val tierName: String? = null,
) {
    /** A release is named by its indexer and guid, never by a URL. */
    val key: String get() = "$indexerId:$guid"
    val shownFormats: List<String> get() = formats.ifEmpty { listOfNotNull(format) }
}

/** `POST :id/releases/inspect`: what a release holds, read before it is sent. */
@Serializable
data class ReleaseInspection(
    val status: String,
    val files: List<ReleaseFile> = emptyList(),
    val totalFiles: Int = 0,
    val units: List<ReleaseUnit> = emptyList(),
    val unitCount: Int = 0,
) {
    /** Nothing in it could become a book: the one thing that keeps a release from being sent. */
    val blocksGrab: Boolean get() = status == "no_supported_file"
}

@Serializable
data class ReleaseFile(val path: String, val sizeBytes: Long? = null, val bookFile: Boolean = false)

// --- review, seeding ------------------------------------------------------------------------------

@Serializable
data class RequestReview(
    val requestId: Long,
    /** Null: the file it waits on is gone from the Library Dock. */
    val bookDockFileId: Long? = null,
    val verification: ReviewVerification? = null,
    val files: List<ReviewFile> = emptyList(),
    val totalSizeBytes: Long? = null,
    val canFile: Boolean = false,
    val heldOnRequest: Boolean = false,
    val releaseInfoUrl: String? = null,
    val edition: ReviewEdition? = null,
)

@Serializable
data class ReviewVerification(
    val score: Double = 0.0,
    val threshold: Double = 0.0,
    val passed: Boolean = false,
    val reason: String? = null,
    val rows: List<ReviewRow> = emptyList(),
)

@Serializable
data class ReviewRow(val field: String, val requested: String? = null, val imported: String? = null, val verdict: String = "unknown")

@Serializable
data class ReviewFile(val fileName: String, val fileSize: Long? = null, val format: String? = null, val role: String? = null)

@Serializable
data class ReviewEdition(
    val publisher: String? = null,
    val publishedDate: String? = null,
    val language: String? = null,
    val pageCount: Int? = null,
)

@Serializable
data class RequestSeed(
    val downloadId: Long,
    val downloadClientName: String? = null,
    val alwaysDeletesRemote: Boolean = false,
    val seeding: Boolean = false,
    val ratio: Double? = null,
    val ratioGoal: Double? = null,
    val seedingTimeSeconds: Long? = null,
    val uploadedBytes: Long? = null,
)

// --- closing a request against a book the server already has ---------------------------------------

/** A library book or a Library Dock file a request can be closed against. */
data class FulfilChoice(val bookId: Long? = null, val dockFileId: Long? = null, val title: String, val detail: String? = null)

@Serializable
internal data class FulfilBookPage(val items: List<FulfilBook> = emptyList())

@Serializable
internal data class FulfilBook(val id: Long, val title: String? = null, val authors: List<String> = emptyList())

@Serializable
internal data class FulfilDockPage(val items: List<FulfilDockFile> = emptyList())

@Serializable
internal data class FulfilDockFile(val id: Long, val fileName: String, val format: String? = null)
