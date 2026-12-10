package io.github.ottershelf.core.network

import kotlinx.coroutines.test.runTest
import io.github.ottershelf.core.model.AppInfo
import io.github.ottershelf.core.model.BookCard
import io.github.ottershelf.core.model.BookDetail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerFeaturesTest {

    @Test
    fun askedOncePerAccount() = runTest {
        var account = "a"
        var asked = 0
        val features = ServerFeatures({ account }) { asked++; AppInfo("v3.12.0", listOf(ServerFeatures.BOOK_EDITIONS)) }
        assertFalse(features.has(ServerFeatures.BOOK_EDITIONS))
        assertEquals(setOf(ServerFeatures.BOOK_EDITIONS), features.load())
        features.load()
        assertEquals(1, asked)
        assertTrue(features.has(ServerFeatures.BOOK_EDITIONS))
        assertEquals(setOf(ServerFeatures.BOOK_EDITIONS), features.features.value)

        account = "b"
        assertFalse("another account's server may differ", features.has(ServerFeatures.BOOK_EDITIONS))
        features.load()
        assertEquals(2, asked)
    }

    @Test
    fun aFailureIsNothingSupportedAndAskedAgain() = runTest {
        var fail = true
        val features = ServerFeatures({ "a" }) { if (fail) throw java.io.IOException("offline") else AppInfo("v3.12.0", listOf("series-units")) }
        assertEquals(emptySet<String>(), features.load())
        assertNull(features.info())
        fail = false
        assertEquals(setOf("series-units"), features.load())
    }

    @Test
    fun olderServersSendNoFeatures() = runTest {
        val info = ApiJson.decodeFromString(AppInfo.serializer(), """{"version":"v3.8.0"}""")
        assertEquals(emptyList<String>(), info.features)
        val features = ServerFeatures({ "a" }) { info }
        assertEquals("v3.8.0", features.info()?.version)
        assertEquals(emptySet<String>(), features.load())
    }

    @Test
    fun resetForgetsTheAnswer() = runTest {
        var asked = 0
        val features = ServerFeatures({ "a" }) { asked++; AppInfo(features = listOf("x")) }
        features.load()
        features.reset()
        assertEquals(emptySet<String>(), features.features.value)
        features.load()
        assertEquals(2, asked)
    }

    @Test
    fun newFieldsParseAndOldOnesStillDo() {
        val card = ApiJson.decodeFromString(
            BookCard.serializer(),
            """{"id":5,"title":"T","rating":4,"ratingExact":3.5,"seriesIndex":"3","seriesUnit":"issue","seriesVolumeIndex":"2",
               "editionName":"Full Cast","linked":{"groupId":9,"books":[],"memberCount":3}}""",
        )
        assertEquals(3.5, card.ratingExact)
        assertEquals("issue", card.seriesUnit)
        assertEquals("2", card.seriesVolumeIndex)
        assertEquals(3, card.linked?.editions)
        val old = ApiJson.decodeFromString(BookCard.serializer(), """{"id":5,"title":"T","rating":4}""")
        assertNull(old.ratingExact)
        assertNull(old.linked)

        val detail = ApiJson.decodeFromString(
            BookDetail.serializer(),
            """{"id":5,"rating":5,"ratingExact":4.5,"seriesId":2,"seriesIndex":"93",
               "seriesMemberships":[{"seriesId":2,"seriesName":"S","seriesIndex":"93","unit":"chapter","volumeIndex":"10","displayOrder":0,"expectedBookCount":null}],
               "linkedBooks":[{"bookId":6,"libraryId":1,"libraryName":"Audio","title":"T","formats":["m4b"],"mediaKind":"audio","status":"ok","isLead":false,"narrators":["N"],"progress":{"percentage":40,"finished":false}}]}""",
        )
        assertEquals(4.5, detail.ratingExact)
        assertEquals("chapter", detail.seriesMemberships.single().unit)
        assertEquals(listOf("N"), detail.linkedBooks.single().narrators)
        assertEquals(40.0, detail.linkedBooks.single().progress!!.percentage, 0.0)
    }
}
