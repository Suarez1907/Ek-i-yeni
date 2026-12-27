package com.example.data.repository

import android.net.Uri
import android.os.SystemClock
import android.util.LruCache
import android.webkit.CookieManager
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.example.data.local.BookmarkedEntryEntity
import com.example.data.local.EksinDao
import com.example.data.local.ReadStateDao
import com.example.data.local.TopicReadStateEntity
import com.example.data.model.AuthorEntryTab
import com.example.data.model.AuthorProfileData
import com.example.data.model.EksiChannel
import com.example.data.model.EntryItem
import com.example.data.model.MessageThreadDetail
import com.example.data.model.MessageThreadItem
import com.example.data.model.LeftFrameSection
import com.example.data.model.PeriodicRankingTab
import com.example.data.model.PeriodicTimeRange
import com.example.data.model.RankedTopicOrEntryItem
import com.example.data.model.SearchFilter
import com.example.data.model.TopicFilterMode
import com.example.data.model.TopicItem
import com.example.data.model.TopicPageData
import com.example.data.remote.EksiParser
import com.example.network.WebViewCookieJar
import com.example.network.WebViewFetchBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * "Bugün" sekmesi sayfa önbellek girdisi:
 * - [isComplete] `false` iken paralel isteklerden İLK tamamlananın (1 sn içinde) hızlı sonucunu tutar.
 * - [isComplete] `true` olduğunda ikinci paralel isteğin birleştirilmiş nihai sonucunu tutar.
 */
