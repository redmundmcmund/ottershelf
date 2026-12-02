package io.github.ottershelf.feature.reader.lookup

/**
 * The dictionaries on the phone (feature.dictionary.Dictionaries, Settings > Dictionaries), as Look
 * up reads them. Every call is a local SQLite read: call it off the main thread. Nothing here throws;
 * a dictionary that can't be read answers nothing.
 */
internal interface OfflineDictionaries {

    /** Changes whenever a dictionary is installed or removed, so answers remembered before are dropped. */
    val generation: Int

    /** Whether a Wiktionary pack is installed. */
    val hasDefinitions: Boolean

    /**
     * The installed Wiktionary packs' entries for [word] exactly as written (as a Wiktionary page
     * title: `Chat` and `chat` differ), each pack's language as a [WikimediaParsing.RawEntry].
     */
    fun definitions(word: String): List<WikimediaParsing.RawEntry>

    /**
     * The glossaries' entries (FreeDict and imported StarDict dictionaries) for the first of [words]
     * any of them has, case ignored, from the glossaries that suit a [bookLang] book: those of that
     * language, and those whose language isn't known.
     */
    fun glossaries(words: List<String>, bookLang: String): List<GlossaryEntry>

    object None : OfflineDictionaries {
        override val generation = 0
        override val hasDefinitions = false
        override fun definitions(word: String) = emptyList<WikimediaParsing.RawEntry>()
        override fun glossaries(words: List<String>, bookLang: String) = emptyList<GlossaryEntry>()
    }
}
