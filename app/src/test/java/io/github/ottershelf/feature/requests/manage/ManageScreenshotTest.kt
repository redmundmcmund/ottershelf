package io.github.ottershelf.feature.requests.manage

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.ottershelf.core.model.BookRequestItem
import io.github.ottershelf.core.model.IndexerOutcome
import io.github.ottershelf.core.model.Release
import io.github.ottershelf.core.model.ReleaseCriteria
import io.github.ottershelf.core.model.ReleaseFile
import io.github.ottershelf.core.model.ReleaseInspection
import io.github.ottershelf.core.model.ReleaseSearchResult
import io.github.ottershelf.core.model.ReleaseUnit
import io.github.ottershelf.core.model.RequestDownload
import io.github.ottershelf.core.model.RequestLibrary
import io.github.ottershelf.core.model.RequestLibraryFolder
import io.github.ottershelf.core.model.RequestReview
import io.github.ottershelf.core.model.RequestSeed
import io.github.ottershelf.core.model.RequestViewCounts
import io.github.ottershelf.core.model.ReviewFile
import io.github.ottershelf.core.model.ReviewRow
import io.github.ottershelf.core.model.ReviewVerification
import io.github.ottershelf.feature.requests.RequestsContent
import io.github.ottershelf.feature.requests.RequestsTab
import io.github.ottershelf.feature.requests.RequestsUiState
import io.github.ottershelf.testing.WithFakeCovers
import io.github.ottershelf.testing.captureLightAndDark
import io.github.ottershelf.testing.fakeCover
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Managing requests: requests/manage*, requests/request_* and requests/releases* (light and dark). */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "xxhdpi")
class ManageScreenshotTest {
    private val access = RequestAccess(meId = 1, canManage = true)

    private fun item(id: Long, title: String, status: String, download: RequestDownload? = null, cover: Boolean = true, reason: String? = null) = BookRequestItem(
        id = id, userId = 2, requesterName = "Amy", title = title, authors = listOf("Mary Shelley"), publishedYear = 1818, status = status,
        statusReason = reason, coverUrl = if (cover) fakeCover(id.toInt()) else null, download = download, targetLibraryName = "Books",
        createdAt = "2026-12-20T10:00:00.000Z",
    )

    private val torrent = RequestDownload(
        id = 9, status = "downloading", progressPercent = 42.0, downloadedBytes = 2_100_000, totalBytes = 5_000_000, source = "magnet",
        releaseTitle = "Mary Shelley - Frankenstein (1818) EPUB", indexerName = "Prowlarr", downloadClientName = "qBittorrent", grabbedAt = "2026-12-21T10:00:00.000Z",
    )

    private val listed = listOf(
        item(1, "Frankenstein", "pending"),
        item(2, "The First Men in the Moon", "downloading", torrent),
        item(3, "The Modern Prometheus: a much longer title that needs a second line", "failed", cover = false),
        item(4, "Mathilda", "needs_review"),
    )

    private fun manage(name: String, managed: ManageUiState) = captureLightAndDark("requests/$name") {
        WithFakeCovers { RequestsContent(RequestsUiState(tab = RequestsTab.Manage, meId = 1, access = access), managed = managed) }
    }

    private val managed = ManageUiState(items = listed, total = 4, loaded = true, counts = RequestViewCounts(active = 9, needs_action = 4, in_progress = 5, finished = 120))

    @Test fun list() = manage("manage", managed)
    @Test fun selection() = manage("manage_selection", managed.copy(items = listed.map { it.copy(status = "pending", download = null) }, selected = setOf(1, 3)))
    @Test fun empty() = manage("manage_empty", ManageUiState(loaded = true))

    private fun page(name: String, state: RequestDetailUiState) = captureLightAndDark("requests/request_$name", heightDp = 1200) {
        WithFakeCovers { RequestDetailContent(state.copy(access = access)) }
    }

    @Test fun pending() = page("pending", RequestDetailUiState(item(1, "Frankenstein", "pending").copy(note = "The 1818 text, please", language = "en", preferredFormats = listOf("epub"))))

