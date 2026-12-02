package io.github.ottershelf.feature.bookedit

import kotlinx.serialization.Serializable
import io.github.ottershelf.core.model.ComicMetadata

/**
 * What a metadata provider knows about a book: one candidate from the search stream
 * (`metadata-fetch/stream`, MetadataCandidate), or the merged answer of the server's Field Rules
 * (`POST books/:id/refresh-metadata?preview=true`, BookMetadataRefreshPreviewFields), which has the
 * same field names. Only the fields the editor's form holds are read.
 */
@Serializable
data class ProviderMetadata(
    val provider: String? = null,
    val providerId: String? = null,
    val title: String? = null,
    val displayTitle: String? = null,
    val subtitle: String? = null,
    val authors: List<String>? = null,
    val description: String? = null,
    val publisher: String? = null,
    val publishedDate: String? = null,
    val publishedYear: Int? = null,
    val language: String? = null,
    val pageCount: Int? = null,
    val isbn10: String? = null,
    val isbn13: String? = null,
    val seriesName: String? = null,
    /** A string on the server (SeriesIndex); a number from an older one reads as its text. */
    val seriesIndex: String? = null,
    val seriesMemberships: List<ProviderSeries>? = null,
    val genres: List<String>? = null,
    val coverUrl: String? = null,
    val comicMetadata: ComicMetadata? = null,
) {
    /** The title to show in a list (the provider's display title when it has one). */
    val shownTitle: String? get() = displayTitle?.takeIf { it.isNotBlank() } ?: title?.takeIf { it.isNotBlank() }

    /** The cover's address, when it is one the server can fetch (http or https). */
    val cover: String? get() = coverUrl?.trim()?.takeIf { it.startsWith("https://") || it.startsWith("http://") }

    /** The year to show beside a candidate. */
    val year: Int? get() = publishedYear ?: publishedDate?.take(4)?.toIntOrNull()
}

@Serializable
data class ProviderSeries(val seriesName: String? = null, val seriesIndex: String? = null)

/** MetadataFetchDiagnostics, the parts the screen words. */
@Serializable
data class FillDiagnostics(
    val reason: String? = null,
    val candidateProviders: List<String> = emptyList(),
)

/** BookMetadataRefreshPreviewResponse. */
@Serializable
data class RefreshPreview(val metadata: ProviderMetadata = ProviderMetadata(), val diagnostics: FillDiagnostics = FillDiagnostics())

/**
 * One part of the form a provider would change: [group]'s value [now] in the form and as [found].
 * [locked]: locked on the server, so it can't be taken (it shows, unticked).
 */
data class FieldFill(val group: LockGroup, val now: String, val found: String, val locked: Boolean)

/**
 * Filling the form from a provider (the web's applyPatchToForm): each part of the form the provider
 * has a value for. Nothing is sent: the form changes, and Save sends what differs from the book as
 * usual ([MetadataChanges]), so a value equal to the book's is no change.
 */
object ProviderFill {

    /** The parts of the form a provider can fill, in the form's order (a comic's only for a comic). */
    fun groups(comic: Boolean): List<LockGroup> = buildList {
        addAll(listOf(LockGroup.TITLE, LockGroup.SUBTITLE, LockGroup.AUTHORS, LockGroup.SERIES, LockGroup.DESCRIPTION))
        addAll(listOf(LockGroup.PUBLISHER, LockGroup.PUBLISHED, LockGroup.LANGUAGE, LockGroup.PAGES, LockGroup.ISBN13, LockGroup.ISBN10, LockGroup.GENRES))
        if (comic) {
            add(LockGroup.COMIC_ISSUE)
            add(LockGroup.COMIC_VOLUME)
            ComicList.entries.forEach { add(LockGroup.of(it)) }
        }
    }

