package io.github.ottershelf.devicetest

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.ottershelf.feature.reader.ReaderPrefs
import io.github.ottershelf.feature.reader.StablePage
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipFile
import kotlin.math.abs

/**
 * Stable page numbers and the top and bottom margin on the phone's own WebView: the numbers against
 * the fixture's words counted here, and where they are drawn. Screenshots go to `device-tests/reader/`.
 */
@RunWith(AndroidJUnit4::class)
class StablePagesDeviceTest {

    companion object {
        private const val WORDS = 250
        private lateinit var book: File

        /** Each chapter's words, in reading order (every word of the fixture is letters between spaces). */
        private lateinit var words: List<Int>

        @JvmStatic
        @BeforeClass
        fun makeBook() {
            book = FixtureEpub.write(Device.fixtureDir("stable"))
            words = ZipFile(File(book, "book.epub")).use { zip ->
                FixtureEpub.chapters.map { c ->
                    val body = zip.getInputStream(zip.getEntry(FixtureEpub.href(c))).reader().readText().substringAfter("<body>")
                    body.replace(Regex("<[^>]+>"), " ").split(Regex("\\s+")).count { w -> w.any(Char::isLetterOrDigit) }
                }
            }
        }

        @JvmStatic
        @AfterClass
        fun cleanUp() {
            Device.fixtureRoot.deleteRecursively()
            Device.context.deleteSharedPreferences("device-tests-session")
        }

        private val ON = ReaderPrefs(stablePages = true, wordsPerPage = WORDS, animated = false)

        /** The numbers drawn on screen, the text's right edge, and the first paragraph line's top. */
        private const val NUMBERS = """
            const r = document.querySelector('foliate-view').renderer;
            const c = r.getContents()[0];
            const f = c.doc.defaultView.frameElement.getBoundingClientRect();
            const own = Array.from(document.querySelectorAll('#stable-pages text'));
            const inText = c.overlayer && c.overlayer.element ? Array.from(c.overlayer.element.querySelectorAll('.stable-page')) : [];
            const numbers = own.concat(inText).map((t) => {
              const b = t.getBoundingClientRect();
              const dx = own.includes(t) ? 0 : (t.ownerDocument === document ? 0 : f.left), dy = own.includes(t) ? 0 : (t.ownerDocument === document ? 0 : f.top);
              return { page: Number(t.textContent), left: b.left + dx, right: b.right + dx, y: (b.top + b.bottom) / 2 + dy };
            }).filter((n) => n.y > 0 && n.y < innerHeight);
            const lines = [];
            for (const p of c.doc.querySelectorAll('p[id]')) {
              const range = c.doc.createRange(); range.selectNodeContents(p);
              for (const b of range.getClientRects()) {
                const left = f.left + b.left, top = f.top + b.top;
                // The middle: the next page's column begins a hair inside the screen, clipped.
                if (left >= 0 && left + b.width / 2 < innerWidth && top + b.height > 0 && top < innerHeight) lines.push({ left: left, right: left + b.width, top: top, bottom: top + b.height });
              }
            }
            return { width: innerWidth, height: innerHeight, numbers: numbers, lines: lines, index: c.index };
        """
    }

    private val total get() = words.sum()
    private val pages get() = (total + WORDS - 1) / WORDS

    private fun JsonObject.num(name: String) = getValue(name).jsonPrimitive.double

    private fun ReaderSession.awaitCount(): StablePage {
        Device.waitUntil("the words to be counted (${probe.summary()})", 20_000) { probe.stablePage?.pages != null }
        awaitQuiet(800)
        return probe.stablePage!!
    }

    /** Where the first text drawn in the page is on [shot], CSS px from the page's top. */
    private fun firstInk(shot: Bitmap, s: ReaderSession): Double {
        val page = s.webOnScreen()
        val pixels = shot.copy(Bitmap.Config.ARGB_8888, false)
        val scale = page.width() / s.probe(NUMBERS).num("width")
        val background = pixels.getPixel(page.left + 4, page.centerY())
        val row = (page.top until page.bottom).firstOrNull { y ->
            (page.left + 20 until page.right - 20 step 2).any { x -> pixels.getPixel(x, y) != background }
        }
        return ((row ?: error("nothing is drawn")) - page.top) / scale
    }