    @Test fun downloading() = page(
        "downloading",
        RequestDetailUiState(
            item(1, "Frankenstein", "downloading", torrent),
            attempts = listOf(torrent.copy(id = 8, releaseTitle = "Frankenstein PDF scan", errorMessage = "The download stalled.")),
        ),
    )

    @Test fun review() = page(
        "review",
        RequestDetailUiState(
            item(1, "Frankenstein", "needs_review", torrent.copy(status = "completed"), reason = "The match is below the threshold."),
            review = RequestReview(
                1, bookDockFileId = 3, canFile = true,
                verification = ReviewVerification(
                    61.0, 80.0, false,
                    rows = listOf(
                        ReviewRow("title", "Frankenstein", "Frankenstein", "match"),
                        ReviewRow("authors", "Mary Shelley", "M. W. Shelley", "partial"),
                        ReviewRow("year", "1818", "1994", "mismatch"),
                    ),
                ),
                files = listOf(ReviewFile("frankenstein.epub", 812_000, "epub")),
            ),
            seed = RequestSeed(9, seeding = true, ratio = 0.4, ratioGoal = 1.0, uploadedBytes = 2_000_000),
        ),
    )

    @Test fun units() = page(
        "units",
        RequestDetailUiState(
            item(1, "Frankenstein", "needs_review", torrent.copy(status = "completed", releaseUnits = listOf(ReleaseUnit(0, "ebook", "Frankenstein", 1, 900_000), ReleaseUnit(1, "ebook", "The Last Man", 1, 1_200_000)))),
        ),
    )

    @Test fun approve() = captureLightAndDark("requests/request_approve_fields", heightDp = 420) {
        Column(Modifier.padding(24.dp)) {
            ApproveFields(
                RequestDetailUiState(libraries = listOf(RequestLibrary(1, "Books", folders = listOf(RequestLibraryFolder(1, "/books"), RequestLibraryFolder(2, "/more")))), libraryId = 1, folderId = 1),
                RequestDetailActions(), "",
            ) {}
        }
    }

    private val release = Release(1, "Prowlarr", "a", "Mary Shelley - Frankenstein; or, The Modern Prometheus (1818) [EPUB]", sizeBytes = 812_000, seeders = 24, formats = listOf("epub"), language = "English", score = 92.0)
    private val found = ReleasesUiState(
        searching = false,
        result = ReleaseSearchResult(
            releases = listOf(
                release,
                release.copy(guid = "b", title = "Frankenstein PDF", formats = listOf("pdf"), seeders = 1, score = 55.0, alreadyGrabbed = true),
                release.copy(guid = "c", title = "Shelley collection", seeders = null, score = 21.0, freeleech = true),
            ),
            criteria = ReleaseCriteria("Frankenstein", listOf("Mary Shelley"), language = "en"),
            indexers = listOf(IndexerOutcome(1, "Prowlarr"), IndexerOutcome(2, "MyAnonamouse", ok = false)),
        ),
    )

    @Test fun releases() = captureLightAndDark("requests/releases") { ReleasesContent(found) }
    @Test fun releasesNone() = captureLightAndDark("requests/releases_none") { ReleasesContent(found.copy(result = found.result!!.copy(releases = emptyList(), indexers = emptyList()))) }

    @Test fun releaseSheet() = captureLightAndDark("requests/release_sheet") {
        Column(Modifier.padding(top = 24.dp)) {
            ReleaseSheet(
                release,
                found.copy(
                    clients = listOf(io.github.ottershelf.core.model.DownloadClientOption(1, "qBittorrent"), io.github.ottershelf.core.model.DownloadClientOption(2, "SABnzbd")),
                    canHold = true,
                    inspection = ReleaseInspection("contents_verified", listOf(ReleaseFile("x/frankenstein.epub", 812_000, true), ReleaseFile("x/readme.txt", 900)), 5, unitCount = 2),
                ),
                ReleasesActions(),
            )
        }
    }
}