    /**
     * [form] with [group]'s part as [data] has it, or null when the provider has nothing for it (an
     * empty value never clears a field).
     */
    fun filled(form: EditForm, data: ProviderMetadata, group: LockGroup): EditForm? {
        fun text(raw: String?, max: Int = Int.MAX_VALUE) = raw?.let(EditRules::normalizeName)?.takeIf { it.isNotEmpty() }?.take(max)
        return when (group) {
            LockGroup.TITLE -> text(data.title, EditRules.TITLE_MAX)?.let { form.copy(title = it) }
            LockGroup.SUBTITLE -> text(data.subtitle, EditRules.SUBTITLE_MAX)?.let { form.copy(subtitle = it) }
            LockGroup.AUTHORS -> data.authors?.let(EditRules::authorsOf)?.takeIf { it.isNotEmpty() }?.let { form.copy(authors = it) }
            LockGroup.SERIES -> seriesOf(form, data)
            LockGroup.DESCRIPTION -> data.description?.let(DescriptionText::fromHtml)?.takeIf { it.isNotBlank() }?.let { form.copy(description = it) }
            LockGroup.PUBLISHER -> text(data.publisher, EditRules.NAME_MAX)?.let { form.copy(publisher = it) }
            LockGroup.PUBLISHED -> publishedOf(data)?.let { form.copy(published = it) }
            LockGroup.LANGUAGE -> text(data.language, EditRules.LANGUAGE_MAX)?.let { form.copy(language = it) }
            LockGroup.PAGES -> data.pageCount?.takeIf { it >= 1 }?.let { form.copy(pages = it.toString()) }
            LockGroup.ISBN13 -> data.isbn13?.let(EditRules::isbnOf)?.takeIf { it.length in 1..EditRules.ISBN13_MAX }?.let { form.copy(isbn13 = it) }
            LockGroup.ISBN10 -> data.isbn10?.let(EditRules::isbnOf)?.takeIf { it.length in 1..EditRules.ISBN10_MAX }?.let { form.copy(isbn10 = it) }
            LockGroup.GENRES -> data.genres?.let(EditRules::namesOf)?.takeIf { it.isNotEmpty() }?.let { form.copy(genres = it) }
            LockGroup.COMIC_ISSUE -> text(data.comicMetadata?.issueNumber, EditRules.ISSUE_MAX)?.let { form.copy(comic = form.comic.copy(issueNumber = it)) }
            LockGroup.COMIC_VOLUME -> text(data.comicMetadata?.volumeName, EditRules.NAME_MAX)?.let { form.copy(comic = form.comic.copy(volumeName = it)) }
            else -> ComicList.entries.firstOrNull { LockGroup.of(it) == group }?.let { list ->
                list.of(data.comicMetadata)?.let(EditRules::namesOf)?.takeIf { it.isNotEmpty() }?.let { form.copy(comic = form.comic.withList(list, it)) }
            }
        }
    }

    /**
     * The parts of [form] that [data] would change, as Save would see them (a value that only differs
     * in spacing or case of an ISBN is no change).
     */
    fun changes(form: EditForm, data: ProviderMetadata, locked: Collection<String>, comic: Boolean): List<FieldFill> =
        groups(comic).mapNotNull { group ->
            val next = filled(form, data, group) ?: return@mapNotNull null
            if (MetadataChanges.of(form, next).isEmpty) return@mapNotNull null
            FieldFill(group, shown(form, group), shown(next, group), group.lockedIn(locked))
        }

    /** [form] with [groups] taken from [data]; a locked one is left as it is. */
    fun apply(form: EditForm, data: ProviderMetadata, groups: Collection<LockGroup>, locked: Collection<String>): EditForm =
        groups.filterNot { it.lockedIn(locked) }.fold(form) { f, group -> filled(f, data, group) ?: f }

