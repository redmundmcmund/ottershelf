package io.github.ottershelf.feature.wanttoread

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * How long a book is, by the pages of its print edition. At the usual 250 to 300 words a page:
 * short is up to about 70,000 words, standard to about 100,000, long to about 220,000, and epic
 * anything past that (the one-volume Lord of the Rings: about 1,100 to 1,200 pages, 480,000 words).
 */
@Serializable
enum class BookLength(val pages: IntRange) {
    @SerialName("short") SHORT(1..250),
    @SerialName("standard") STANDARD(251..375),
    @SerialName("long") LONG(376..799),
    @SerialName("epic") EPIC(800..100_000),
    ;

    companion object {
        /** The length of a book of [pages], or null when they aren't known. */
        fun of(pages: Int?): BookLength? = pages?.let { p -> entries.firstOrNull { p in it.pages } }
    }
}
