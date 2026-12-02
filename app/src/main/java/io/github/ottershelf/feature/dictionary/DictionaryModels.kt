package io.github.ottershelf.feature.dictionary

import androidx.compose.runtime.Immutable

/** What a dictionary on the phone is to Look up. */
enum class DictionaryKind {
    /** A Wiktionary pack: definitions by part of speech, as the online Dictionary tab shows them. */
    Wiktionary,

    /** A StarDict dictionary (FreeDict, or imported): an entry of text per word. */
    Glossary,
}

/** Where a dictionary comes from. */
enum class DictionarySource { Wiktionary, FreeDict, Imported }

/** A dictionary on the phone (`noBackupFilesDir/dictionaries/<id>/dict.sqlite`). */
@Immutable
data class InstalledDictionary(
    /** Its folder's name. */
    val id: String,
    val kind: DictionaryKind,
    val source: DictionarySource,
    /** The catalog item it was downloaded from (`wiktionary:fr`, `freedict:fra-eng`); null when imported. */
    val key: String?,
    val name: String,
    /** The language of its words ([io.github.ottershelf.feature.reader.lookup.LookupText.language]'s code), or "" when not known. */
    val language: String,
    /** The language's name as the dictionary gives it (`French`); "" when not known. */
    val languageName: String,
    val entries: Long,
    val bytes: Long,
    val version: String,
    /** Its licence and attribution, as the dictionary states it. */
    val license: String,
)

/** A dictionary that can be downloaded (Settings > Dictionaries > Wiktionary or FreeDict). */
@Immutable
data class CatalogItem(
    val source: DictionarySource,
    /** `wiktionary:fr`, `freedict:fra-eng`: also the folder it installs to, so a second download replaces it. */
    val key: String,
    /** The language of its words, as a code (`fr`, `fra`). */
    val from: String,
    /** A FreeDict dictionary's language of translation (`eng`); null for Wiktionary (English definitions). */
    val to: String?,
    /** The language's name from the catalog (`French`), for when the phone has no name for the code. */
    val fallbackName: String,
    val url: String,
    /** The download's size in bytes (0 when the catalog doesn't say). */
    val size: Long,
    /** The download's checksum (hex) and its algorithm (`SHA-256`, `SHA-512`); empty when the catalog has none. */
    val checksum: String,
    val algorithm: String,
    val entries: Long,
    val version: String,
)

/** A download or import under way, or one that failed. */
@Immutable
data class DictionaryTask(
    /** The catalog item's key, or [IMPORT]. */
    val key: String,
    /** What is being installed (the catalog item's title); empty for an import. */
    val title: String,
    val state: State,
) {
    @Immutable
    sealed interface State {
        /** [progress] 0..1, or null when the size isn't known. */
        data class Downloading(val progress: Float?) : State
        data object Installing : State
        data class Failed(val reason: Failure) : State
    }

    companion object {
        const val IMPORT = "import"
    }
}

enum class Failure {
    /** No connection, or the server failed. */
    Network,

    /** The download isn't what the catalog said (checksum). */
    Damaged,

    /** Not enough room on the phone. */
    Storage,

    /** The files chosen hold no StarDict dictionary (no `.ifo` with its `.idx` and `.dict`). */
    NoDictionary,

    /** An archive this app can't open (bzip2, rar, 7z). */
    Unsupported,

    /** Anything else. */
    Other,
}