    /** [group]'s part of [form] as one line of text, for showing what changes. */
    fun shown(form: EditForm, group: LockGroup): String = when (group) {
        LockGroup.TITLE -> form.title
        LockGroup.SUBTITLE -> form.subtitle
        LockGroup.AUTHORS -> form.authors.joinToString(", ")
        LockGroup.SERIES -> buildList {
            if (form.series.isNotBlank()) add(listOf(form.series, form.seriesIndex).filter { it.isNotBlank() }.joinToString(" #"))
            form.otherSeries.forEach { s -> if (s.name.isNotBlank()) add(listOf(s.name, s.index).filter { it.isNotBlank() }.joinToString(" #")) }
        }.joinToString("; ")
        LockGroup.DESCRIPTION -> form.description.replace(Regex("""\s*\n\s*"""), " ")
        LockGroup.PUBLISHER -> form.publisher
        LockGroup.PUBLISHED -> form.published
        LockGroup.LANGUAGE -> form.language
        LockGroup.PAGES -> form.pages
        LockGroup.ISBN13 -> form.isbn13
        LockGroup.ISBN10 -> form.isbn10
        LockGroup.GENRES -> form.genres.joinToString(", ")
        LockGroup.TAGS -> form.tags.joinToString(", ")
        LockGroup.COMIC_ISSUE -> form.comic.issueNumber
        LockGroup.COMIC_VOLUME -> form.comic.volumeName
        LockGroup.COVER -> ""
        else -> ComicList.entries.firstOrNull { LockGroup.of(it) == group }?.let { form.comic.list(it).joinToString(", ") }.orEmpty()
    }.trim()

    /**
     * The series: the provider's main series and number, and its other series added to those the
     * book is in already (the main one never listed twice). A number the server wouldn't take
     * ("1-3") is kept as typed, so the form says what's wrong with it.
     */
    private fun seriesOf(form: EditForm, data: ProviderMetadata): EditForm? {
        val memberships = data.seriesMemberships.orEmpty().mapNotNull { m ->
            m.seriesName?.let(EditRules::normalizeName)?.takeIf { it.isNotEmpty() }?.let { SeriesEntry(it.take(EditRules.NAME_MAX), m.seriesIndex.orEmpty().let(EditRules::seriesIndexOf)) }
        }
        val mainName = data.seriesName?.let(EditRules::normalizeName)?.takeIf { it.isNotEmpty() }?.take(EditRules.NAME_MAX)
        val main = mainName?.let { SeriesEntry(it, data.seriesIndex.orEmpty().let(EditRules::seriesIndexOf)) } ?: memberships.firstOrNull() ?: return null
        val others = (form.otherSeries + memberships)
            .filter { it.name.isNotBlank() && !it.name.equals(main.name, ignoreCase = true) }
            .distinctBy { EditRules.normalizeName(it.name).lowercase() }
        return form.copy(series = main.name, seriesIndex = main.index.take(EditRules.SERIES_INDEX_MAX), otherSeries = others)
    }

    /** A full date when the provider has a valid one, else its year. */
    private fun publishedOf(data: ProviderMetadata): String? {
        val date = data.publishedDate?.trim().orEmpty()
        listOf(date, date.take(10)).forEach { if (EditRules.publishedOf(it) is Published.Date) return it }
        val year = data.publishedYear?.toString() ?: date.take(4)
        return year.takeIf { EditRules.publishedOf(it) is Published.Year }
    }
}

/** Built-in providers' names (BUILT_IN_METADATA_PROVIDER_LABELS), for when the server's list isn't loaded. */
internal val PROVIDER_LABELS = mapOf(
    "google" to "Google Books",
    "goodreads" to "Goodreads",
    "amazon" to "Amazon",
    "hardcover" to "Hardcover",
    "openLibrary" to "Open Library",
    "itunes" to "iTunes",
    "audible" to "Audible",
    "audnexus" to "AudNexus",
    "librofm" to "Libro.fm",
    "comicvine" to "ComicVine",
    "ranobedb" to "RanobeDB",
    "kobo" to "Kobo",
    "lubimyczytac" to "Lubimyczytac",
    "aladin" to "Aladin",
)
