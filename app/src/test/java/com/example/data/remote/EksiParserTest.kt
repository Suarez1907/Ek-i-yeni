package com.example.data.remote

import android.net.Uri
import com.example.data.model.TopicFilterMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * [EksiParser.buildTopicPageUrl] regresyon testleri.
 *
 * Autocomplete'ten gelen `https://eksisozluk.com/?q=kastamonu` URL'sinde
 * `substringBefore('?')` sorguyu siliyordu; sonuç ana sayfa (`https://eksisozluk.com/`)
 * oluyor ve kullanıcı rastgele bir başlığa gidiyordu.
 */
@RunWith(RobolectricTestRunner::class)
class EksiParserTest {

    private val parser = EksiParser()

    @Test
    fun buildTopicPageUrl_preservesAutocompleteQueryParamInAllMode() {
        val result = parser.buildTopicPageUrl(
            baseOrRawUrl = "https://eksisozluk.com/?q=kastamonu",
            page = 1,
            filterMode = TopicFilterMode.ALL
        )

        val uri = Uri.parse(result)
        assertEquals("eksisozluk.com", uri.host)
        assertEquals("/", uri.path)
        assertEquals("kastamonu", uri.getQueryParameter("q"))
        // q parametresi çoğaltılmamalı
        assertEquals(listOf("kastamonu"), uri.getQueryParameters("q"))
        assertTrue(result.startsWith("https://eksisozluk.com/?q=kastamonu"))
    }

    @Test
    fun buildTopicPageUrl_preservesAutocompleteQueryParamWithPagination() {
        val result = parser.buildTopicPageUrl(
            baseOrRawUrl = "https://eksisozluk.com/?q=kastamonu",
            page = 2,
            filterMode = TopicFilterMode.ALL
        )

        val uri = Uri.parse(result)
        assertEquals("/", uri.path)
        assertEquals("kastamonu", uri.getQueryParameter("q"))
        assertEquals("2", uri.getQueryParameter("p"))
        assertEquals(listOf("kastamonu"), uri.getQueryParameters("q"))
    }

    @Test
    fun buildTopicPageUrl_withoutQueryParam_unchangedRegression() {
        val result = parser.buildTopicPageUrl(
            baseOrRawUrl = "https://eksisozluk.com/kastamonu--123456",
            page = 1,
            filterMode = TopicFilterMode.ALL
        )

        assertEquals("https://eksisozluk.com/kastamonu--123456", result)
        assertNull(Uri.parse(result).getQueryParameter("q"))
    }

    @Test
    fun buildTopicPageUrl_withoutQueryParam_paginationRegression() {
        val result = parser.buildTopicPageUrl(
            baseOrRawUrl = "https://eksisozluk.com/kastamonu--123456",
            page = 3,
            filterMode = TopicFilterMode.ALL
        )

        assertEquals("https://eksisozluk.com/kastamonu--123456?p=3", result)
    }

    @Test
    fun buildTopicPageUrl_queryParamWithTodayPopular_appliesFilterAndPreservesQuery() {
        val result =
            parser.buildTopicPageUrl(
                baseOrRawUrl = "https://eksisozluk.com/?q=kastamonu",
                page = 1,
                filterMode = TopicFilterMode.TODAY_POPULAR,
            )

        val uri = Uri.parse(result)
        assertEquals("kastamonu", uri.getQueryParameter("q"))
        assertEquals("popular", uri.getQueryParameter("a"))
        assertEquals(listOf("kastamonu"), uri.getQueryParameters("q"))
    }

    @Test
    fun buildTopicPageUrl_queryParamWithSukelaAll_appliesFilterAndPreservesQuery() {
        val result =
            parser.buildTopicPageUrl(
                baseOrRawUrl = "https://eksisozluk.com/?q=kastamonu",
                page = 2,
                filterMode = TopicFilterMode.SUKELA_ALL,
            )

        val uri = Uri.parse(result)
        assertEquals("kastamonu", uri.getQueryParameter("q"))
        assertEquals("nice", uri.getQueryParameter("a"))
        assertEquals("2", uri.getQueryParameter("p"))
        assertEquals(listOf("kastamonu"), uri.getQueryParameters("q"))
    }

    @Test
    fun buildTopicPageUrl_blankQueryParam_isNotPreserved() {
        val result = parser.buildTopicPageUrl(
            baseOrRawUrl = "https://eksisozluk.com/?q=",
            page = 1,
            filterMode = TopicFilterMode.ALL
        )

        assertNull(Uri.parse(result).getQueryParameter("q"))
    }
}
