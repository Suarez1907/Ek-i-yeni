package com.example.data.repository

import com.example.data.model.TopicFilterMode
import com.example.data.model.TopicPageData
import com.example.data.remote.EksiParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** "Bugün" modunda yalnızca o günün entry'lerinin gösterildiğini denetler. */
@RunWith(RobolectricTestRunner::class)
class TodayEntriesTest {

    private val parser = EksiParser()
    private val topicUrl = "https://eksisozluk.com/kedi--42"
    private val today = trDate(parser.dayIso())
    private val yesterday = trDate(parser.dayIso(daysAgo = 1))

    private fun trDate(iso: String) = iso.split("-").let { (y, m, d) -> "$d.$m.$y" }

    private fun page(url: String, dates: List<String>, pageCount: Int = 1): TopicPageData {
        val items = dates.mapIndexed { index, date ->
            """<li data-id="${index + 1}" data-author="a"><div class="content">x</div>
               <footer><a class="entry-date">$date 10:00</a></footer></li>"""
        }.joinToString("")
        return parser.parseTopicPage(
            html = """<div id="topic"><h1 id="title" data-title="kedi" data-id="42">
                <a href="/kedi--42">kedi</a></h1>
                <div class="pager" data-currentpage="1" data-pagecount="$pageCount"></div>
                <ul id="entry-item-list">$items</ul></div>""",
            requestedUrl = url
        )
    }

    private fun resolve(
        primary: TopicPageData,
        day: String? = null,
        pageNumber: Int = 1,
        responses: Map<String, TopicPageData> = emptyMap()
    ): Pair<TopicPageData, List<String>> = runBlocking {
        val requested = mutableListOf<String>()
        val result = restrictToRequestedDay(
            eksiParser = parser,
            primary = primary,
            day = day,
            page = pageNumber,
            cleanUrl = topicUrl,
            load = { url, p, mode ->
                val key = parser.buildTopicPageUrl(url, p, mode)
                requested += key
                responses[key] ?: page(key, emptyList())
            }
        )
        result to requested
    }

    @Test
    fun filteredResponse_isReturnedUnchangedWithoutExtraRequests() {
        val primary = page("$topicUrl?a=popular", listOf(yesterday, today), pageCount = 3)
        val (result, requested) = resolve(primary)

        assertEquals(2, result.entries.size)
        assertEquals(3, result.pageCount)
        assertTrue(requested.isEmpty())
    }

    @Test
    fun ignoredFilter_usesDayPage() {
        val primary = page("$topicUrl?a=popular", listOf("01.02.2010", "03.02.2010"), pageCount = 9)
        val dayUrl = "$topicUrl?day=${parser.dayIso()}"
        val (result, _) = resolve(primary, responses = mapOf(dayUrl to page(dayUrl, listOf(today))))

        assertEquals(listOf(today), result.entries.map { it.date.take(10) })
        assertEquals(dayUrl, result.activeFilterQueryUrl)
    }

    @Test
    fun filterIgnoredEverywhere_findsTodayOnLastPage() {
        val old = listOf("01.02.2010")
        val primary = page("$topicUrl?a=popular", old, pageCount = 9)
        val dayUrl = "$topicUrl?day=${parser.dayIso()}"
        val (result, _) = resolve(
            primary,
            responses = mapOf(
                dayUrl to page(dayUrl, old, pageCount = 9),
                "$topicUrl?p=9" to page("$topicUrl?p=9", listOf("05.05.2015", today))
            )
        )

        assertEquals(listOf(today), result.entries.map { it.date.take(10) })
        assertEquals(1, result.pageCount)
    }

    @Test
    fun noEntriesToday_staysEmptyInsteadOfShowingWholeTopic() {
        val (result, requested) = resolve(page("$topicUrl?a=popular", emptyList()))

        assertTrue(result.entries.isEmpty())
        // Filtresiz (tüm başlık) adresi hiç istenmemeli.
        assertTrue(requested.none { it == topicUrl })
    }

    @Test
    fun dayLink_keepsOnlyThatDay() {
        val (result, _) = resolve(
            page("$topicUrl?day=2026-05-04", listOf("03.05.2026", "04.05.2026", "05.05.2026")),
            day = "2026-05-04"
        )

        assertEquals(listOf("04.05.2026"), result.entries.map { it.date.take(10) })
    }

    @Test
    fun laterPages_areFilteredWithoutFallbackRequests() {
        val (result, requested) = resolve(
            page("$topicUrl?a=popular&p=2", listOf("01.02.2010", today)),
            pageNumber = 2
        )

        assertEquals(1, result.entries.size)
        assertTrue(requested.isEmpty())
    }

    @Test
    fun dayIso_usesIstanbulTime() {
        // 25.12.2026 22:30 UTC, İstanbul'da 26.12.2026 01:30'dur.
        val millis = 1_798_237_800_000L
        assertEquals("2026-12-26", parser.dayIso(nowMillis = millis))
        assertEquals("2026-12-25", parser.dayIso(daysAgo = 1, nowMillis = millis))
        assertEquals("2026-05-04", parser.entryDayIso("4.5.2026 14:30 ~ 06.05.2026 10:00"))
    }

    @Test
    fun trackedLink_keepsParametersOnLaterPages() {
        val url = "$topicUrl?a=tracked&snapshot=99"
        val second = parser.buildTopicPageUrl(url, page = 2, filterMode = TopicFilterMode.TODAY_POPULAR)
        assertEquals("$topicUrl?a=tracked&snapshot=99&p=2", second)
        assertEquals(url, page(url, listOf(today)).activeFilterQueryUrl)
    }
}
