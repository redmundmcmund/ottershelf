package io.github.ottershelf.feature.reader

import org.junit.Assert.assertEquals
import org.junit.Test

/** The text size a pinch on the page gives. Plain JVM. */
class PinchFontSizeTest {

    @Test
    fun spreadingTheFingersGrowsTheText() {
        assertEquals(27, ReaderPrefs.pinchedFontSize(18, 1.5f))
    }

    @Test
    fun pinchingInShrinksTheText() {
        assertEquals(14, ReaderPrefs.pinchedFontSize(18, 0.8f))
    }

    @Test
    fun aSmallMoveKeepsTheSize() {
        assertEquals(18, ReaderPrefs.pinchedFontSize(18, 1.02f))
    }

    @Test
    fun theSizeStaysInTheSettingsRange() {
        assertEquals(ReaderPrefs.MAX_FONT_SIZE, ReaderPrefs.pinchedFontSize(18, 5f))
        assertEquals(ReaderPrefs.MIN_FONT_SIZE, ReaderPrefs.pinchedFontSize(18, 0.1f))
    }

    @Test
    fun nearTheOpeningSizeItSettlesThere() {
        // Began at 24, opened at 18: anywhere within a size of 18 lands on it.
        assertEquals(18, ReaderPrefs.pinchedFontSize(24, 18.9f / 24, home = 18))
        assertEquals(18, ReaderPrefs.pinchedFontSize(24, 17.2f / 24, home = 18))
        assertEquals(20, ReaderPrefs.pinchedFontSize(24, 20f / 24, home = 18))
    }

    @Test
    fun aBrokenScaleKeepsTheSize() {
        assertEquals(18, ReaderPrefs.pinchedFontSize(18, Float.NaN))
        assertEquals(18, ReaderPrefs.pinchedFontSize(18, 0f))
    }
}
