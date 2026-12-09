package io.github.ottershelf.devicetest

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.ottershelf.feature.reader.ReaderPrefs
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * A book that is one very long chapter (the whole novel in one file, as some publishers ship it)
 * followed by two short sections (About the Author, back matter): the end of the long chapter goes
 * on into them, and their end is the end of the book, in both flows.
 */
@RunWith(AndroidJUnit4::class)
class LongChapterEndDeviceTest {

    private object Book {
        private fun page(title: String, body: String) = """<?xml version="1.0" encoding="utf-8"?>
<html xmlns="http://www.w3.org/1999/xhtml" xml:lang="en"><head><title>$title</title></head>
<body>$body</body></html>
"""

        private val words = "the road ran on between hedges and the light lay slow and heavy in the valleys while she walked".split(" ")

        /** About 33,000 words in 1,650 paragraphs: one long section, as long as a short novel. */
        private fun novel(): String = buildString {
            append("<h1>One</h1>\n")
            for (i in 0 until 1_650) {
                append("<p id=\"n$i\">")
                for (w in 0 until 20) append(words[(i * 7 + w * 3) % words.size]).append(' ')
                append("$i.</p>\n")
            }
            append("<p id=\"last-line\">In the distance, a bird sings in the rain.</p>\n")
        }

        fun write(dir: File): File {
            val items = listOf(
                FixtureEpub.Item("ch1", "ch1.xhtml", FixtureEpub.XHTML, page("One", novel()).toByteArray()),
                FixtureEpub.Item("author", "author.xhtml", FixtureEpub.XHTML, page("About the Author", "<h1>About the Author</h1><p id=\"bio\">She is the author of eight novels.</p>").toByteArray()),
                FixtureEpub.Item("back", "back.xhtml", FixtureEpub.XHTML, page("Back Matter", "<h1>Back Matter</h1><p id=\"colophon\">Typeset in Albertina.</p>").toByteArray()),
            )
            return FixtureEpub.pack(
                dir, "Long Chapter", items,
                spine = listOf("ch1", "author", "back"),
                toc = listOf(FixtureEpub.TocEntry("One", "ch1.xhtml"), FixtureEpub.TocEntry("About the Author", "author.xhtml")),
            )
        }
    }

    private val layout = """
        const r = document.querySelector('foliate-view').renderer;
        const c = r.getContents()[0];
        return { index: c ? c.index : -1, start: r.start, end: r.end, size: r.size, viewSize: r.viewSize, scrolled: !!r.scrolled,
                 page: r.page, pages: r.pages, atEnd: !!r.atEnd };
    """

    private fun JsonObject.num(key: String) = getValue(key).jsonPrimitive.double

    private fun ReaderSession.swipeUp() {
        host.requireOnTop()
        val r = webOnScreen()
        Device.ui.swipe(r.centerX(), r.top + (r.height() * 0.75).toInt(), r.centerX(), r.top + (r.height() * 0.30).toInt(), 20)
    }

    private fun ReaderSession.swipeLeft() {
        host.requireOnTop()
        val r = webOnScreen()
        Device.ui.swipe(r.left + (r.width() * 0.85).toInt(), r.centerY(), r.left + (r.width() * 0.15).toInt(), r.centerY(), 12)
    }

    @Test
    fun scrolledTheEndOfALongChapterGoesOnToTheShortSectionsAfterIt() {
        val book = Book.write(Device.fixtureDir("long-chapter-scrolled"))
        ReaderSession.open(book, ReaderPrefs(flow = ReaderPrefs.FLOW_SCROLLED), percentage = 97.0).use { s ->
            s.awaitOpened()
            s.awaitQuiet()
            // The bottom of the long chapter, as a reader scrolling there leaves it.
            s.js("document.querySelector('foliate-view').renderer.scrollToAnchor(1)")
            SystemClock.sleep(1_500)
            var l = s.probe(layout)
            Device.report("scrolled, bottom of the long chapter: $l (gap ${l.num("viewSize") - l.num("end")} px)")
            assertEquals("not in the long chapter", 0.0, l.num("index"), 0.0)

            for (i in 0 until 4) {
                if (l.num("index") > 0) break
                s.swipeUp()
                SystemClock.sleep(1_500)
                s.awaitQuiet(800)
                l = s.probe(layout)
                Device.report("after swipe ${i + 1}: $l (gap ${l.num("viewSize") - l.num("end")} px)")
            }
            assertEquals("a swipe at the bottom of the long chapter didn't open About the Author: $l", 1.0, l.num("index"), 0.0)

            for (i in 0 until 4) {
                if (l.num("index") >= 2.0) break
                s.swipeUp()
                SystemClock.sleep(1_500)
                s.awaitQuiet(800)
                l = s.probe(layout)
            }
            assertEquals("didn't reach the back matter: $l", 2.0, l.num("index"), 0.0)
            assertTrue("the last section's bottom isn't the end of the book: ${s.probe.relocates.last()}", s.probe.relocates.last().bookEnd)
        }
    }

    @Test
    fun paginatedTheLastPageOfALongChapterTurnsOntoTheShortSectionsAfterIt() {
        val book = Book.write(Device.fixtureDir("long-chapter-paginated"))
        ReaderSession.open(book, ReaderPrefs(flow = ReaderPrefs.FLOW_PAGINATED), percentage = 97.0).use { s ->
            s.awaitOpened()
            s.awaitQuiet()
            s.js("document.querySelector('foliate-view').renderer.scrollToAnchor(1)")
            SystemClock.sleep(1_500)
            var l = s.probe(layout)
            Device.report("paginated, last page of the long chapter: $l")
            for (i in 0 until 6) {
                if (l.num("index") >= 2.0) break
                s.swipeLeft()
                SystemClock.sleep(1_200)
                s.awaitQuiet(800)
                l = s.probe(layout)
                Device.report("after turn ${i + 1}: $l")
            }
            assertEquals("didn't turn onto the back matter: $l", 2.0, l.num("index"), 0.0)
            assertTrue("the back matter isn't the end of the book: ${s.probe.relocates.last()}", s.probe.relocates.last().bookEnd)
            assertTrue(l.getValue("atEnd").jsonPrimitive.boolean)
        }
    }
}