data class BugunPageCacheEntry(
    val items: List<TopicItem>,
    val isComplete: Boolean,
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * Ekşi+ veri katmanı:
 * - Tüm HTML ve JSON veri çekme işlemlerini [WebViewFetchBridge] üzerinden gerçekleştirir.
 * - "Bugün" sekmesini sıfır sıralı (sequential) bekleme, paralel maksimum 2 hızlı kaynak (`isAjax = true`),
 *   anında ekrana basma (Progressive Loading) ve Gündem yüklendikten 500ms sonra arka planda
 *   ön yükleme (`prefetchBugunTopics`) ile 0ms gecikmeli olarak sunar.
 */
@Singleton
class EksiRepository @Inject constructor(
    private val webViewFetchBridge: WebViewFetchBridge,
    private val eksiParser: EksiParser,
    private val readStateDao: ReadStateDao,
    private val eksinDao: EksinDao
) {

    // Arka plan işlerinde beklenmeyen bir hata uygulamayı çökertmesin; yalnızca kaydedilir.
    private val repositoryScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + kotlinx.coroutines.CoroutineExceptionHandler { _, throwable ->
            android.util.Log.e("EksiRepository", "Arka plan işi beklenmedik şekilde başarısız oldu", throwable)
        }
    )

    init {
        com.example.util.MemoryTrimRegistry.register("EksiRepository") { clearMemoryCaches() }
    }

    /**
     * DEBE ve Dönemsel Enler entry'lerinin beğeni (`data-favorite-count`) ve yazar bilgilerini
     * tekrar tekrar ağdan çekmemek için tutulan bellek içi (in-memory) önbellekler.
     */
    private val entryFavoriteCountCache = ConcurrentHashMap<String, Int>()
    private val entryAuthorCache = ConcurrentHashMap<String, String>()
    private val entryResolvedIdCache = ConcurrentHashMap<String, String>()
    private val entryTopicTitleCache = ConcurrentHashMap<String, String>()

    /**
     * Yazar profil sekmelerindeki (son, en çok fav, en beğenilen, favoriler) entry listeleri için
     * basit bellek içi önbellek. Anahtar: `"nick|tab"`.
     */
    private val authorProfileEntriesCache = ConcurrentHashMap<String, List<EntryItem>>()

    /**
     * Hafızadaki Gündem 1. sayfa başlıkları (`gundemTopics`) ve hızlı URL seti (`gundemPage1UrlCache`).
     * "Bugün" sekmesi yenilenirken Gündem 1. sayfası ASLA ağdan tekrar çekilmez; doğrudan bu
     * bellek içi listeyle karşılaştırılıp mükerrer başlıklar filtrelenir.
     */
    private val gundemPage1UrlCache: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val _gundemTopics = MutableStateFlow<List<TopicItem>>(emptyList())
    val gundemTopics: StateFlow<List<TopicItem>> = _gundemTopics.asStateFlow()

    /**
     * "Bugün" sekmesi için anında ekrana basılan (Progressive Loading) ve sekme geçişlerinde
     * korunan bellek içi başlık durumu (`bugunTopics`), yükleme göstergesi (`isBugunLoading`)
     * ve sayfa bazlı önbellek (`bugunPageCache`).
     */
    private val bugunPageCache = ConcurrentHashMap<Int, BugunPageCacheEntry>()
    private val inFlightBugunPageJobs = ConcurrentHashMap<Int, Job>()
    private val _bugunTopics = MutableStateFlow<List<TopicItem>>(emptyList())
    val bugunTopics: StateFlow<List<TopicItem>> = _bugunTopics.asStateFlow()

    private val _isBugunLoading = MutableStateFlow(false)
    val isBugunLoading: StateFlow<Boolean> = _isBugunLoading.asStateFlow()

    // Gerçek "bugün" listesi alınamadığında gündem/kanal başlıklarıyla doldurulan
    // yaklaşık liste gösterildiğini arayüze bildirir; kullanıcı bunun gerçek liste olmadığını görür.
    private val _isBugunApproximate = MutableStateFlow(false)
    val isBugunApproximate: StateFlow<Boolean> = _isBugunApproximate.asStateFlow()

    @Volatile
    private var activeBugunPagingSource: BugunTopicsPagingSource? = null

    @Volatile
    private var gundemFirstPageLoadedListener: (() -> Unit)? = null

    @Volatile
    private var explicitUserLoggedInFlag: Boolean? = null

    /**
     * Gündem, Bugün, Kanallar ve Olaylar sekmelerinden yüklenen başlıkların bellek içi önbelleği.
     * Arama kutusuna yazmaya başlandığında 0 milisaniye gecikmeyle anlık başlık önerisi üretmek için kullanılır.
     */
    private val cachedKnownTopics = ConcurrentHashMap<String, TopicItem>()

    /**
     * Gündem 1. sayfası yüklendiğinde ViewModel'in 500ms sonra arka planda `prefetchBugunTopics()`
     * başlatabilmesi için dinleyici kaydeder.
     */
    fun setOnGundemFirstPageLoadedListener(listener: () -> Unit) {
        gundemFirstPageLoadedListener = listener
        if (_gundemTopics.value.isNotEmpty()) {
            listener.invoke()
        }
    }

    fun setUserLoggedInState(isLoggedIn: Boolean) {
        explicitUserLoggedInFlag = isLoggedIn
    }

    /**
     * Kullanıcının Ekşi Sözlük oturumu açıp açmadığını kontrol eder.
     * Giriş yapılmışsa `/basliklar/bugun?p={page}` tek istekle (`isAjax = true`) çekilir.
     */
    fun isUserLoggedIn(baseDomain: String): Boolean {
        explicitUserLoggedInFlag?.let { if (it) return true }
        return try {
            if (!WebViewCookieJar.isHardwareWebViewSupported()) return false
            val rawCookie = CookieManager.getInstance().getCookie(baseDomain).orEmpty()
            if (rawCookie.isBlank()) return false
            rawCookie.split(";").any { segment ->
                val name = segment.substringBefore('=').trim()
                val value = segment.substringAfter('=', "").trim()
                value.isNotEmpty() && (
                    // "iq" anonim ziyaretçilere de verilir; oturum göstergesi sayılmaz
                    // (WebViewCookieJar.hasActiveUserSession ile aynı kural).
                    name.equals("a", ignoreCase = true) ||
                        name.equals(".ASPXAUTH", ignoreCase = true)
                    )
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun clearGundemCache() {
        webViewFetchBridge.invalidateCachedResponses("/basliklar/gundem")
        gundemPage1UrlCache.clear()
        _gundemTopics.value = emptyList()
    }

    /**
     * Kullanıcı özellikle "Yenile" veya "Pull-to-Refresh" yaptığında "Bugün" önbelleğini temizler.
     * Normal sekme geçişlerinde bu metot ÇAĞRILMAZ; böylece hafızadaki "Bugün" listesi 0ms'de açılır.
     */
    fun clearBugunCache() {
        inFlightBugunPageJobs.values.forEach { it.cancel() }
        inFlightBugunPageJobs.clear()
        bugunPageCache.clear()
        webViewFetchBridge.invalidateCachedResponses("/bugun")
        _bugunTopics.value = emptyList()
    }

    /**
     * `EksinApplication.onTrimMemory` çağrıldığında bellek içi önbellekleri güvenli şekilde temizler.
     */
    fun clearMemoryCaches() {
        entryFavoriteCountCache.clear()
        entryAuthorCache.clear()
        entryResolvedIdCache.clear()
        entryTopicTitleCache.clear()
        cachedKnownTopics.clear()
        parsedTopicPages.evictAll()
    }

    /** Oturum değiştiğinde veya kullanıcı yenilediğinde tüm kişisel/bayat yanıtları atar. */
    fun invalidateAllContent() {
        parsedTopicPages.evictAll()
        authorProfileEntriesCache.clear()
        webViewFetchBridge.clearCachedResponses()
    }

    fun clearParsedTopicPages() = parsedTopicPages.evictAll()

    fun invalidateChannelCache(channel: EksiChannel) {
        webViewFetchBridge.invalidateCachedResponses("/basliklar/kanal/${channel.slug}")
    }

    fun invalidateDebeCache() {
        webViewFetchBridge.invalidateCachedResponses("/debe")
        webViewFetchBridge.invalidateCachedResponses("/istatistik/")
    }

    fun invalidateOlaylarCache() {
        webViewFetchBridge.invalidateCachedResponses("/basliklar/olay")
    }

    private class ParsedTopicPage(val data: TopicPageData, val loadedAtMs: Long)

    /** Ayrıştırılmış başlık sayfaları: geri dönülen veya ön yüklenen başlık beklemeden açılır. */
    private val parsedTopicPages = LruCache<String, ParsedTopicPage>(PARSED_PAGE_CACHE_SIZE)

    private fun parsedPageKey(
        url: String,
        page: Int,
        filterMode: TopicFilterMode,
        keyword: String
    ): String {
        val path = url.substringAfter("://", url).substringAfter('/')
        return "$filterMode|$page|${keyword.trim()}|$path"
    }

    /** Sayfa bellekte tazeyse ağa çıkmadan döndürür. */
    fun peekTopicPage(
        url: String,
        page: Int,
        filterMode: TopicFilterMode,
        inTopicSearchKeyword: String = ""
    ): TopicPageData? {
        val key = parsedPageKey(url, page.coerceAtLeast(1), filterMode, inTopicSearchKeyword)
        val cached = parsedTopicPages.get(key) ?: return null
        if (SystemClock.elapsedRealtime() - cached.loadedAtMs <= PARSED_PAGE_TTL_MS) return cached.data
        parsedTopicPages.remove(key)
        return null
    }

    fun getCachedBugunPage(page: Int): BugunPageCacheEntry? {
        return bugunPageCache[page]
    }

    fun hasCachedBugunTopics(): Boolean {
        return bugunPageCache[1]?.items?.isNotEmpty() == true || _bugunTopics.value.isNotEmpty()
    }

    internal fun registerActiveBugunPagingSource(source: BugunTopicsPagingSource) {
        activeBugunPagingSource = source
    }

    /**
     * 3. ÖZELLİK: ARKA PLANDA ÖN YÜKLEME (PREFETCH) VE ÖNBELLEK:
     * Uygulama ilk açıldığında Gündem yüklendikten hemen 500ms sonra arka planda sessizce
     * "Bugün" listesini hazırlar. Kullanıcı "Bugün" sekmesine tıkladığında 0ms bekleme süresiyle
     * anında hazır listeyi görür.
     */
    suspend fun prefetchBugunTopics(forceRefresh: Boolean = false): List<TopicItem> =
        withContext(Dispatchers.IO) {
            if (!forceRefresh) {
                val existing = bugunPageCache[1]
                if (existing != null && existing.items.isNotEmpty()) {
                    if (_bugunTopics.value.isEmpty()) {
                        _bugunTopics.value = existing.items
                    }
                    return@withContext existing.items
                }
            } else {
                clearBugunCache()
            }

            loadBugunPageProgressive(
                page = 1,
                forceRefresh = forceRefresh
            )
        }

    /**
     * "BUGÜN" SEKMESİ HIZLI YÜKLEME:
     * - Önce doğrudan `/basliklar/bugun` sol-frame kaynağını tek AJAX isteğiyle dener.
     * - Zaten hafızada (`gundemTopics` / `gundemPage1UrlCache`) var olan Gündem 1. sayfa başlıklarını
     *   tekrar ağdan ÇEKMEZ; doğrudan hafızadaki listeyle karşılaştırıp mükerrerleri filtreler.
     * - Doğrudan kaynak boşsa `coroutineScope` ve `async` ile EN FAZLA 2
     *   hızlı kaynağı (Gündem'in `page + 1` sayfası `/basliklar/gundem?p=2` ve aktif ana kanal
     *   `/basliklar/kanal/spor` veya `/basliklar/kanal/siyaset`) TAMAMEN PARALEL çeker.
     * - Paralel isteklerden İLK hangisi tamamlanırsa hiç beklemeden `bugunTopics` state'ini ve
     *   `bugunPageCache` önbelleğini günceller, `isBugunLoading`'i kapatır ve ilk listeyi anında döndürür.
     * - İkinci paralel istek tamamlandığında listeyi arka planda sessizce zenginleştirir.
     */
    suspend fun loadBugunPageProgressive(
        page: Int,
        forceRefresh: Boolean = false
    ): List<TopicItem> = withContext(Dispatchers.IO) {
        val safePage = page.coerceAtLeast(1)

        if (!forceRefresh) {
            val cached = bugunPageCache[safePage]
            if (cached != null && cached.items.isNotEmpty()) {
                if (safePage == 1 && _bugunTopics.value.isEmpty()) {
                    _bugunTopics.value = cached.items
                }
                return@withContext cached.items
            }
        }

        if (safePage == 1) {
            _isBugunLoading.value = true
        }

        val baseDomain = webViewFetchBridge.getActiveBaseDomain().ifBlank {
            WebViewCookieJar.DEFAULT_BASE_URL
        }.trimEnd('/')

        try {
            // Önce diğer sekmelerle aynı hızlı sol-frame yolunu kullan. Bu yol sonuç
            // döndürüyorsa kanal ve gündem yedeklerini hiç bekletme.
            // Giriş yoksa giriş gerektirmeyen hafif mobil parçayı (`/basliklar/m/bugun`)
            // AJAX ile çek; giriş varsa mevcut `/basliklar/bugun` yolunu sürdür.
            val bugunPath =
                if (!isUserLoggedIn(baseDomain)) {
                    if (safePage == 1) "/basliklar/m/bugun" else "/basliklar/m/bugun?p=$safePage"
                } else if (safePage == 1) {
                    "/basliklar/bugun"
                } else {
                    "/basliklar/bugun?p=$safePage"
                }
            val bugunUrl = "$baseDomain$bugunPath"
            val bugunHtml =
                runCatching {
                    webViewFetchBridge.fetchHtml(rawUrl = bugunUrl, isAjax = true)
                }.getOrDefault("")
            val parsedBugun =
                withContext(Dispatchers.Default) {
                    eksiParser.parseLeftFrameTopics(bugunHtml, isTrackedSection = false)
                }
            // Boş AJAX yanıtında aynı URL'yi isAjax=false ile tekrar çağırma (çift bekleme);
            // doğrudan aşağıdaki hızlı paralel fallback'e geç.
            val filteredBugun = filterAgainstInMemoryGundem(parsedBugun)
            if (filteredBugun.isNotEmpty()) {
                cacheKnownTopics(filteredBugun)
                bugunPageCache[safePage] =
                    BugunPageCacheEntry(
                        items = filteredBugun,
                        isComplete = true,
                    )
                if (safePage == 1) {
                    _bugunTopics.value = filteredBugun
                    _isBugunLoading.value = false
                    _isBugunApproximate.value = false
                }
                return@withContext filteredBugun
            }
            if (safePage == 1) {
                _isBugunApproximate.value = true
            } else if (!_isBugunApproximate.value) {
                // Gerçek "bugün" listesi bitti; sonuna ilgisiz gündem/kanal başlıkları ekleme.
                return@withContext emptyList()
            }

            // 1c & 2) `/basliklar/bugun` boş veya Gündem ile aynı döndüğünde:
            // EN FAZLA 2 hızlı kaynağı (`isAjax = true`, boşsa `isAjax = false` fallback) TAMAMEN PARALEL başlat.
            // İlk tamamlanan kaynağı ANINDA ekrana bas, ikinci tamamlandığında sessizce zenginleştir!
            val firstReadyDeferred = CompletableDeferred<List<TopicItem>>()

            val primaryFastChannel = when ((safePage - 1) % 4) {
                0 -> EksiChannel.SPOR
                1 -> EksiChannel.SIYASET
                2 -> EksiChannel.EKONOMI
                else -> EksiChannel.TEKNOLOJI
            }
            val channelPage = ((safePage - 1) / 4) + 1
            val deeperAgendaPage = (safePage + 1).coerceAtMost(15)

            inFlightBugunPageJobs[safePage]?.cancel()
            val enrichmentJob = repositoryScope.launch {
                val resultChannel = Channel<List<TopicItem>>(capacity = 2)

                // Paralel Kaynak 1: Gündem'in bir sonraki sayfası (`/basliklar/gundem?p=2` vb.)
                val sourceADeferred = async(Dispatchers.IO) {
                    val deeperUrl = "$baseDomain/basliklar/gundem?p=$deeperAgendaPage&_=${System.currentTimeMillis()}"
                    val ajaxHtml = runCatching {
                        webViewFetchBridge.fetchHtml(rawUrl = deeperUrl, isAjax = true)
                    }.getOrDefault("")
                    var parsed = withContext(Dispatchers.Default) {
                        eksiParser.parseLeftFrameTopics(ajaxHtml, isTrackedSection = false)
                    }
                    if (parsed.isEmpty()) {
                        val fullHtml = runCatching {
                            webViewFetchBridge.fetchHtml(rawUrl = deeperUrl, isAjax = false)
                        }.getOrDefault("")
                        parsed = withContext(Dispatchers.Default) {
                            eksiParser.parseLeftFrameTopics(fullHtml, isTrackedSection = false)
                        }
                    }
                    val filtered = filterAgainstInMemoryGundem(parsed)
                    resultChannel.trySend(filtered)
                    filtered
                }

                // Paralel Kaynak 2: Aktif ana kanal (`/basliklar/kanal/spor` veya `/basliklar/kanal/siyaset`)
                val sourceBDeferred = async(Dispatchers.IO) {
                    val channelUrl = eksiParser.buildChannelTopicsUrl(
                        baseDomain = baseDomain,
                        channel = primaryFastChannel,
                        page = channelPage,
                        useRawTurkishSlug = false
                    )
                    val ajaxHtml = runCatching {
                        webViewFetchBridge.fetchHtml(rawUrl = channelUrl, isAjax = true)
                    }.getOrDefault("")
                    var parsed = withContext(Dispatchers.Default) {
                        eksiParser.parseChannelTopics(ajaxHtml)
                    }
                    if (parsed.isEmpty()) {
                        val fullHtml = runCatching {
                            webViewFetchBridge.fetchHtml(rawUrl = channelUrl, isAjax = false)
                        }.getOrDefault("")
                        parsed = withContext(Dispatchers.Default) {
                            eksiParser.parseChannelTopics(fullHtml)
                        }
                    }
                    val filtered = filterAgainstInMemoryGundem(parsed)
                    resultChannel.trySend(filtered)
                    filtered
                }

                // 2. KURAL (ANINDA EKRANA BASMA - PROGRESSIVE LOADING):
                // Paralel 2 istekten İLK hangisi tamamlanırsa hiç beklemeden UI state'ini güncelle!
                val firstBatch = resultChannel.receive()
                if (firstBatch.isNotEmpty()) {
                    cacheKnownTopics(firstBatch)
                    bugunPageCache[safePage] = BugunPageCacheEntry(
                        items = firstBatch,
                        isComplete = false
                    )
                    if (safePage == 1) {
                        _bugunTopics.value = firstBatch
                        _isBugunLoading.value = false
                    }
                    if (!firstReadyDeferred.isCompleted) {
                        firstReadyDeferred.complete(firstBatch)
                    }
                }

                // İkinci paralel istek tamamlandığında listeyi sessizce zenginleştir
                val secondBatch = resultChannel.receive()
                val mergedItems = mergeAndDeduplicateBugunTopics(
                    batchA = sourceADeferred.await(),
                    batchB = sourceBDeferred.await()
                )

                if (mergedItems.isNotEmpty()) {
                    cacheKnownTopics(mergedItems)
                    val hadInitialEmission = firstReadyDeferred.isCompleted && firstBatch.isNotEmpty()
                    bugunPageCache[safePage] = BugunPageCacheEntry(
                        items = mergedItems,
                        isComplete = true
                    )
                    if (safePage == 1) {
                        _bugunTopics.value = mergedItems
                        _isBugunLoading.value = false
                    }

                    if (!firstReadyDeferred.isCompleted) {
                        firstReadyDeferred.complete(mergedItems)
                    } else if (hadInitialEmission && mergedItems.size > firstBatch.size) {
                        // İlk parti zaten ekrana basılmıştı; şimdi zenginleştirilmiş tam listeyi
                        // bellekten (0ms) göstermek için PagingSource'u tek seferlik sessizce yenile
                        activeBugunPagingSource?.invalidate()
                    }
                } else {
                    if (safePage == 1) {
                        _isBugunLoading.value = false
                    }
                    if (!firstReadyDeferred.isCompleted) {
                        firstReadyDeferred.complete(emptyList())
                    }
                }
            }

            inFlightBugunPageJobs[safePage] = enrichmentJob
            enrichmentJob.invokeOnCompletion {
                inFlightBugunPageJobs.remove(safePage, enrichmentJob)
                // İş iptal edilir ya da hata ile biterse bekleyen çağıran sonsuza kadar
                // asılı kalmasın: önbellekteki listeyle (yoksa boş) tamamla.
                if (!firstReadyDeferred.isCompleted) {
                    if (safePage == 1 && inFlightBugunPageJobs[safePage] == null) {
                        _isBugunLoading.value = false
                    }
                    firstReadyDeferred.complete(bugunPageCache[safePage]?.items ?: emptyList())
                }
            }

            firstReadyDeferred.await()
        } catch (e: kotlinx.coroutines.CancellationException) {
            if (safePage == 1) {
                _isBugunLoading.value = false
            }
            throw e
        } catch (e: Throwable) {
            if (safePage == 1) {
                _isBugunLoading.value = false
            }
            bugunPageCache[safePage]?.items ?: emptyList()
        }
    }

    /**
     * 1d) Zaten hafızada (`gundemTopics` / `gundemPage1UrlCache`) var olan Gündem 1. sayfa
     * başlıklarını ağdan tekrar çekmeden doğrudan hafızadaki listeyle karşılaştırıp mükerrerleri ayıklar.
     */
    private fun filterAgainstInMemoryGundem(candidates: List<TopicItem>): List<TopicItem> {
        if (candidates.isEmpty()) return emptyList()
        val inMemoryGundemUrls = gundemPage1UrlCache
        val inMemoryGundemTitles = _gundemTopics.value
            .mapTo(HashSet()) { it.title.trim().lowercase() }

        val filtered = candidates.filterNot { item ->
            val cleanUrlKey = item.cleanUrl.trim().lowercase()
            val titleKey = item.title.trim().lowercase()
            inMemoryGundemUrls.contains(cleanUrlKey) || inMemoryGundemTitles.contains(titleKey)
        }
            .distinctBy { it.cleanUrl.trim().lowercase() }
            .distinctBy { it.title.trim().lowercase() }

        return filtered.ifEmpty {
            candidates
                .distinctBy { it.cleanUrl.trim().lowercase() }
                .distinctBy { it.title.trim().lowercase() }
        }
    }

    private fun mergeAndDeduplicateBugunTopics(
        batchA: List<TopicItem>,
        batchB: List<TopicItem>
    ): List<TopicItem> {
        if (batchA.isEmpty()) return batchB
        if (batchB.isEmpty()) return batchA

        val interleaved = ArrayList<TopicItem>(batchA.size + batchB.size)
        val maxLen = maxOf(batchA.size, batchB.size)
        for (i in 0 until maxLen) {
            if (i < batchB.size) interleaved.add(batchB[i])
            if (i < batchA.size) interleaved.add(batchA[i])
        }

        return filterAgainstInMemoryGundem(interleaved)
    }

    fun cacheKnownTopics(topics: List<TopicItem>) {
        for (topic in topics) {
            val key = topic.title.trim().lowercase()
            if (key.isNotBlank()) {
                val existing = cachedKnownTopics[key]
                if (existing == null || topic.entryCount >= existing.entryCount) {
                    cachedKnownTopics[key] = topic
                }
            }
        }
    }

    /**
     * Arama kutusuna yazmaya başlandığında (en az 2 karakter) hafızadaki mevcut Gündem/Bugün/Kanal
     * başlıkları içinden eşleşenleri 0 milisaniye gecikmeyle döndürür.
     */
    fun getInstantLocalTopicMatches(query: String): List<TopicItem> {
        val locale = Locale("tr", "TR")
        val cleanQuery = query.trim().lowercase(locale)
        if (cleanQuery.length < 2) return emptyList()
        return cachedKnownTopics.values
            .filter { topic ->
                val normalizedTitle = topic.title.trim().lowercase(locale)
                normalizedTitle.startsWith(cleanQuery) ||
                    normalizedTitle.split(Regex("\\s+")).any { it.startsWith(cleanQuery) }
            }
            .sortedWith(
                compareByDescending<TopicItem> {
                    it.title.trim().lowercase(locale).startsWith(cleanQuery)
                }
                    .thenByDescending { it.entryCount }
            )
            .distinctBy { it.title.trim().lowercase(locale) }
            .take(5)
    }

    /**
     * `https://eksisozluk.com/autocomplete/query?q=${Uri.encode(query)}` adresinden canlı
     * `Titles` (Başlık) ve `Nicks` (`@yazar`) önerilerini çeker; hata veya boş yanıt durumunda
     * `/basliklar/ara?SearchForm.Keywords=${Uri.encode(query)}` sonuçlarına fallback yapar.
     */
    suspend fun fetchAutocompleteSuggestions(
        query: String
    ): Pair<List<TopicItem>, List<String>> = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        if (cleanQuery.length < 2) return@withContext emptyList<TopicItem>() to emptyList()

        val baseDomain = webViewFetchBridge.getActiveBaseDomain().ifBlank {
            WebViewCookieJar.DEFAULT_BASE_URL
        }.trimEnd('/')

        val localMatches = getInstantLocalTopicMatches(cleanQuery)

        try {
            val autocompleteUrl = "$baseDomain/autocomplete/query?q=${Uri.encode(cleanQuery)}&_=${System.currentTimeMillis()}"
            val rawResponse = runCatching {
                webViewFetchBridge.fetchHtml(rawUrl = autocompleteUrl, isAjax = true)
            }.getOrDefault("")

            var (parsedTitles, parsedNicks) = withContext(Dispatchers.Default) {
                eksiParser.parseAutocompleteResponse(
                    rawResponse = rawResponse,
                    baseDomain = baseDomain
                )
            }

            val isValidAutocompleteJson = runCatching {
                val trimmed = rawResponse.trim()
                trimmed.startsWith("{") && trimmed.endsWith("}") &&
                    JSONObject(trimmed).let { json ->
                        json.has("Titles") || json.has("titles") ||
                            json.has("Nicks") || json.has("nicks")
                    }
            }.getOrDefault(false)

            // Geçerli ama boş autocomplete JSON yanıtı hata değildir; tam sayfa
            // /basliklar/ara fallback'ine düşmek gereksiz ağ isteği üretir.
            if (!isValidAutocompleteJson && parsedTitles.isEmpty() && parsedNicks.isEmpty()) {
                val searchFallbackUrl = eksiParser.buildSearchUrl(
                    filter = SearchFilter(keywords = cleanQuery),
                    page = 1
                )
                val searchHtml = runCatching {
                    webViewFetchBridge.fetchHtml(rawUrl = searchFallbackUrl, isAjax = false)
                }.getOrDefault("")
                val searchParsed = withContext(Dispatchers.Default) {
                    eksiParser.parseSearchResults(
                        html = searchHtml,
                        query = cleanQuery,
                        requestedPage = 1
                    )
                }
                parsedTitles = searchParsed.topics
            }

            val enrichedRemoteTitles = parsedTitles.map { remoteTopic ->
                val cached = cachedKnownTopics[remoteTopic.title.trim().lowercase(Locale("tr", "TR"))]
                cached ?: remoteTopic
            }

            val mergedTitles = (enrichedRemoteTitles + localMatches)
                .distinctBy { it.title.trim().lowercase(Locale("tr", "TR")) }
                .take(12)

            cacheKnownTopics(mergedTitles)
            mergedTitles to parsedNicks.take(8)
        } catch (_: Throwable) {
            localMatches to emptyList()
        }
    }

    fun observeBookmarks(): Flow<List<BookmarkedEntryEntity>> =
        eksinDao.observeBookmarkedEntries()

    /**
     * Profil ekranındaki "Son Okunan Başlıklar" listesi için tüm okuma geçmişini gözlemler.
     */
    fun observeAllReadStates(): Flow<List<TopicReadStateEntity>> =
        readStateDao.observeAllReadStates()

    /**
     * Başlığa İLK girildiğinde tek seferlik (`suspend` / `firstOrNull` mantığıyla)
     * kalınan sayfa (`pageNumber`) ve entry (`entryId`, `scrollOffset`) bilgisini getirir.
     */
    suspend fun getSavedTopicReadState(
        rawOrCleanTopicUrl: String,
        topicId: String = ""
    ): TopicReadStateEntity? = withContext(Dispatchers.IO) {
        val canonicalKey = normalizeTopicKey(rawOrCleanTopicUrl)
        val byKey = readStateDao.getReadStateByKey(canonicalKey)
        if (byKey != null) return@withContext byKey

        if (topicId.isNotBlank()) {
            return@withContext readStateDao.getReadStateByTopicId(topicId)
        }
        null
    }

    /**
     * Kullanıcı başlık içinde kaydırma yaptıkça veya sayfa değiştirdikçe en son okunan
     * `entryId`, `pageNumber`, `scrollIndex` ve `scrollOffset` değerlerini Room veritabanına kaydeder.
     */
    suspend fun saveTopicReadState(
        topicUrl: String,
        topicId: String = "",
        topicTitle: String,
        topicSlug: String = "",
        entryId: String,
        pageNumber: Int,
        scrollIndex: Int,
        scrollOffset: Int,
        totalKnownPages: Int = 1
    ) = withContext(Dispatchers.IO) {
        if (entryId.isBlank()) return@withContext
        val canonicalKey = normalizeTopicKey(topicUrl)
        val entity = TopicReadStateEntity(
            topicKey = canonicalKey,
            topicId = topicId,
            topicTitle = topicTitle,
            topicSlug = topicSlug,
            topicUrl = canonicalKey,
            entryId = entryId,
            pageNumber = pageNumber.coerceAtLeast(1),
            scrollIndex = scrollIndex.coerceAtLeast(0),
            scrollOffset = scrollOffset.coerceAtLeast(0),
            totalKnownPages = totalKnownPages.coerceAtLeast(pageNumber.coerceAtLeast(1)),
            updatedAtMs = System.currentTimeMillis()
        )
        readStateDao.upsertReadState(entity)
    }

    suspend fun deleteTopicReadState(topicKey: String) = withContext(Dispatchers.IO) {
        val canonicalKey = normalizeTopicKey(topicKey)
        readStateDao.deleteReadState(canonicalKey)
    }

    suspend fun clearAllReadStates() = withContext(Dispatchers.IO) {
        readStateDao.clearAllReadStates()
    }

    fun normalizeTopicKey(rawUrl: String): String {
        return eksiParser.stripTrackedParameters(rawUrl)
    }

    suspend fun toggleBookmark(entry: EntryItem) {
        eksinDao.upsertBookmarkedEntry(
            BookmarkedEntryEntity(
                entryId = entry.id,
                topicTitle = entry.topicTitle,
                topicUrl = entry.topicUrl,
                contentHtml = entry.contentHtml,
                contentText = entry.plainText,
                author = entry.author,
                dateText = if (entry.editDate != null) {
                    "${entry.date} ~ ${entry.editDate}"
                } else {
                    entry.date
                },
                favoriteCount = entry.favoriteCount
            )
        )
    }

    suspend fun removeBookmark(entryId: String) {
        eksinDao.deleteBookmarkedEntry(entryId)
    }

    /**
     * Gündem başlıklarını (`https://eksisozluk.com/basliklar/gundem?p={page}`) bağımsız Pager ile çeker.
     * Gündem 1. sayfası yüklendiği anda hafızadaki `gundemTopics` güncellenir ve
     * 500ms sonra arka planda "Bugün" ön yüklemesi (`prefetchBugunTopics`) tetiklenir.
     */
    fun getGundemTopicsPager(): Flow<PagingData<TopicItem>> {
        return Pager(
            config = PagingConfig(
                pageSize = 25,
                prefetchDistance = 20,
                initialLoadSize = 25,
                enablePlaceholders = false
            ),
            pagingSourceFactory = {
                LeftFramePagingSource(
                    section = LeftFrameSection.GUNDEM,
                    webViewFetchBridge = webViewFetchBridge,
                    eksiParser = eksiParser,
                    gundemPage1UrlCache = gundemPage1UrlCache,
                    onTopicsLoaded = { items, page ->
                        cacheKnownTopics(items)
                        if (page == 1 && items.isNotEmpty()) {
                            _gundemTopics.value = items
                            gundemFirstPageLoadedListener?.invoke()
                        }
                    }
                )
            }
        ).flow
    }

    /**
     * Bugün sekmesini (`BugunTopicsPagingSource`) Gündem'den bağımsız ve
     * önbellek + paralel Progressive Loading destekli Pager ile sunar.
     */
    fun getBugunTopicsPager(): Flow<PagingData<TopicItem>> {
        return Pager(
            config = PagingConfig(
                pageSize = 25,
                prefetchDistance = 20,
                initialLoadSize = 25,
                enablePlaceholders = false
            ),
            pagingSourceFactory = {
                BugunTopicsPagingSource(
                    repository = this
                ).also { source ->
                    registerActiveBugunPagingSource(source)
                }
            }
        ).flow
    }

    /**
     * Olaylar (Takip Edilen Başlıklar) sekmesini bağımsız Pager ile çeker.
     */
    fun getOlaylarTopicsPager(): Flow<PagingData<TopicItem>> {
        return Pager(
            config = PagingConfig(
                pageSize = 25,
                prefetchDistance = 20,
                initialLoadSize = 25,
                enablePlaceholders = false
            ),
            pagingSourceFactory = {
                LeftFramePagingSource(
                    section = LeftFrameSection.OLAYLAR,
                    webViewFetchBridge = webViewFetchBridge,
                    eksiParser = eksiParser,
                    gundemPage1UrlCache = gundemPage1UrlCache,
                    onTopicsLoaded = { items, _ -> cacheKnownTopics(items) }
                )
            }
        ).flow
    }

    /**
     * Sol frame başlıklarını (Gündem, Bugün, Debe, Olaylar) [WebViewFetchBridge] ve Paging 3 ile çeker.
     */
    fun getLeftFrameTopicsPager(section: LeftFrameSection): Flow<PagingData<TopicItem>> {
        return when (section) {
            LeftFrameSection.GUNDEM -> getGundemTopicsPager()
            LeftFrameSection.BUGUN -> getBugunTopicsPager()
            LeftFrameSection.OLAYLAR -> getOlaylarTopicsPager()
            LeftFrameSection.DEBE -> Pager(
                config = PagingConfig(
                    pageSize = 25,
                    prefetchDistance = 20,
                    initialLoadSize = 25,
                    enablePlaceholders = false
                ),
                pagingSourceFactory = {
                    LeftFramePagingSource(
                        section = section,
                        webViewFetchBridge = webViewFetchBridge,
                        eksiParser = eksiParser,
                        gundemPage1UrlCache = gundemPage1UrlCache,
                        onTopicsLoaded = { items, _ -> cacheKnownTopics(items) }
                    )
                }
            ).flow
        }
    }

    /**
     * 1. KANALLAR SEKMESİ:
     * Seçilen kanalın (`#spor`, `#teknoloji`, `#siyaset` vb.) güncel başlıklarını
     * `https://eksisozluk.com/basliklar/kanal/{kanal_slug}?p={page}` rotasından Paging 3 ile çeker.
     */
    fun getChannelTopicsPager(channel: EksiChannel): Flow<PagingData<TopicItem>> {
        return Pager(
            config = PagingConfig(
                pageSize = 25,
                prefetchDistance = 20,
                initialLoadSize = 25,
                enablePlaceholders = false
            ),
            pagingSourceFactory = {
                ChannelTopicsPagingSource(
                    channel = channel,
                    webViewFetchBridge = webViewFetchBridge,
                    eksiParser = eksiParser,
                    onTopicsLoaded = { cacheKnownTopics(it) }
                )
            }
        ).flow
    }

    private fun buildFavoriteCacheKey(item: RankedTopicOrEntryItem): String {
        val entryId = item.entryId?.trim()?.filter { it.isDigit() }.orEmpty()
        if (entryId.isNotBlank()) return "entry:$entryId"
        return "url:${item.url.trim()}"
    }

    fun applyCachedFavoriteMetadata(item: RankedTopicOrEntryItem): RankedTopicOrEntryItem {
        val key = buildFavoriteCacheKey(item)
        val cachedFav = entryFavoriteCountCache[key]
        val cachedAuthor = entryAuthorCache[key]
        val cachedEntryId = entryResolvedIdCache[key]
        val cachedTitle = entryTopicTitleCache[key]

        val resolvedEntryId = (item.entryId ?: cachedEntryId)
            ?.trim()
            ?.filter { it.isDigit() }
            ?.takeIf { it.isNotBlank() }

        val resolvedTitle = cachedTitle?.takeIf { it.isNotBlank() } ?: item.title
        val resolvedUrl = if (resolvedEntryId != null) {
            "https://eksisozluk.com/entry/$resolvedEntryId"
        } else {
            item.url
        }

        if (item.favoriteCount > 0) {
            entryFavoriteCountCache[key] = item.favoriteCount
            if (!item.author.isNullOrBlank()) {
                entryAuthorCache[key] = item.author
            }
            if (resolvedEntryId != null) {
                entryResolvedIdCache[key] = resolvedEntryId
                entryFavoriteCountCache["entry:$resolvedEntryId"] = item.favoriteCount
            }
            if (resolvedTitle.isNotBlank()) {
                entryTopicTitleCache[key] = resolvedTitle
            }
            return item.copy(
                id = resolvedEntryId ?: item.id,
                title = resolvedTitle,
                url = resolvedUrl,
                badgeText = "♥ ${item.favoriteCount}",
                entryId = resolvedEntryId ?: item.entryId,
                isDirectEntry = item.isDirectEntry || resolvedEntryId != null
            )
        }

        if (cachedFav != null) {
            return item.copy(
                id = resolvedEntryId ?: item.id,
                title = resolvedTitle,
                url = resolvedUrl,
                favoriteCount = cachedFav,
                badgeText = "♥ $cachedFav",
                author = item.author ?: cachedAuthor,
                entryId = resolvedEntryId ?: item.entryId,
                isDirectEntry = item.isDirectEntry || resolvedEntryId != null
            )
        }
        return item
    }

    /**
     * Tekil bir DEBE veya Dönemsel Enler öğesinin detay sayfasından:
     * - `data-favorite-count` (veya `.favorite-count`) beğeni sayısını,
     * - `entryId` gerçek kimliğini,
     * - `#topic h1#title` / `data-title` gerçek başlık adını
     * çeker, hafızaya (`entryFavoriteCountCache`, `entryTopicTitleCache`) alır ve güncellenmiş öğeyi döndürür.
     */
    suspend fun fetchAndCacheEntryFavoriteCount(
        item: RankedTopicOrEntryItem
    ): RankedTopicOrEntryItem = withContext(Dispatchers.IO) {
        val alreadyCached = applyCachedFavoriteMetadata(item)
        if (alreadyCached.favoriteCount > 0 && !alreadyCached.entryId.isNullOrBlank()) {
            return@withContext alreadyCached
        }

        val key = buildFavoriteCacheKey(item)
        val baseDomain = webViewFetchBridge.getActiveBaseDomain().ifBlank {
            WebViewCookieJar.DEFAULT_BASE_URL
        }.trimEnd('/')

        try {
            val targetFetchUrl = if (!item.entryId.isNullOrBlank()) {
                "$baseDomain/entry/${item.entryId.trim().filter { it.isDigit() }}"
            } else {
                item.url
            }
            val html = webViewFetchBridge.fetchHtml(
                rawUrl = targetFetchUrl,
                isAjax = false
            )
            val metadata = withContext(Dispatchers.Default) {
                eksiParser.parseEntryDetailMetadata(
                    html = html,
                    targetEntryId = item.entryId
                )
            }
            if (metadata != null) {
                val favCount = metadata.favoriteCount.coerceAtLeast(0)
                val resolvedEntryId = metadata.entryId
                    .trim()
                    .filter { it.isDigit() }
                    .ifBlank { item.entryId?.trim()?.filter { it.isDigit() }.orEmpty() }

                val resolvedTitle = metadata.topicTitle?.trim()?.takeIf { it.isNotBlank() } ?: item.title
                val resolvedUrl = if (resolvedEntryId.isNotBlank()) {
                    "$baseDomain/entry/$resolvedEntryId"
                } else {
                    item.url
                }

                entryFavoriteCountCache[key] = favCount
                if (!metadata.author.isNullOrBlank()) {
                    entryAuthorCache[key] = metadata.author
                }
                if (resolvedTitle.isNotBlank()) {
                    entryTopicTitleCache[key] = resolvedTitle
                }
                if (resolvedEntryId.isNotBlank()) {
                    val entryKey = "entry:$resolvedEntryId"
                    entryResolvedIdCache[key] = resolvedEntryId
                    entryResolvedIdCache[entryKey] = resolvedEntryId
                    entryFavoriteCountCache[entryKey] = favCount
                    if (!metadata.author.isNullOrBlank()) {
                        entryAuthorCache[entryKey] = metadata.author
                    }
                    if (resolvedTitle.isNotBlank()) {
                        entryTopicTitleCache[entryKey] = resolvedTitle
                    }
                }
                return@withContext item.copy(
                    id = resolvedEntryId.ifBlank { item.id },
                    title = resolvedTitle,
                    url = resolvedUrl,
                    favoriteCount = favCount,
                    badgeText = "♥ $favCount",
                    author = item.author ?: metadata.author,
                    entryId = resolvedEntryId.takeIf { it.isNotBlank() },
                    isDirectEntry = true
                )
            }
        } catch (_: Throwable) {
            // Ağ hatası durumunda mevcut öğeyi koru
        }
        item
    }

    /**
     * 3a. GELİŞMİŞ DEBE:
     * Sadece `https://eksisozluk.com/debe` (ve `/basliklar/debe`) gerçek listesini çeker.
     */
    suspend fun fetchDebeItems(): Result<List<RankedTopicOrEntryItem>> = withContext(Dispatchers.IO) {
        try {
            val baseDomain = webViewFetchBridge.getActiveBaseDomain().ifBlank {
                WebViewCookieJar.DEFAULT_BASE_URL
            }.trimEnd('/')

            // Önce hafif AJAX ucu (/basliklar/debe) denenir; boş dönerse tam sayfa (/debe) yedeği kullanılır.
            val candidates = listOf(
                "$baseDomain/basliklar/debe" to true,
                "$baseDomain/debe" to false
            )
            var lastError: Throwable? = null
            for ((url, isAjax) in candidates) {
                val html = try {
                    webViewFetchBridge.fetchHtml(rawUrl = url, isAjax = isAjax)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    lastError = e
                    ""
                }
                if (html.isBlank()) continue
                val parsed = withContext(Dispatchers.Default) {
                    eksiParser.parseDebeEntriesList(html)
                }
                if (parsed.isNotEmpty()) {
                    // Resmî DEBE sırası korunur (beğeni sayısına göre yeniden sıralanmaz).
                    return@withContext Result.success(parsed.map { applyCachedFavoriteMetadata(it) })
                }
            }
            lastError?.let { return@withContext Result.failure(it) }
            Result.success(emptyList())
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    /**
     * 3b. DÖNEMSEL ENLER (Önceki Gün / Önceki Hafta / Önceki Ay):
     */
    suspend fun fetchPeriodicBestItems(
        period: PeriodicTimeRange,
        rankingTab: PeriodicRankingTab
    ): Result<List<RankedTopicOrEntryItem>> = withContext(Dispatchers.IO) {
        try {
            val baseDomain = webViewFetchBridge.getActiveBaseDomain().ifBlank {
                WebViewCookieJar.DEFAULT_BASE_URL
            }.trimEnd('/')

            val isEntriesMode = (rankingTab == PeriodicRankingTab.TOP_ENTRIES)

            if (isEntriesMode && period == PeriodicTimeRange.YESTERDAY) {
                val yesterdayEntries = compileTopLikedEntriesFallback(
                    baseDomain = baseDomain,
                    period = period
                )
                return@withContext Result.success(yesterdayEntries)
            }

            val statsPath = if (isEntriesMode) period.entriesStatsPath else period.topicsStatsPath
            val statsUrl = "$baseDomain$statsPath"

            val statsHtml = webViewFetchBridge.fetchHtml(rawUrl = statsUrl, isAjax = false)
            val parsedStats = withContext(Dispatchers.Default) {
                eksiParser.parsePeriodicStatsList(
                    html = statsHtml,
                    isEntriesMode = isEntriesMode,
                    period = period
                )
            }
            if (parsedStats.isNotEmpty()) {
                val enriched = if (isEntriesMode) {
                    parsedStats
                        .map { applyCachedFavoriteMetadata(it) }
                        .distinctBy { it.entryId ?: it.url }
                        .distinctBy { it.title.trim().lowercase() }
                } else {
                    parsedStats
                        .distinctBy { it.url }
                        .distinctBy { it.title.trim().lowercase() }
                }
                return@withContext Result.success(enriched)
            }

            if (isEntriesMode) {
                val compiledTopEntries = compileTopLikedEntriesFallback(
                    baseDomain = baseDomain,
                    period = period
                )
                return@withContext Result.success(compiledTopEntries)
            } else {
                val compiledTopTopics = compileTopPopularTopicsFallback(
                    baseDomain = baseDomain,
                    period = period
                )
                return@withContext Result.success(compiledTopTopics)
            }
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    private suspend fun compileTopLikedEntriesFallback(
        baseDomain: String,
        period: PeriodicTimeRange
    ): List<RankedTopicOrEntryItem> = coroutineScope {
        val semaphore = Semaphore(4)
        val collectedByEntryId = ConcurrentHashMap<String, RankedTopicOrEntryItem>()

        val debeDeferred = async(Dispatchers.IO) {
            runCatching {
                val debeHtml = webViewFetchBridge.fetchHtml(
                    rawUrl = "$baseDomain/debe?_=${System.currentTimeMillis()}",
                    isAjax = true
                )
                eksiParser.parseDebeEntriesList(debeHtml).map { applyCachedFavoriteMetadata(it) }
            }.getOrDefault(emptyList())
        }

        val gundemPagesToFetch = when (period) {
            PeriodicTimeRange.YESTERDAY -> listOf(1)
            PeriodicTimeRange.LAST_WEEK -> listOf(1, 2)
            PeriodicTimeRange.LAST_MONTH -> listOf(1, 2, 3)
        }

        val channelsToFetch = when (period) {
            PeriodicTimeRange.YESTERDAY -> emptyList()
            PeriodicTimeRange.LAST_WEEK -> listOf(
                EksiChannel.SIYASET,
                EksiChannel.EKONOMI,
                EksiChannel.SPOR,
                EksiChannel.TEKNOLOJI
            )
            PeriodicTimeRange.LAST_MONTH -> listOf(
                EksiChannel.SINEMA,
                EksiChannel.ILISKILER,
                EksiChannel.BILIM,
                EksiChannel.SAGLIK,
                EksiChannel.TARIH,
                EksiChannel.EDEBIYAT
            )
        }

        val gundemTopicsDeferred = gundemPagesToFetch.map { pageNum ->
            async(Dispatchers.IO) {
                if (pageNum == 1 && _gundemTopics.value.isNotEmpty()) {
                    _gundemTopics.value
                } else {
                    semaphore.withPermit {
                        runCatching {
                            val url = "$baseDomain/basliklar/gundem?p=$pageNum&_=${System.currentTimeMillis()}"
                            val html = webViewFetchBridge.fetchHtml(rawUrl = url, isAjax = true)
                            eksiParser.parseLeftFrameTopics(html = html, isTrackedSection = false)
                        }.getOrDefault(emptyList())
                    }
                }
            }
        }

        val channelTopicsDeferred = channelsToFetch.map { channel ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    runCatching {
                        val url = eksiParser.buildChannelTopicsUrl(
                            baseDomain = baseDomain,
                            channel = channel,
                            page = 1
                        )
                        val html = webViewFetchBridge.fetchHtml(rawUrl = url, isAjax = true)
                        eksiParser.parseChannelTopics(html)
                    }.getOrDefault(emptyList())
                }
            }
        }

        val allCandidateTopics = (gundemTopicsDeferred.awaitAll().flatten() + channelTopicsDeferred.awaitAll().flatten())
            .filter { it.cleanUrl.isNotBlank() && !eksiParser.isDirectSingleEntryUrl(it.cleanUrl) }
            .distinctBy { it.cleanUrl }
            .distinctBy { it.title.trim().lowercase() }
            .sortedByDescending { it.entryCount }
            .take(if (period == PeriodicTimeRange.YESTERDAY) 8 else 14)

        val singleBestEntryPerTopic = allCandidateTopics.map { topic ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    runCatching {
                        val cleanUrl = topic.cleanUrl
                        val dailyNiceUrl = "$cleanUrl?a=dailynice"
                        val dailyHtml = webViewFetchBridge.fetchHtml(rawUrl = dailyNiceUrl, isAjax = false)
                        val parsedDailyPage = eksiParser.parseTopicPage(
                            html = dailyHtml,
                            requestedUrl = dailyNiceUrl,
                            fallbackPage = 1
                        )

                        var recentEntries = parsedDailyPage.entries.filter { entry ->
                            entry.id.isNotBlank() &&
                                entry.id.all { it.isDigit() } &&
                                entry.favoriteCount > 0 &&
                                eksiParser.isRecentEntryDate(entry.date)
                        }
                        var resolvedPageTitle = parsedDailyPage.topicTitle

                        if (recentEntries.isEmpty()) {
                            val popularUrl = "$cleanUrl?a=popular"
                            val popularHtml = webViewFetchBridge.fetchHtml(rawUrl = popularUrl, isAjax = false)
                            val parsedPopularPage = eksiParser.parseTopicPage(
                                html = popularHtml,
                                requestedUrl = popularUrl,
                                fallbackPage = 1
                            )
                            resolvedPageTitle = parsedPopularPage.topicTitle
                            recentEntries = parsedPopularPage.entries.filter { entry ->
                                entry.id.isNotBlank() &&
                                    entry.id.all { it.isDigit() } &&
                                    entry.favoriteCount > 0 &&
                                    eksiParser.isRecentEntryDate(entry.date)
                            }
                        }

                        val bestEntry = recentEntries.maxByOrNull { it.favoriteCount }
                        if (bestEntry != null) {
                            val actualTitle = bestEntry.topicTitle
                                .takeIf { it.isNotBlank() }
                                ?: resolvedPageTitle.takeIf { it.isNotBlank() }
                                ?: topic.title
                            bestEntry.copy(topicTitle = actualTitle)
                        } else {
                            null
                        }
                    }.getOrNull()
                }
            }
        }.awaitAll().filterNotNull()

        for (entry in singleBestEntryPerTopic) {
            val fav = entry.favoriteCount
            val entryUrl = "$baseDomain/entry/${entry.id}"
            val item = RankedTopicOrEntryItem(
                rank = 1,
                id = entry.id,
                title = entry.topicTitle,
                url = entryUrl,
                badgeText = "♥ $fav",
                favoriteCount = fav,
                author = entry.author,
                entryId = entry.id,
                snippet = entry.plainText.take(140),
                isDirectEntry = true
            )
            val cacheKey = "entry:${entry.id}"
            entryFavoriteCountCache[cacheKey] = fav
            entryAuthorCache[cacheKey] = entry.author
            entryResolvedIdCache[cacheKey] = entry.id
            entryTopicTitleCache[cacheKey] = entry.topicTitle
            collectedByEntryId[entry.id] = item
        }

        val debeList = debeDeferred.await()
        val debeSubset = when (period) {
            PeriodicTimeRange.YESTERDAY -> debeList.take(35)
            PeriodicTimeRange.LAST_WEEK -> debeList.take(20)
            PeriodicTimeRange.LAST_MONTH -> debeList.take(15)
        }

        val enrichedDebeItems = debeSubset.map { debeItem ->
            async(Dispatchers.IO) {
                val withCache = applyCachedFavoriteMetadata(debeItem)
                if (withCache.favoriteCount > 0 && !withCache.entryId.isNullOrBlank()) {
                    withCache
                } else {
                    semaphore.withPermit {
                        fetchAndCacheEntryFavoriteCount(withCache)
                    }
                }
            }
        }.awaitAll()

        for (debeItem in enrichedDebeItems) {
            val validEntryId = debeItem.entryId?.trim()?.filter { it.isDigit() }?.takeIf { it.isNotBlank() }
            val uniqueKey = validEntryId ?: debeItem.url
            val existing = collectedByEntryId[uniqueKey]
            if (existing == null || debeItem.favoriteCount > existing.favoriteCount) {
                collectedByEntryId[uniqueKey] = debeItem.copy(
                    id = validEntryId ?: debeItem.id,
                    url = if (validEntryId != null) "$baseDomain/entry/$validEntryId" else debeItem.url,
                    entryId = validEntryId,
                    badgeText = if (debeItem.favoriteCount > 0) "♥ ${debeItem.favoriteCount}" else debeItem.badgeText,
                    isDirectEntry = true
                )
            }
        }

        collectedByEntryId.values
            .sortedWith(
                compareByDescending<RankedTopicOrEntryItem> { it.favoriteCount }
                    .thenBy { it.rank }
            )
            .distinctBy { it.entryId ?: it.url }
            .distinctBy { it.title.trim().lowercase() }
            .take(50)
            .mapIndexed { index, item ->
                val fav = item.favoriteCount
                item.copy(
                    rank = index + 1,
                    badgeText = if (fav > 0) "♥ $fav" else item.badgeText
                )
            }
    }

    private suspend fun compileTopPopularTopicsFallback(
        baseDomain: String,
        period: PeriodicTimeRange
    ): List<RankedTopicOrEntryItem> = coroutineScope {
        val pages = when (period) {
            PeriodicTimeRange.YESTERDAY -> listOf(1, 2)
            PeriodicTimeRange.LAST_WEEK -> listOf(1, 2, 3)
            PeriodicTimeRange.LAST_MONTH -> listOf(1, 2, 3, 4)
        }
        val semaphore = Semaphore(4)
        val topics = pages.map { p ->
            async(Dispatchers.IO) {
                if (p == 1 && _gundemTopics.value.isNotEmpty()) {
                    _gundemTopics.value
                } else {
                    semaphore.withPermit {
                        runCatching {
                            val url = "$baseDomain/basliklar/gundem?p=$p&_=${System.currentTimeMillis()}"
                            val html = webViewFetchBridge.fetchHtml(rawUrl = url, isAjax = true)
                            eksiParser.parseLeftFrameTopics(html = html, isTrackedSection = false)
                        }.getOrDefault(emptyList())
                    }
                }
            }
        }.awaitAll()
            .flatten()
            .filter { it.cleanUrl.isNotBlank() && !eksiParser.isDirectSingleEntryUrl(it.cleanUrl) }
            .distinctBy { it.cleanUrl }
            .distinctBy { it.title.trim().lowercase() }

        cacheKnownTopics(topics)

        topics
            .sortedByDescending { it.entryCount }
            .take(50)
            .mapIndexed { idx, topic ->
                val countLabel = topic.entryCountText.ifBlank {
                    if (topic.entryCount > 0) topic.entryCount.toString() else "Popüler"
                }
                RankedTopicOrEntryItem(
                    rank = idx + 1,
                    id = topic.id,
                    title = topic.title,
                    url = topic.cleanUrl,
                    badgeText = "$countLabel entry",
                    favoriteCount = topic.entryCount,
                    author = null,
                    entryId = null,
                    isDirectEntry = false
                )
            }
    }

    /**
     * Arama sonuçlarını (`/basliklar/ara?SearchForm.Keywords=...&SearchForm.SortOrder=Count&p=N`)
     * [WebViewFetchBridge] ve Paging 3 ile sayfalama hatası olmadan çeker.
     */
    fun getSearchTopicsPager(filter: SearchFilter): Flow<PagingData<TopicItem>> {
        return Pager(
            config = PagingConfig(
                pageSize = 20,
                prefetchDistance = 15,
                initialLoadSize = 20,
                enablePlaceholders = false
            ),
            pagingSourceFactory = {
                SearchTopicsPagingSource(
                    filter = filter,
                    webViewFetchBridge = webViewFetchBridge,
                    eksiParser = eksiParser,
                    onTopicsLoaded = { cacheKnownTopics(it) }
                )
            }
        ).flow
    }

    /**
     * Direct Page State Mimarisi:
     * Başlığın SADECE istenen `page` (`?p=X`) sayfasını çeker ve ayrıştırır.
     *
     * "Bugün" modunda dönen her entry istenen güne aittir. Bugün entry yoksa sonuç boştur; hiçbir
     * durumda sessizce tüm başlığa geçilmez (kullanıcı isterse "Tümünü Göster"e basar).
     */
    suspend fun fetchSingleTopicPage(
        topicUrl: String,
        page: Int,
        filterMode: TopicFilterMode,
        inTopicSearchKeyword: String = "",
        forceRefresh: Boolean = false
    ): Result<TopicPageData> = withContext(Dispatchers.IO) {
        try {
            val safePage = page.coerceAtLeast(1)
            if (!forceRefresh) {
                peekTopicPage(topicUrl, safePage, filterMode, inTopicSearchKeyword)
                    ?.let { return@withContext Result.success(it) }
            }

            suspend fun load(
                baseUrl: String,
                pageToLoad: Int = safePage,
                mode: TopicFilterMode = filterMode
            ): TopicPageData {
                val url = eksiParser.buildTopicPageUrl(
                    baseOrRawUrl = baseUrl,
                    page = pageToLoad,
                    filterMode = mode,
                    searchKeywordInTopic = inTopicSearchKeyword
                )
                val html = webViewFetchBridge.fetchHtml(
                    rawUrl = url,
                    isAjax = false,
                    bypassCache = forceRefresh
                )
                return withContext(Dispatchers.Default) {
                    eksiParser.parseTopicPage(html = html, requestedUrl = url, fallbackPage = pageToLoad)
                        .copy(isFromWaybackArchive = webViewFetchBridge.isUrlServedFromWayback(url))
                }
            }

            val isTodayMode = filterMode == TopicFilterMode.TODAY_POPULAR &&
                !eksiParser.isDirectSingleEntryUrl(topicUrl)
            val isTracked = eksiParser.containsTrackedParam(topicUrl)
            val cleanUrl = eksiParser.stripTrackedParameters(topicUrl)

            var data = load(topicUrl)
            // Olaylar (`?a=tracked`) okunduktan sonra boş döner; aynı modda filtresiz adresi dene.
            if (isTracked && data.entries.isEmpty()) {
                data = load(cleanUrl).copy(usedTrackedFallback = true)
            }
            if (isTodayMode && (!isTracked || data.usedTrackedFallback)) {
                data = restrictToRequestedDay(
                    eksiParser = eksiParser,
                    primary = data,
                    day = if (isTracked) null else eksiParser.extractDayParameter(topicUrl),
                    page = safePage,
                    cleanUrl = cleanUrl,
                    load = { url, pageToLoad, mode -> load(url, pageToLoad, mode) }
                )
            }

            val finalEntries = if (filterMode == TopicFilterMode.LINKS_ONLY) {
                data.entries.filter { it.hasExternalLink }
            } else {
                data.entries
            }.map { it.copy(pageNumber = safePage) }

            for (entry in finalEntries) {
                if (entry.id.isNotBlank() && entry.favoriteCount >= 0) {
                    entryFavoriteCountCache["entry:${entry.id}"] = entry.favoriteCount
                    if (entry.author.isNotBlank()) {
                        entryAuthorCache["entry:${entry.id}"] = entry.author
                    }
                }
            }

            val result = data.copy(
                currentPage = safePage,
                pageCount = data.pageCount.coerceAtLeast(safePage),
                entries = finalEntries
            )
            if (finalEntries.isNotEmpty()) {
                parsedTopicPages.put(
                    parsedPageKey(topicUrl, safePage, filterMode, inTopicSearchKeyword),
                    ParsedTopicPage(result, SystemClock.elapsedRealtime())
                )
            }
            Result.success(result)
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    /**
     * `BkzPreviewBottomSheet` için `(bkz: ...)` veya `*` tıklandığında ilgili başlığın
     * en popüler (`?a=nice`) veya ilk 5 entry'sini [WebViewFetchBridge] üzerinden hızla çeker.
     */
    suspend fun fetchBkzPreview(bkzQuery: String): Result<TopicPageData> = withContext(Dispatchers.IO) {
        try {
            val cleanQuery = bkzQuery.trim()
            val encoded = Uri.encode(cleanQuery)
            val baseDomain = webViewFetchBridge.getActiveBaseDomain()
            val niceUrl = "$baseDomain/?q=$encoded&a=nice"
            val fallbackUrl = "$baseDomain/?q=$encoded"

            val niceHtml = webViewFetchBridge.fetchHtml(rawUrl = niceUrl, isAjax = false)
            val niceParsed = eksiParser.parseTopicPage(
                html = niceHtml,
                requestedUrl = niceUrl,
                fallbackPage = 1
            )

            if (niceParsed.entries.isNotEmpty()) {
                return@withContext Result.success(
                    niceParsed.copy(entries = niceParsed.entries.take(5))
                )
            }

            val firstPageHtml = webViewFetchBridge.fetchHtml(rawUrl = fallbackUrl, isAjax = false)
            val firstPageParsed = eksiParser.parseTopicPage(
                html = firstPageHtml,
                requestedUrl = fallbackUrl,
                fallbackPage = 1
            )
            Result.success(
                firstPageParsed.copy(entries = firstPageParsed.entries.take(5))
            )
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    /**
     * POST yanıtının giriş sayfası olup olmadığını sıkı biçimde kontrol eder. Yanlış pozitif
     * başarılı bir gönderimi hata gibi gösterip tekrar gönderime yol açabileceği için yalnızca
     * giriş adresine yönlenme veya şifre alanı olan giriş formu dikkate alınır.
     */
    private fun isLoginFormResponse(finalUrl: String, html: String): Boolean {
        val path = finalUrl.substringAfter("://", finalUrl).substringAfter('/', "").substringBefore('?').lowercase()
        if (path == "giris" || path.startsWith("giris/") || path.startsWith("account/login")) return true
        if (html.isBlank()) return false
        val lower = html.lowercase()
        val hasPasswordField = lower.contains("name=\"password\"") || lower.contains("type=\"password\"")
        val hasLoginForm = lower.contains("id=\"login-form\"") ||
            lower.contains("action=\"/giris\"") ||
            lower.contains("action=\"/account/login")
        return hasPasswordField && hasLoginForm
    }

    private fun isLoginPage(html: String): Boolean {
        if (html.isBlank()) return false
        val lower = html.lowercase()
        return lower.contains("name=\"username\"") ||
            lower.contains("id=\"login-form\"") ||
            lower.contains("loginform") ||
            (lower.contains("şifre") && lower.contains("giriş"))
    }

    /**
     * Gönderim sonucu bilinmediğinde metnin sayfada görünüp görünmediğini kontrol eder.
     * Metnin ilk kısmı, boşluklar sadeleştirilerek sayfa metninde aranır.
     */
    private suspend fun isTextVisibleOnPage(pageUrl: String, text: String): Boolean {
        val snippet = text.replace(Regex("\\s+"), " ").trim().take(60)
        if (snippet.isBlank()) return false
        return runCatching {
            val lastPageUrl = if (pageUrl.contains("?")) "$pageUrl&p=999" else "$pageUrl?p=999"
            listOf(lastPageUrl, pageUrl).any { url ->
                val html = webViewFetchBridge.fetchHtml(rawUrl = url, isAjax = false, bypassCache = true)
                org.jsoup.Jsoup.parse(html).text().replace(Regex("\\s+"), " ").contains(snippet)
            }
        }.getOrDefault(false)
    }

    private fun extractFormValidationError(html: String): String? {
        if (html.isBlank()) return null
        val markerRegex = Regex(
            """<(?:div|span|ul|li)[^>]*(?:field-validation-error|validation-summary-errors|text-danger)[^>]*>(.*?)</(?:div|span|ul|li)>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        val match = markerRegex.find(html) ?: return null
        return match.groupValues.getOrNull(1)
            ?.replace(Regex("<[^>]+>"), " ")
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
    }

    private fun activeBaseDomainTrimmed(): String =
        webViewFetchBridge.getActiveBaseDomain().ifBlank {
            WebViewCookieJar.DEFAULT_BASE_URL
        }.trimEnd('/')

    /**
     * Aktif oturumdaki kullanıcı adını çeker. Oturum yoksa anlamlı Türkçe hata döndürür.
     */
    suspend fun fetchCurrentUsername(): Result<String> = withContext(Dispatchers.IO) {
        try {
            val baseDomain = activeBaseDomainTrimmed()
            val html = webViewFetchBridge.fetchHtml(
                rawUrl = "$baseDomain/mesaj",
                isAjax = false,
                bypassCache = true
            )
            val username = eksiParser.parseCurrentUsername(html)
            if (username.isNullOrBlank()) {
                Result.failure(
                    IllegalStateException("Oturum bilgisi alinamadi. Lutfen tekrar giris yapin.")
                )
            } else {
                Result.success(username)
            }
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    /**
     * Başlığa yeni entry gönderir. İçerik boşsa, oturum/CSRF token yoksa veya form doğrulama
     * hatası döndüyse anlamlı Türkçe hata mesajıyla [Result.failure] döner.
     */
    suspend fun submitEntry(
        topicUrl: String,
        topicTitle: String,
        @Suppress("UNUSED_PARAMETER") topicId: String,
        content: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            if (content.isBlank()) {
                return@withContext Result.failure(
                    IllegalArgumentException("Entry icerigi bos olamaz.")
                )
            }
            val html = webViewFetchBridge.fetchHtml(
                rawUrl = topicUrl,
                isAjax = false,
                bypassCache = true
            )
            val metadata = eksiParser.parseEntryFormMetadata(html)
                ?: return@withContext Result.failure(
                    IllegalStateException("Oturum bilgisi alinamadi. Lutfen tekrar giris yapin.")
                )
            if (metadata.verificationToken.isBlank()) {
                return@withContext Result.failure(
                    IllegalStateException("Oturum bilgisi alinamadi. Lutfen tekrar giris yapin.")
                )
            }
            val formFields = mapOf(
                "__RequestVerificationToken" to metadata.verificationToken,
                "Title" to metadata.title.ifBlank { topicTitle },
                "Content" to content
            )
            val response = webViewFetchBridge.postForm(
                rawUrl = metadata.actionUrl,
                formFields = formFields,
                refererUrl = topicUrl
            )
            val status = response.statusCode
            val body = response.html
            val validationError = extractFormValidationError(body)
            if (response.deliveryUnknown) {
                // Yanıt alınamadı; tekrar göndermek yerine entry'nin başlıkta olup olmadığına bak.
                return@withContext if (isTextVisibleOnPage(topicUrl, content)) {
                    Result.success(Unit)
                } else {
                    Result.failure(
                        IllegalStateException(
                            "Entry'nin gönderildiği doğrulanamadı. Taslak saklandı; başlığı kontrol edip gerekirse tekrar gönder."
                        )
                    )
                }
            }
            if (status in 200..399 && validationError == null && isLoginFormResponse(response.finalUrl, body)) {
                return@withContext Result.failure(
                    IllegalStateException("Oturum kapanmış görünüyor. Entry gönderilmedi; lütfen tekrar giriş yap.")
                )
            }
            if (status in 200..399 && validationError == null) {
                Result.success(Unit)
            } else {
                Result.failure(
                    IllegalStateException(
                        validationError ?: when (status) {
                            404 -> "Entry gonderilemedi. (HTTP 404) Lutfen oturumunuzu kontrol edin ve dogru baslik adresini kullanin."
                            else -> "Entry gonderilemedi. (HTTP $status)"
                        }
                    )
                )
            }
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    /**
     * Yazar profilini `/biri/{encodedNick}` adresinden çeker.
     */
    suspend fun fetchAuthorProfile(
        nick: String,
        isCurrentUser: Boolean = false,
        forceRefresh: Boolean = false
    ): Result<AuthorProfileData> = withContext(Dispatchers.IO) {
        try {
            val cleanNick = nick.trim()
            if (cleanNick.isBlank()) {
                return@withContext Result.failure(
                    IllegalArgumentException("Yazar adi bos olamaz.")
                )
            }
            val encodedNick = Uri.encode(cleanNick)
            val baseDomain = activeBaseDomainTrimmed()
            val html = webViewFetchBridge.fetchHtml(
                rawUrl = "$baseDomain/biri/$encodedNick",
                isAjax = false,
                bypassCache = forceRefresh
            )
            val profile = eksiParser.parseAuthorProfile(html, cleanNick)
            Result.success(profile)
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    /**
     * Yazar profilindeki sekmelere (son entry'leri, en çok fav, en beğenilen, favoriler) ait
     * entry listesini çeker. İstek AJAX başlığı ve çerez gerektirdiği için düz HTTP yerine
     * [WebViewFetchBridge] üzerinden yapılır.
     *
     * @param nick yazar kullanıcı adı
     * @param tab profil sekmesi (endpoint yolu bu modelden gelir)
     * @param forceRefresh true ise bellek önbelleği atlanır ve yenilenir
     */
    suspend fun fetchAuthorProfileEntries(
        nick: String,
        tab: AuthorEntryTab,
        forceRefresh: Boolean = false
    ): List<EntryItem> = withContext(Dispatchers.IO) {
        val cleanNick = nick.trim()
        if (cleanNick.isBlank()) {
            throw IllegalArgumentException("Yazar adi bos olamaz.")
        }

        val cacheKey = "$cleanNick|${tab.name}"
        if (!forceRefresh) {
            val cached = authorProfileEntriesCache[cacheKey]
            if (cached != null) {
                return@withContext cached
            }
        }

        val baseDomain = activeBaseDomainTrimmed()
        val url = "$baseDomain/${tab.endpointPath}?nick=${Uri.encode(cleanNick)}&p=1&_=${System.currentTimeMillis()}"

        val html = webViewFetchBridge.fetchHtml(
            rawUrl = url,
            isAjax = true
        )

        val entries = withContext(Dispatchers.Default) {
            eksiParser.parseAuthorProfileEntries(html, cleanNick)
        }

        authorProfileEntriesCache[cacheKey] = entries
        entries
    }

    /**
     * Mesajlar sekmesindeki sohbet başlıklarını `/mesaj` adresinden çeker. Giriş sayfasına
     * yönlendirilmişse oturum hatası döndürür.
     */
    suspend fun fetchMessageThreads(
        forceRefresh: Boolean = false
    ): Result<List<MessageThreadItem>> = withContext(Dispatchers.IO) {
        try {
            val baseDomain = activeBaseDomainTrimmed()
            val html = webViewFetchBridge.fetchHtml(
                rawUrl = "$baseDomain/mesaj",
                isAjax = false,
                bypassCache = forceRefresh
            )
            if (isLoginPage(html)) {
                return@withContext Result.failure(
                    IllegalStateException("Mesajlari gormek icin giris yapmalisiniz.")
                )
            }
            Result.success(eksiParser.parseMessageThreads(html))
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    /**
     * Belirli bir mesaj sohbetinin detayını çeker.
     */
    suspend fun fetchMessageThreadDetail(
        threadUrl: String,
        participantNick: String = ""
    ): Result<MessageThreadDetail> = withContext(Dispatchers.IO) {
        try {
            if (threadUrl.isBlank()) {
                return@withContext Result.failure(
                    IllegalArgumentException("Sohbet adresi bos olamaz.")
                )
            }
            val html = webViewFetchBridge.fetchHtml(
                rawUrl = threadUrl,
                isAjax = false,
                bypassCache = true
            )
            Result.success(eksiParser.parseMessageThreadDetail(html, participantNick))
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    /**
     * Bir yazara özel mesaj gönderir. Alıcı/mesaj boşsa, oturum/CSRF token yoksa veya form
     * doğrulama hatası döndüyse anlamlı Türkçe hata mesajıyla [Result.failure] döner.
     */
    suspend fun sendDirectMessage(
        toNick: String,
        message: String,
        replyThreadUrl: String? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            if (toNick.isBlank() || message.isBlank()) {
                return@withContext Result.failure(
                    IllegalArgumentException("Alici ve mesaj bos olamaz.")
                )
            }
            val baseDomain = activeBaseDomainTrimmed()
            val sourceUrl = replyThreadUrl?.takeIf { it.isNotBlank() } ?: "$baseDomain/mesaj"
            val html = webViewFetchBridge.fetchHtml(
                rawUrl = sourceUrl,
                isAjax = false,
                bypassCache = true
            )
            val metadata = eksiParser.parseEntryFormMetadata(html)
                ?: return@withContext Result.failure(
                    IllegalStateException("Oturum bilgisi alinamadi. Lutfen tekrar giris yapin.")
                )
            if (metadata.verificationToken.isBlank()) {
                return@withContext Result.failure(
                    IllegalStateException("Oturum bilgisi alinamadi. Lutfen tekrar giris yapin.")
                )
            }
            val postUrl = metadata.actionUrl.takeIf { it.isNotBlank() } ?: sourceUrl
            val formFields = mapOf(
                "__RequestVerificationToken" to metadata.verificationToken,
                "To" to toNick,
                "Message" to message
            )
            val response = webViewFetchBridge.postForm(
                rawUrl = postUrl,
                formFields = formFields
            )
            val status = response.statusCode
            val body = response.html
            val validationError = extractFormValidationError(body)
            if (response.deliveryUnknown) {
                return@withContext Result.failure(
                    IllegalStateException(
                        "Mesajın gönderildiği doğrulanamadı. Tekrar göndermeden önce mesaj kutunu kontrol et."
                    )
                )
            }
            if (status in 200..399 && validationError == null && isLoginFormResponse(response.finalUrl, body)) {
                return@withContext Result.failure(
                    IllegalStateException("Oturum kapanmış görünüyor. Mesaj gönderilmedi; lütfen tekrar giriş yap.")
                )
            }
            if (status in 200..399 && validationError == null) {
                Result.success(Unit)
            } else {
                Result.failure(
                    IllegalStateException(
                        validationError ?: "Mesaj gonderilemedi. (HTTP $status)"
                    )
                )
            }
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }
}

private const val PARSED_PAGE_CACHE_SIZE = 40
private const val PARSED_PAGE_TTL_MS = 3 * 60_000L

class LeftFramePagingSource(
    private val section: LeftFrameSection,
    private val webViewFetchBridge: WebViewFetchBridge,
    private val eksiParser: EksiParser,
    private val gundemPage1UrlCache: MutableSet<String>,
    private val onTopicsLoaded: (List<TopicItem>, Int) -> Unit = { _, _ -> }
) : PagingSource<Int, TopicItem>() {

    override fun getRefreshKey(state: PagingState<Int, TopicItem>): Int? {
        return state.anchorPosition?.let { anchor ->
            state.closestPageToPosition(anchor)?.prevKey?.plus(1)
                ?: state.closestPageToPosition(anchor)?.nextKey?.minus(1)
        }
    }

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, TopicItem> {
        val page = params.key ?: 1
        return try {
            val baseDomain = webViewFetchBridge.getActiveBaseDomain().ifBlank {
                WebViewCookieJar.DEFAULT_BASE_URL
            }.trimEnd('/')
            val url = if (page == 1) {
                "$baseDomain${section.endpointPath}?_=${System.currentTimeMillis()}"
            } else {
                "$baseDomain${section.endpointPath}?p=$page&_=${System.currentTimeMillis()}"
            }

            val html = webViewFetchBridge.fetchHtml(
                rawUrl = url,
                isAjax = true
            )

            var items = withContext(Dispatchers.Default) {
                eksiParser.parseLeftFrameTopics(
                    html = html,
                    isTrackedSection = (section == LeftFrameSection.OLAYLAR)
                )
            }

            if (items.isEmpty()) {
                val fullPageHtml = webViewFetchBridge.fetchHtml(
                    rawUrl = url,
                    isAjax = false
                )
                items = withContext(Dispatchers.Default) {
                    eksiParser.parseLeftFrameTopics(
                        html = fullPageHtml,
                        isTrackedSection = (section == LeftFrameSection.OLAYLAR)
                    )
                }
            }

            if (section == LeftFrameSection.GUNDEM && page == 1 && items.isNotEmpty()) {
                gundemPage1UrlCache.clear()
                items.forEach { topic ->
                    gundemPage1UrlCache.add(topic.cleanUrl.trim().lowercase())
                }
            }

            if (items.isNotEmpty()) {
                onTopicsLoaded(items, page)
            }

            val canPaginate = (section == LeftFrameSection.GUNDEM || section == LeftFrameSection.BUGUN)
            val nextKey = if (items.isEmpty() || !canPaginate || page >= 15) null else page + 1

            LoadResult.Page(
                data = items,
                prevKey = if (page == 1) null else page - 1,
                nextKey = nextKey
            )
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            LoadResult.Error(e)
        }
    }
}

/**
 * Hızlandırılmış "Bugün" PagingSource:
 * 1. Sayfa önbellekte (`bugunPageCache`) hazırsa (ör. Gündem'den 500ms sonra arka planda
 *    `prefetchBugunTopics()` ile hazırlanmışsa veya sekme değiştirilmişse) 0ms'de ağa çıkmadan döndürür.
 * 2. Önbellekte yoksa [EksiRepository.loadBugunPageProgressive] ile doğrudan "Bugün" kaynağını
 *    yükler; yalnızca boş yanıtta hızlı yedek kaynaklara geçer.
 */
class BugunTopicsPagingSource(
    private val repository: EksiRepository
) : PagingSource<Int, TopicItem>() {

    override fun getRefreshKey(state: PagingState<Int, TopicItem>): Int? {
        return state.anchorPosition?.let { anchor ->
            state.closestPageToPosition(anchor)?.prevKey?.plus(1)
                ?: state.closestPageToPosition(anchor)?.nextKey?.minus(1)
        }
    }

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, TopicItem> {
        val page = params.key ?: 1
        return try {
            // 3. KURAL: Önbellekte hazır "Bugün" sayfası varsa 0 milisaniye bekleme ile anında döndür!
            val cachedEntry = repository.getCachedBugunPage(page)
            val items = if (cachedEntry != null && cachedEntry.items.isNotEmpty()) {
                cachedEntry.items
            } else {
                repository.loadBugunPageProgressive(
                    page = page,
                    forceRefresh = false
                )
            }

            if (items.isEmpty() && page > 1) {
                return LoadResult.Page(data = emptyList(), prevKey = page - 1, nextKey = null)
            }
            if (items.isEmpty()) {
                return LoadResult.Error(
                    IllegalStateException("Bugün başlıkları şu anda yüklenemedi. Tekrar deneyin.")
                )
            }

            val nextKey = if (page >= 15) null else page + 1

            LoadResult.Page(
                data = items,
                prevKey = if (page == 1) null else page - 1,
                nextKey = nextKey
            )
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            LoadResult.Error(e)
        }
    }
}

/**
 * `https://eksisozluk.com/basliklar/kanal/{kanal_slug}?p={page}` rotasından
 * seçili kanalın güncel başlıklarını ve entry sayılarını Paging 3 ile çeken kaynak.
 */
class ChannelTopicsPagingSource(
    private val channel: EksiChannel,
    private val webViewFetchBridge: WebViewFetchBridge,
    private val eksiParser: EksiParser,
    private val onTopicsLoaded: (List<TopicItem>) -> Unit = {}
) : PagingSource<Int, TopicItem>() {

    override fun getRefreshKey(state: PagingState<Int, TopicItem>): Int? {
        return state.anchorPosition?.let { anchor ->
            state.closestPageToPosition(anchor)?.prevKey?.plus(1)
                ?: state.closestPageToPosition(anchor)?.nextKey?.minus(1)
        }
    }

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, TopicItem> {
        val page = params.key ?: 1
        return try {
            val baseDomain = webViewFetchBridge.getActiveBaseDomain().ifBlank {
                WebViewCookieJar.DEFAULT_BASE_URL
            }
            val primaryChannelUrl = eksiParser.buildChannelTopicsUrl(
                baseDomain = baseDomain,
                channel = channel,
                page = page,
                useRawTurkishSlug = false
            )

            val primaryHtml = webViewFetchBridge.fetchHtml(
                rawUrl = primaryChannelUrl,
                isAjax = true
            )

            var items = withContext(Dispatchers.Default) {
                eksiParser.parseChannelTopics(primaryHtml)
            }

            if (items.isEmpty() && channel.rawSlug != channel.slug) {
                val altChannelUrl = eksiParser.buildChannelTopicsUrl(
                    baseDomain = baseDomain,
                    channel = channel,
                    page = page,
                    useRawTurkishSlug = true
                )
                val altHtml = webViewFetchBridge.fetchHtml(
                    rawUrl = altChannelUrl,
                    isAjax = true
                )
                items = withContext(Dispatchers.Default) {
                    eksiParser.parseChannelTopics(altHtml)
                }
            }

            if (items.isEmpty()) {
                val searchFallbackUrl = eksiParser.buildSearchUrl(
                    filter = SearchFilter(keywords = channel.displayName.lowercase()),
                    page = page
                )
                val searchHtml = webViewFetchBridge.fetchHtml(
                    rawUrl = searchFallbackUrl,
                    isAjax = true
                )
                items = withContext(Dispatchers.Default) {
                    eksiParser.parseChannelTopics(searchHtml)
                }
            }

            if (items.isNotEmpty()) {
                onTopicsLoaded(items)
            }

            val nextKey = if (items.isEmpty() || page >= 15) null else page + 1

            LoadResult.Page(
                data = items,
                prevKey = if (page == 1) null else page - 1,
                nextKey = nextKey
            )
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            LoadResult.Error(e)
        }
    }
}

class SearchTopicsPagingSource(
    private val filter: SearchFilter,
    private val webViewFetchBridge: WebViewFetchBridge,
    private val eksiParser: EksiParser,
    private val onTopicsLoaded: (List<TopicItem>) -> Unit = {}
) : PagingSource<Int, TopicItem>() {

    override fun getRefreshKey(state: PagingState<Int, TopicItem>): Int? {
        return state.anchorPosition?.let { anchor ->
            state.closestPageToPosition(anchor)?.prevKey?.plus(1)
                ?: state.closestPageToPosition(anchor)?.nextKey?.minus(1)
        }
    }

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, TopicItem> {
        if (filter.keywords.isBlank()) {
            return LoadResult.Page(emptyList(), prevKey = null, nextKey = null)
        }
        val page = params.key ?: 1
        return try {
            val searchUrl = eksiParser.buildSearchUrl(filter = filter, page = page)

            val html = webViewFetchBridge.fetchHtml(
                rawUrl = searchUrl,
                isAjax = true
            )

            val parsedPage = withContext(Dispatchers.Default) {
                eksiParser.parseSearchResults(
                    html = html,
                    query = filter.keywords,
                    requestedPage = page
                )
            }

            if (parsedPage.topics.isNotEmpty()) {
                onTopicsLoaded(parsedPage.topics)
            }

            val nextKey = if (parsedPage.topics.isEmpty() || page >= parsedPage.pageCount) {
                null
            } else {
                page + 1
            }

            LoadResult.Page(
                data = parsedPage.topics,
                prevKey = if (page == 1) null else page - 1,
                nextKey = nextKey
            )
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            LoadResult.Error(e)
        }
    }
}
