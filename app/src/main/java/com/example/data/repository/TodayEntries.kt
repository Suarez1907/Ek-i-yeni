package com.example.data.repository

import com.example.data.model.TopicFilterMode
import com.example.data.model.TopicPageData
import com.example.data.remote.EksiParser

/**
 * Sunucu `?a=popular` / `?day=` filtresini uygulamadıysa (tüm başlığı döndürdüyse) istenen günün
 * entry'lerini sırayla `?day=bugün` adresinde ve başlığın son sayfasında arar.
 */
internal suspend fun restrictToRequestedDay(
    eksiParser: EksiParser,
    primary: TopicPageData,
    day: String?,
    page: Int,
    cleanUrl: String,
    load: suspend (url: String, page: Int, mode: TopicFilterMode) -> TopicPageData
): TopicPageData {
    val kept = eksiParser.keepEntriesOfDay(primary.entries, day)
    if (kept.isNotEmpty() && kept.size == primary.entries.size) return primary
    if (page > 1) return primary.copy(entries = kept)

    val targetDay = day ?: eksiParser.dayIso()
    if (day == null) {
        val dayPage = try {
            load("$cleanUrl?day=$targetDay", 1, TopicFilterMode.TODAY_POPULAR)
        } catch (e: java.io.IOException) {
            if (kept.isEmpty()) throw e
            return primary.copy(entries = kept, pageCount = 1)
        }
        val dayEntries = eksiParser.keepEntriesOfDay(dayPage.entries, targetDay)
        if (dayEntries.isNotEmpty()) {
            val filterApplied = dayEntries.size == dayPage.entries.size
            return dayPage.copy(
                entries = dayEntries,
                pageCount = if (filterApplied) dayPage.pageCount else 1
            )
        }
    }
    if (kept.isNotEmpty()) return primary.copy(entries = kept, pageCount = 1)

    // Filtre yok sayıldı ve birden çok sayfa var: en yeni entry'ler son sayfadadır.
    if (primary.entries.isNotEmpty() && primary.pageCount > 1) {
        val lastPage = load(cleanUrl, primary.pageCount, TopicFilterMode.ALL)
        return primary.copy(
            entries = eksiParser.keepEntriesOfDay(lastPage.entries, targetDay),
            pageCount = 1
        )
    }
    return primary.copy(entries = emptyList(), pageCount = 1)
}
