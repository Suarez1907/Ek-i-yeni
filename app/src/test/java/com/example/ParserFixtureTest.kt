package com.example

import com.example.data.remote.EksiParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Kayıtlı HTML örnekleriyle (test/resources/fixtures) ayrıştırıcıyı denetler.
 * Ekşi Sözlük işaretlemesi değişirse bu testler hangi ayrıştırıcının bozulduğunu gösterir.
 */
@RunWith(RobolectricTestRunner::class)
class ParserFixtureTest {

    private val parser = EksiParser()

    private fun fixture(name: String): String {
        val stream = requireNotNull(javaClass.classLoader?.getResourceAsStream("fixtures/$name")) {
            "Fixture bulunamadı: $name"
        }
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    @Test
    fun parseChannelTopics_skipsSponsoredAndInvalidLinksAndDeduplicates() {
        val topics = parser.parseChannelTopics(fixture("channel_topics.html"))

        assertEquals(listOf("yapay zeka", "kahve"), topics.map { it.title })
        assertEquals(1200, topics[0].entryCount)
        assertEquals("123456", topics[0].id)
        assertEquals(45, topics[1].entryCount)
        assertTrue(topics.all { it.url.startsWith("https://") })
    }

    @Test
    fun parseSearchResults_readsCaptionsAndPager() {
        val page = parser.parseSearchResults(
            html = fixture("search_results.html"),
            query = "istanbul",
            requestedPage = 1
        )

        assertEquals(2, page.currentPage)
        assertEquals(7, page.pageCount)
        assertEquals(listOf("istanbul", "istanbul trafiği"), page.topics.map { it.title })
        assertEquals(3000, page.topics[0].entryCount)
    }

    @Test
    fun parseNewMessageVerificationToken_readsActionAndToken() {
        val result = parser.parseNewMessageVerificationToken(fixture("new_message_form.html"))

        assertEquals("tok-123", result?.second)
        assertTrue(result?.first.orEmpty().endsWith("/mesaj/yolla"))
        assertNull(parser.parseNewMessageVerificationToken("<html><body></body></html>"))
    }

    @Test
    fun parseAutocompleteResponse_readsTitlesAndNicksFromJson() {
        val (titles, nicks) = parser.parseAutocompleteResponse(
            """{"Titles":["kedi","Kedi","köpek"],"Nicks":["@ssg","ssg","yazar"]}"""
        )

        assertEquals(listOf("kedi", "köpek"), titles.map { it.title })
        assertEquals(listOf("ssg", "yazar"), nicks)
    }

    @Test
    fun parseEntryCount_handlesThousandsSuffix() {
        assertEquals(1200, parser.parseEntryCount("1,2b"))
        assertEquals(45, parser.parseEntryCount(" 45 "))
        assertEquals(0, parser.parseEntryCount(""))
    }
}