    /** Checks the numbers on screen and returns them. */
    private fun ReaderSession.checkNumbers(what: String): List<Int> {
        val now = probe(NUMBERS)
        val lines = now.getValue("lines").jsonArray.map { it.jsonObject }
        assertTrue("$what: no text on screen", lines.isNotEmpty())
        val right = lines.maxOf { it.num("right") }
        return now.getValue("numbers").jsonArray.map { it.jsonObject }.map { n ->
            val page = (n.getValue("page") as JsonPrimitive).int
            assertTrue("$what: $page runs into the text (${n.num("left")} < $right)", n.num("left") >= right - 1)
            assertTrue("$what: $page is off the screen (${n.num("right")} of ${now.num("width")})", n.num("right") <= now.num("width") + 0.5)
            val y = n.num("y")
            // A heading's line isn't a paragraph's: no number is due there in this check.
            assertTrue("$what: $page stands beside no line ($y)", lines.any { abs((it.num("top") + it.num("bottom")) / 2 - y) < 3 } )
            page
        }
    }

    @Test
    fun numbersAreTheBooksWordsAndTheSameAtAnyTextSize() {
        ReaderSession.open(book, ON).use { s ->
            s.awaitOpened()
            val first = s.awaitCount()
            Device.report("stable pages: $total words, $pages pages; the page says $first")
            assertEquals(StablePage(1, pages), first)

            val seen = mutableListOf<Int>()
            repeat(8) { i ->
                seen += s.checkNumbers("turn $i")
                if (i == 3) Device.screenshot("reader/stable_pages")
                s.js("readerNext()")
                s.awaitQuiet(700)
            }
            Device.report("numbers seen over 8 screens: $seen")
            assertTrue("no numbers were drawn", seen.size >= 3)
            assertEquals("a number is missing or repeated", (2 until 2 + seen.size).toList(), seen)
            assertEquals("the footer's page isn't the last one started", seen.last(), s.probe.stablePage!!.page!!.coerceAtMost(seen.last()))

            s.settings(ON.copy(fontSize = 28))
            SystemClock.sleep(1_000)
            s.awaitQuiet(1_200)
            assertEquals(pages, s.probe.stablePage!!.pages)
            s.checkNumbers("large text")
            Device.screenshot("reader/stable_pages_large")

            s.settings(ON.copy(wordsPerPage = 1000))
            Device.waitUntil("the new page length", 5_000) { s.probe.stablePage?.pages == (total + 999) / 1000 }

            s.settings(ON.copy(stablePages = false))
            SystemClock.sleep(500)
            s.awaitQuiet(1_000)
            assertEquals("numbers stayed after turning them off", 0, s.probe(NUMBERS).getValue("numbers").jsonArray.size)
            assertEquals(emptyList<String>(), s.probe.consoleErrors.toList())
        }
    }

    @Test
    fun scrolledTheyStandInTheMarginToo() {
        ReaderSession.open(book, ON.copy(flow = ReaderPrefs.FLOW_SCROLLED)).use { s ->
            s.awaitOpened()
            assertEquals(StablePage(1, pages), s.awaitCount())
            val seen = linkedSetOf<Int>()
            repeat(6) {
                seen += s.checkNumbers("step $it")
                s.js("readerNext()")
                s.awaitQuiet(700)
            }
            Device.report("scrolled, numbers seen: $seen")
            Device.screenshot("reader/stable_pages_scrolled")
            assertTrue("no numbers were drawn", seen.size >= 2)
            assertEquals((2 until 2 + seen.size).toList(), seen.toList())
        }
    }

    @Test
    fun theTopAndBottomMarginMovesTheTextAndLeavesTheSides() {
        ReaderSession.open(book, ReaderPrefs(animated = false)).use { s ->
            s.awaitOpened()
            // Away from the chapter's heading, on a page full of text.
            repeat(2) { s.js("readerNext()"); s.awaitQuiet(700) }
            data class Edges(val top: Double, val left: Double, val right: Double, val lines: Int, val ink: Double)
            fun measure(margin: Int): Edges {
                s.settings(ReaderPrefs(animated = false, verticalMargin = margin))
                // A margin change reports nothing, so there is no quiet to wait for: time to draw it.
                SystemClock.sleep(1_000)
                val lines = s.probe(NUMBERS).getValue("lines").jsonArray.map { it.jsonObject }
                val ink = firstInk(Device.screenshot("reader/vertical_margin_$margin"), s)
                return Edges(lines.minOf { it.num("top") }, lines.minOf { it.num("left") }, lines.maxOf { it.num("right") }, lines.map { it.num("top").toInt() }.distinct().size, ink)
            }
            val small = measure(12)
            val large = measure(56)
            Device.report("margins: 12 -> $small, 56 -> $large")
            assertEquals("the text's top didn't follow the margin", 44.0, large.top - small.top, 25.0)
            assertEquals("the screen doesn't show the new margin", large.top - small.top, large.ink - small.ink, 2.0)
            assertTrue("a larger margin didn't cost lines", large.lines < small.lines)
            assertEquals(small.left, large.left, 1.0)
            assertEquals(small.right, large.right, 1.5)
        }
    }
}
