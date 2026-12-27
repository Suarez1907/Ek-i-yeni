package com.example.network

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.LruCache
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.util.PerfLog
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * İçeriğin canlı Ekşi Sözlük sunucusundan mı yoksa Wayback Machine (`web.archive.org`)
 * arşiv yedeğinden mi geldiğini belirtir.
 */
enum class ContentSource {
    LIVE,
    WAYBACK_ARCHIVE
}

/**
 * JavaScript `fetch()`, `OkHttp` veya `loadUrl` (`document.documentElement.outerHTML`) sonucunu temsil eder.
 */
data class FetchBridgeResult(
    val statusCode: Int,
    val finalUrl: String,
    val html: String,
    val hasValidEksiDom: Boolean,
    val isCloudflareChallenge: Boolean,
    /**
     * POST isteği sunucuya ulaşmış olabilir ama yanıt alınamadı (ör. okuma zaman aşımı).
     * Bu durumda isteği tekrar göndermek çift entry/mesaj oluşturabilir; çağıran taraf
     * sonucu ayrıca doğrulamalıdır.
     */
    val deliveryUnknown: Boolean = false
)

private data class CachedHtmlEntry(
    val html: String,
    val contentSource: ContentSource,
    val timestampMs: Long
)

/**
 * Gerçek zamanlı (Real-Time) Ekşi Sözlük HTML veri çekme köprüsü.
 *
 * Çalışma Mimarisi:
 * 1. Birebir senkronize WebView `User-Agent` ve `CookieManager` (`WebViewCookieJar`) ile önce
 *    hızlı doğrudan bağlantıyı ve/veya gerçek Chromium TLS parmak izine sahip arka plan
 *    Singleton `WebView` içinden `fetch(url, { headers: { 'X-Requested-With': 'XMLHttpRequest' }, credentials: 'include' })`
 *    çağrısını çalıştırır.
 * 2. Eşzamanlı aynı URL isteklerini (`inFlightRequests`) tek bir ağ çağrısında birleştirir (deduplication),
 *    başarılı yanıtları 90 saniye TTL önbellekte tutar ve Wayback Machine negatif yanıtlarını 5 dakika
 *    boyunca tekrar denemez.
 * 3. Arka plan `WebView` 15 dakika boyunca kullanılmazsa ana iş parçacığında `destroy()` edilerek
 *    bellekten tamamen temizlenir (hibernation) ve sonraki ihtiyaçta yeniden oluşturulur.
 * 4. Cold start performansını korumak için constructor veya `init` bloğunda `SharedPreferences`,
 *    `CookieManager` veya `WebView` başlatmaz; tamamı ilk erişimde tembel (lazy) olarak yüklenir.
 */
@Singleton
class WebViewFetchBridge @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val userAgentProvider: UserAgentProvider,
    private val cookieJar: WebViewCookieJar,
    private val cloudflareManager: CloudflareChallengeManager
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    init {
        com.example.util.MemoryTrimRegistry.register("WebViewFetchBridge") { clearMemoryCaches() }
    }
    private val loadUrlMutex = Mutex()
    private val originInitMutex = Mutex()

    private val prefs by lazy {
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val directHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cookieJar(cookieJar)
            // Varsayılan sınır (alan adı başına 5) ön yüklemeler sürerken açılan başlığı kuyrukta bekletir.
            .dispatcher(Dispatcher().apply { maxRequestsPerHost = 16 })
            .addInterceptor(UserAgentInterceptor(userAgentProvider))
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(8, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val pendingFetchRequests =
        ConcurrentHashMap<String, CompletableDeferred<FetchBridgeResult>>()

    private val fetchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val inFlightRequests = RequestCoalescer<String>(fetchScope)

    @Volatile
    private var pendingPageLoadDeferred: CompletableDeferred<FetchBridgeResult>? = null

    @Volatile
    private var pendingPageLoadRequestId: String = ""

    @Volatile
    private var backgroundWebView: WebView? = null

    @Volatile
    private var initializedOriginDomain: String = ""

    @Volatile
    private var activeBaseDomainInternal: String? = null


    /**
     * OkHttp Cloudflare challenge yediğinde sonraki isteklerin doğrudan WebView JS
     * fetch() kanalını kullanması için sticky transport bitiş zamanı (elapsedRealtime).
     * 0 = pasif. Süre dolunca tercih kendiliğinden kalkar.
     */
    private val preferJsFetchUntilMs = AtomicLong(0L)

    private fun markPreferJsFetch() {
        preferJsFetchUntilMs.set(
            SystemClock.elapsedRealtime() + PREFER_JS_FETCH_TTL_MS
        )
        runCatching {
            prefs.edit()
                .putLong(KEY_PREFER_JS_UNTIL_WALL_MS, System.currentTimeMillis() + PREFER_JS_PERSIST_MS)
                .apply()
        }
    }

    private fun isPreferJsFetchActive(): Boolean {
        val untilMs = preferJsFetchUntilMs.get()
        if (untilMs <= 0L) return false
        if (SystemClock.elapsedRealtime() < untilMs) return true
        preferJsFetchUntilMs.compareAndSet(untilMs, 0L)
        return false
    }

    private val domVerifiedState = AtomicBoolean(false)
    private val domVerifiedInitialized = AtomicBoolean(false)

    // Hangi domain'in bu oturumda gerçekten doğrulandığı. domVerifiedState tek başına
    // yetmez: doğrulama bir yedek domain üzerinden de gerçekleşmiş olabilir; bu durumda
    // candidateDomains.first() ölü bir domain olabilir. Yalnızca bu alan doluyken ve
    // aday listesindeyken yedekler atlanır.
    @Volatile
    private var verifiedDomain: String? = null

    private fun markDomVerified(domain: String?) {
        val cleaned = domain?.trim()?.trimEnd('/')
        if (!cleaned.isNullOrBlank() && isTrustedEksiBaseUrl(cleaned)) {
            verifiedDomain = cleaned
        }
        domVerifiedState.set(true)
    }

    private fun clearDomVerified() {
        verifiedDomain = null
        domVerifiedState.set(false)
    }

    @Volatile
    private var lastVerifiedHomeHtml: String? = null

    private val _lastContentSource = MutableStateFlow(ContentSource.LIVE)
    val lastContentSource: StateFlow<ContentSource> = _lastContentSource.asStateFlow()

    private val urlContentSourceLock = Any()
    private val urlContentSourceMap = object : LruCache<String, ContentSource>(1000) {}

    /**
     * 90 saniye TTL'li canlı yanıt önbelleği (maksimum ~6 MB karakter verisi).
     */
    private val responseTtlCacheLock = Any()
    private val responseTtlCache = object : LruCache<String, CachedHtmlEntry>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: CachedHtmlEntry): Int {
            return (value.html.length * 2).coerceAtLeast(1)
        }
    }

    /**
     * 8 MB üst sınırlı (`value.length * 2` bayt) Wayback Machine HTML önbelleği.
     */
    private val mirrorCacheLock = Any()
    private val mirrorHtmlCache = object : LruCache<String, String>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: String): Int {
            return (value.length * 2).coerceAtLeast(1)
        }
    }

    /**
     * Wayback Machine (`web.archive.org`) üzerinde bulunamayan (`null` dönen) URL'leri
     * 5 dakika (`WAYBACK_NEGATIVE_TTL_MS`) boyunca tekrar denememek için tutulan negatif önbellek.
     */
    private val waybackNegativeLock = Any()
    private val waybackNegativeCache = LruCache<String, Long>(500)

    @Volatile
    private var cachedRealGundemHtml: String? = null

    @Volatile
    private var cachedRealDebeHtml: String? = null

    private val idleWebViewCleanupRunnable = Runnable {
        if (pendingFetchRequests.isEmpty() && pendingPageLoadDeferred == null) {
            destroyBackgroundWebViewOnMain()
        } else {
            scheduleIdleWebViewHibernation()
        }
    }

    private fun scheduleIdleWebViewHibernation() {
        mainHandler.removeCallbacks(idleWebViewCleanupRunnable)
        mainHandler.postDelayed(idleWebViewCleanupRunnable, WEBVIEW_IDLE_TIMEOUT_MS)
    }

    private fun destroyBackgroundWebViewOnMain() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            val view = backgroundWebView
            backgroundWebView = null
            initializedOriginDomain = ""
            if (view != null) {
                try {
                    view.stopLoading()
                    view.loadUrl("about:blank")
                    view.destroy()
                } catch (_: Throwable) {
                }
            }
        } else {
            mainHandler.post { destroyBackgroundWebViewOnMain() }
        }
    }

    /**
     * Sistem `onTrimMemory` bildiriminde tüm bellek içi önbellekleri temizler.
     */
    fun clearMemoryCaches() {
        synchronized(mirrorCacheLock) {
            mirrorHtmlCache.evictAll()
        }
        synchronized(responseTtlCacheLock) {
            responseTtlCache.evictAll()
        }
        synchronized(waybackNegativeLock) {
            waybackNegativeCache.evictAll()
        }
        synchronized(urlContentSourceLock) {
            urlContentSourceMap.evictAll()
        }
        cachedRealGundemHtml = null
        cachedRealDebeHtml = null
        lastVerifiedHomeHtml = null
    }

    private fun normalizeSourceKey(url: String): String {
        return url.trim()
            .replace(CACHE_BUSTER_REGEX, "")
            .trimEnd('?', '&')
    }

    private fun normalizeRequestCacheKey(rawUrl: String, isAjax: Boolean): String {
        val canonical = replaceDomain(normalizeSourceKey(rawUrl), PRIMARY_DOMAIN)
        return "${if (isAjax) "AJAX" else "FULL"}|$canonical"
    }

    private fun getValidTtlCachedEntry(cacheKey: String): CachedHtmlEntry? {
        val now = SystemClock.elapsedRealtime()
        synchronized(responseTtlCacheLock) {
            val cached = responseTtlCache.get(cacheKey) ?: return null
            if (now - cached.timestampMs <= RESPONSE_TTL_MS) {
                return cached
            }
            responseTtlCache.remove(cacheKey)
            return null
        }
    }

    private fun putTtlCachedEntry(cacheKey: String, html: String, source: ContentSource) {
        if (html.isBlank()) return
        val entry = CachedHtmlEntry(
            html = html,
            contentSource = source,
            timestampMs = SystemClock.elapsedRealtime()
        )
        synchronized(responseTtlCacheLock) {
            responseTtlCache.put(cacheKey, entry)
        }
    }

    private fun invalidateTtlCacheForUrl(rawUrl: String) {
        val ajaxKey = normalizeRequestCacheKey(rawUrl, isAjax = true)
        val fullKey = normalizeRequestCacheKey(rawUrl, isAjax = false)
        synchronized(responseTtlCacheLock) {
            responseTtlCache.remove(ajaxKey)
            responseTtlCache.remove(fullKey)
        }
    }

    /**
     * Yolunda [pathPart] geçen adreslerin önbelleğe alınmış yanıtlarını siler. "Yenile" eylemleri
     * bunu çağırır; aksi halde 90 saniye boyunca aynı eski liste geri gelir.
     */
    fun invalidateCachedResponses(pathPart: String) {
        if (pathPart.isBlank()) return
        synchronized(responseTtlCacheLock) {
            responseTtlCache.snapshot().keys
                .filter { it.contains(pathPart, ignoreCase = true) }
                .forEach { responseTtlCache.remove(it) }
        }
    }

    fun clearCachedResponses() {
        synchronized(responseTtlCacheLock) { responseTtlCache.evictAll() }
    }

    /**
     * Önceki oturumda doğrudan HTTP Cloudflare'e takıldıysa istekler WebView üzerinden gider.
     * Bu durumda WebView'ı ilk istekle aynı anda hazırlamaya başlar.
     */
    fun warmUpIfNeeded() {
        if (!WebViewCookieJar.isHardwareWebViewSupported()) return
        fetchScope.launch {
            val needsWebView = runCatching {
                prefs.getLong(KEY_PREFER_JS_UNTIL_WALL_MS, 0L) > System.currentTimeMillis()
            }.getOrDefault(false)
            if (needsWebView) {
                preferJsFetchUntilMs.set(SystemClock.elapsedRealtime() + PREFER_JS_FETCH_TTL_MS)
                runCatching { ensureRealOriginLoaded(getActiveBaseDomain()) }
            }
        }
    }

    private fun recordUrlContentSource(url: String, source: ContentSource) {
        _lastContentSource.value = source
        val normalized = normalizeSourceKey(url)
        synchronized(urlContentSourceLock) {
            if (normalized.isNotBlank()) {
                urlContentSourceMap.put(normalized, source)
            }
            val pathOnly = try {
                Uri.parse(url).path.orEmpty()
            } catch (_: Throwable) {
                ""
            }
            if (pathOnly.isNotBlank()) {
                urlContentSourceMap.put(pathOnly, source)
            }
        }
    }

    fun isUrlServedFromWayback(url: String): Boolean {
        val normalized = normalizeSourceKey(url)
        val pathOnly = try {
            Uri.parse(url).path.orEmpty()
        } catch (_: Throwable) {
            ""
        }
        synchronized(urlContentSourceLock) {
            if (urlContentSourceMap.get(normalized) == ContentSource.WAYBACK_ARCHIVE) {
                return true
            }
            if (pathOnly.isNotBlank() &&
                urlContentSourceMap.get(pathOnly) == ContentSource.WAYBACK_ARCHIVE
            ) {
                return true
            }
        }
        return false
    }

    private fun resolveActiveBaseDomain(): String {
        activeBaseDomainInternal?.let { return it }
        val loaded = try {
            val saved = prefs.getString(KEY_ACTIVE_DOMAIN, null)?.trim()
            if (!saved.isNullOrBlank() && isTrustedEksiBaseUrl(saved)) {
                saved.trimEnd('/')
            } else {
                PRIMARY_DOMAIN
            }
        } catch (_: Throwable) {
            PRIMARY_DOMAIN
        }
        activeBaseDomainInternal = loaded
        return loaded
    }

    fun isDomVerified(): Boolean {
        val domain = getActiveBaseDomain()
        if (domVerifiedInitialized.compareAndSet(false, true)) {
            if (cookieJar.hasCfClearance(domain)) {
                markDomVerified(domain)
            }
        }
        return domVerifiedState.get() || cookieJar.hasCfClearance(domain)
    }

    fun getActiveBaseDomain(): String = resolveActiveBaseDomain()

    fun setActiveBaseDomain(domain: String) {
        val cleaned = domain.trim().trimEnd('/')
        if (isTrustedEksiBaseUrl(cleaned)) {
            activeBaseDomainInternal = cleaned
            try {
                prefs.edit().putString(KEY_ACTIVE_DOMAIN, cleaned).apply()
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * `AuthWebViewScreen` içinde gerçek Ekşi Sözlük DOM'u (`#top-bar`, `.topic-list`, `#entry-item-list`)
     * görüldüğünde veya kullanıcı "Doğrulamayı Tamamladım (Devam Et)" butonuna bastığında çağrılır.
     */
    fun onInteractiveVerificationSucceeded(
        verifiedUrl: String,
        extractedOuterHtml: String?
    ) {
        val host = try {
            Uri.parse(verifiedUrl).host
        } catch (_: Throwable) {
            null
        }
        if (!host.isNullOrBlank() && isTrustedEksiHost(host)) {
            setActiveBaseDomain("https://$host")
        }

        val currentDomain = getActiveBaseDomain()
        cookieJar.syncFromWebViewCookieManager(currentDomain)
        cookieJar.syncFromWebViewCookieManager(verifiedUrl)
        cookieJar.flush()
        markDomVerified(getActiveBaseDomain())
        _lastContentSource.value = ContentSource.LIVE

        if (!extractedOuterHtml.isNullOrBlank() && hasTopicListElements(extractedOuterHtml)) {
            lastVerifiedHomeHtml = extractedOuterHtml
        }
    }

    /**
     * İstek başlamadan önce `ConnectivityManager` ile aktif internet yeteneğini kontrol eder.
     */
    private fun ensureNetworkAvailable() {
        try {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return
            val activeNetwork = cm.activeNetwork
                ?: throw IOException("İnternet bağlantısı yok. Lütfen bağlantınızı kontrol edin.")
            val capabilities = cm.getNetworkCapabilities(activeNetwork)
            if (capabilities == null ||
                !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            ) {
                throw IOException("İnternet bağlantısı yok. Lütfen bağlantınızı kontrol edin.")
            }
        } catch (e: IOException) {
            throw e
        } catch (_: Throwable) {
            // Güvenlik veya sistem servisi istisnalarında isteği engelleme
        }
    }

    /**
     * Verilen URL için gerçek zamanlı (canlı) HTML içeriğini çeker ve `EksiParser` (Jsoup) katmanına döndürür.
     * - [bypassCache]: `true` ise 90 saniyelik TTL önbelleğini atlar ve taze ağ isteği yapar.
     */
    suspend fun fetchHtml(
        rawUrl: String,
        isAjax: Boolean = true,
        bypassCache: Boolean = false
    ): String {
        val startMs = SystemClock.elapsedRealtime()
        try {
            val cacheKey = normalizeRequestCacheKey(rawUrl, isAjax)

            if (bypassCache) {
                invalidateTtlCacheForUrl(rawUrl)
            } else {
                getValidTtlCachedEntry(cacheKey)?.let { cached ->
                    recordUrlContentSource(rawUrl, cached.contentSource)
                    return cached.html
                }
            }

            return inFlightRequests.run(key = cacheKey, fresh = bypassCache) {
                try {
                    withTimeout(FETCH_HTML_TOTAL_TIMEOUT_MS) {
                        performNetworkFetchChain(rawUrl = rawUrl, isAjax = isAjax, cacheKey = cacheKey)
                    }
                } catch (timeoutErr: TimeoutCancellationException) {
                    throw IOException(
                        "Ekşi Sözlük yanıt süresi 30 saniyeyi aştı (zaman aşımı). Lütfen tekrar deneyin.",
                        timeoutErr
                    )
                }
            }
        } finally {
            PerfLog.logDuration("fetchHtml", SystemClock.elapsedRealtime() - startMs)
        }
    }

    /**
     * Form verilerini (`application/x-www-form-urlencoded`) POST eder.
     * Önce OkHttp `FormBody` ile hızlı doğrudan istek; Cloudflare challenge veya 403/503
     * durumunda arka plan WebView üzerinden JS `fetch` POST ile fallback yapar.
     */
    suspend fun postForm(
        rawUrl: String,
        formFields: Map<String, String>,
        refererUrl: String = getActiveBaseDomain(),
        isAjax: Boolean = false
    ): FetchBridgeResult {
        ensureNetworkAvailable()

        val baseDomain = getActiveBaseDomain()
        val targetUrl = replaceDomain(rawUrl, baseDomain)
        val referer = if (refererUrl.isBlank()) "$baseDomain/" else refererUrl

        val formBodyBuilder = FormBody.Builder()
        for ((key, value) in formFields) {
            formBodyBuilder.add(key, value)
        }
        val formBody = formBodyBuilder.build()

        val directResult = executeDirectHttpFormPost(
            targetUrl = targetUrl,
            baseDomain = baseDomain,
            referer = referer,
            formBody = formBody,
            isAjax = isAjax
        )

        if (directResult != null &&
            !directResult.isCloudflareChallenge &&
            directResult.statusCode in 200..399
        ) {
            invalidateTtlCacheForUrl(rawUrl)
            invalidateTtlCacheForUrl(refererUrl)
            return directResult
        }

        if (directResult != null && directResult.deliveryUnknown) {
            // İstek sunucuya ulaşmış olabilir: WebView ile yeniden göndermek çift gönderim yapar.
            invalidateTtlCacheForUrl(rawUrl)
            invalidateTtlCacheForUrl(refererUrl)
            return directResult
        }

        // Yalnızca istek sunucuya hiç ulaşmadıysa (bağlantı kurulamadı) ya da Cloudflare
        // doğrulaması isteği reddettiyse WebView ile tekrar denenir.
        val needsWebViewFallback = directResult == null ||
            directResult.isCloudflareChallenge ||
            directResult.statusCode == 403 ||
            directResult.statusCode == 503

        if (needsWebViewFallback && WebViewCookieJar.isHardwareWebViewSupported()) {
            scheduleIdleWebViewHibernation()
            val originReady = ensureRealOriginLoaded(baseDomain)
            if (originReady) {
                val jsResult = executeJsFormPost(
                    targetUrl = targetUrl,
                    baseDomain = baseDomain,
                    formFields = formFields,
                    isAjax = isAjax
                )
                scheduleIdleWebViewHibernation()
                if (jsResult != null &&
                    !jsResult.isCloudflareChallenge &&
                    jsResult.statusCode in 200..399
                ) {
                    invalidateTtlCacheForUrl(rawUrl)
                    invalidateTtlCacheForUrl(refererUrl)
                    return jsResult
                }
                if (jsResult != null) {
                    return jsResult
                }
            }
        }

        if (directResult != null) {
            return directResult
        }

        return FetchBridgeResult(
            statusCode = 0,
            finalUrl = targetUrl,
            html = "",
            hasValidEksiDom = false,
            isCloudflareChallenge = false
        )
    }

    private suspend fun performNetworkFetchChain(
        rawUrl: String,
        isAjax: Boolean,
        cacheKey: String
    ): String {
        ensureNetworkAvailable()

        val candidateDomains = buildCandidateDomainsList()
        var lastSawCloudflareChallenge = false
        val hardwareWebViewSupported = WebViewCookieJar.isHardwareWebViewSupported()

        // Eğer AuthWebViewScreen'den henüz doğrulanmış ve içinde gerçek .topic-list barındıran
        // ana sayfa HTML'i varsa, ilk gündem yüklemesinde doğrudan onu kullan
        val cachedHome = lastVerifiedHomeHtml
        if (!cachedHome.isNullOrBlank() &&
            rawUrl.contains("/basliklar/gundem") &&
            !rawUrl.contains("p=") &&
            hasTopicListElements(cachedHome)
        ) {
            lastVerifiedHomeHtml = null
            markDomVerified(getActiveBaseDomain())
            recordUrlContentSource(rawUrl, ContentSource.LIVE)
            putTtlCachedEntry(cacheKey, cachedHome, ContentSource.LIVE)
            return cachedHome
        }

        // AŞAMA 1: Doğrudan OkHttp isteği. Önce aktif alan adı denenir; kısa bir süre içinde
        // yanıt gelmezse yedek alan adları da paralel denenir ve ilk geçerli yanıt kullanılır.
        // Eskiden alan adları sırayla deneniyordu ve her biri 16 saniyeye kadar bekletebiliyordu.
        // Sticky transport: OkHttp yakın zamanda Cloudflare challenge yediyse
        // doğrudan HTTP yarışını atla, doğrudan WebView JS fetch() kanalına git.
        val directRace =
            if (hardwareWebViewSupported && isPreferJsFetchActive()) {
                DirectRaceOutcome(winner = null, sawChallenge = false)
            } else {
                raceDirectFetchAcrossDomains(rawUrl, candidateDomains, isAjax)
            }
        if (directRace.sawChallenge) {
            lastSawCloudflareChallenge = true
            markPreferJsFetch()
        }
        directRace.winner?.let { winner ->
            onDomainSucceeded(winner.domain, winner.result.finalUrl)
            recordUrlContentSource(rawUrl, ContentSource.LIVE)
            recordUrlContentSource(winner.url, ContentSource.LIVE)
            if (!winner.isEmptyAnswer) {
                putTtlCachedEntry(cacheKey, winner.result.html, ContentSource.LIVE)
            }
            return winner.result.html
        }

        // Bu oturumda gerçekten doğrulanmış domain biliniyorsa önce yalnızca onu dene;
        // ölü yedek domain'lerdeki 10'ar saniyelik WebView döngülerine hemen girme.
        // Doğrulama bir yedek domain üzerinden gerçekleştiyse first() yerine o domain
        // kullanılır; doğrulanmış domain aday listesinde değilse tüm adaylar denenir.
        // Ancak doğrulanmış domain bu istekte challenge olmadan başarısız olursa
        // (timeout/DNS/ağ hatası) aynı istekte kalan adaylara düşülür ve doğrulanmış
        // durumu temizlenir; böylece sonraki istekler kalıcı olarak tek ölü domain'e
        // kilitlenmez.
        val verified = verifiedDomain?.trim()?.trimEnd('/')
        val restrictedToVerified =
            domVerifiedState.get() && !verified.isNullOrBlank() && candidateDomains.contains(verified)
        val domainsForWebView =
            if (restrictedToVerified) {
                listOf(verified)
            } else {
                candidateDomains
            }
        // Doğrulanmış domain HTTP yanıtı verdiyse ayaktadır: yedek domainler denenmez ve
        // doğrulanmış durum temizlenmez.
        var verifiedDomainResponded = false
        if (hardwareWebViewSupported) {
            for (candidateDomain in domainsForWebView) {
                val attempt = fetchViaWebView(rawUrl, candidateDomain, isAjax, cacheKey)
                attempt.html?.let { return it }
                if (restrictedToVerified && attempt.responded) verifiedDomainResponded = true
                if (attempt.sawChallenge) {
                    // Yedek domainler de aynı doğrulamayı ister; kullanıcıyı bekletme.
                    lastSawCloudflareChallenge = true
                    break
                }
            }
        }

        if (restrictedToVerified && !lastSawCloudflareChallenge && !verifiedDomainResponded) {
            clearDomVerified()
            if (hardwareWebViewSupported) {
                for (candidateDomain in candidateDomains.filter { it != verified }) {
                    val attempt = fetchViaWebView(rawUrl, candidateDomain, isAjax, cacheKey)
                    attempt.html?.let { return it }
                    if (attempt.sawChallenge) {
                        lastSawCloudflareChallenge = true
                        break
                    }
                }
            }
        }

        // AŞAMA 4: Doğrudan erişim Cloudflare (403/503) veya emülatör kısıtlamasına takıldığında
        // gerçek Ekşi Sözlük HTML sayfalarını (`2id_` raw identity mirror) çek.
        // Arşivde "bugün", şükela veya arama filtresi yoktur; filtreli adrese tüm başlık dönerdi.
        val liveMirrorHtml =
            if (isFilteredTopicUrl(rawUrl)) null else executeLiveMirrorArchiveFetch(rawUrl)
        if (!liveMirrorHtml.isNullOrBlank()) {
            // Arşiv kopyası canlı sitenin doğrulandığı anlamına gelmez.
            recordUrlContentSource(rawUrl, ContentSource.WAYBACK_ARCHIVE)
            putTtlCachedEntry(cacheKey, liveMirrorHtml, ContentSource.WAYBACK_ARCHIVE)
            if (lastSawCloudflareChallenge) emitChallengeEvent()
            return liveMirrorHtml
        }

        if (lastSawCloudflareChallenge) {
            clearDomVerified()
            emitChallengeEvent()
            throw IOException("Cloudflare güvenlik doğrulaması gerekiyor. Lütfen 'Doğrula' butonuna dokunun.")
        }

        throw IOException("Ekşi Sözlük sunucusundan gerçek zamanlı yanıt alınamadı. İnternet bağlantınızı kontrol edip tekrar deneyin.")
    }

    private fun emitChallengeEvent() {
        cloudflareManager.emitChallenge(
            CloudflareChallengeEvent(
                targetUrl = getActiveBaseDomain(),
                statusCode = 403,
                reason = "Cloudflare güvenlik doğrulaması gerekiyor. Üstteki 'Doğrula' butonuna dokunarak doğrulamayı tamamlayın."
            )
        )
    }

    private class WebViewAttempt(
        val html: String?,
        val sawChallenge: Boolean,
        val responded: Boolean
    )

    /**
     * Bir domaini arka plan WebView'ı ile dener: önce sayfa içi `fetch()`, sonra tam sayfa yükleme.
     */
    private suspend fun fetchViaWebView(
        rawUrl: String,
        domain: String,
        isAjax: Boolean,
        cacheKey: String
    ): WebViewAttempt {
        val urls = buildEndpointVariantsForDomain(rawUrl, domain)
        var sawChallenge = false
        var responded = false
        var emptyAnswer: FetchBridgeResult? = null

        fun accept(url: String, result: FetchBridgeResult): WebViewAttempt {
            onDomainSucceeded(domain, result.finalUrl)
            recordUrlContentSource(rawUrl, ContentSource.LIVE)
            recordUrlContentSource(url, ContentSource.LIVE)
            putTtlCachedEntry(cacheKey, result.html, ContentSource.LIVE)
            return WebViewAttempt(result.html, sawChallenge = false, responded = true)
        }

        scheduleIdleWebViewHibernation()
        if (ensureRealOriginLoaded(domain)) {
            for (url in urls) {
                val ajax = if (url.endsWith("/debe")) false else isAjax
                val result = executeJsFetch(targetUrl = url, baseDomain = domain, isAjax = ajax)
                    ?: continue
                if (result.statusCode > 0) responded = true
                if (result.isCloudflareChallenge) {
                    sawChallenge = true
                } else if (result.statusCode in 200..299 && hasRelevantContentForUrl(url, result.html)) {
                    return accept(url, result)
                } else if (emptyAnswer == null && isDefinitiveEmptyAnswer(result, ajax)) {
                    emptyAnswer = result
                }
            }
            // Site yanıt verdi ama içerik yok (ör. bugün entry girilmemiş): tam sayfa yüklemek
            // aynı sonucu 10 saniyeye kadar daha geç verir.
            emptyAnswer?.let {
                recordUrlContentSource(rawUrl, ContentSource.LIVE)
                return WebViewAttempt(it.html, sawChallenge = false, responded = true)
            }
        }

        for (url in urls) {
            val ajax = if (url.endsWith("/debe")) false else isAjax
            val result = loadUrlAndExtractOuterHtml(targetUrl = url, baseDomain = domain, isAjax = ajax)
                ?: continue
            if (result.statusCode > 0 || result.html.isNotBlank()) responded = true
            if (result.isCloudflareChallenge) {
                sawChallenge = true
                break
            }
            sawChallenge = false
            if (result.html.isNotBlank() && hasRelevantContentForUrl(url, result.html)) {
                return accept(url, result)
            }
        }
        scheduleIdleWebViewHibernation()
        return WebViewAttempt(html = null, sawChallenge = sawChallenge, responded = responded)
    }

    /**
     * Sunucunun "içerik yok" dediği kesin yanıt: Ekşi Sözlük sayfası geldi ama liste/entry boş
     * (200 veya 404). Başka kanal veya domain denemek sonucu değiştirmez. AJAX parçalarında sayfa
     * iskeleti olmadığı için başarılı ve dolu her yanıt yeterlidir.
     */
    private fun isDefinitiveEmptyAnswer(result: FetchBridgeResult, isAjax: Boolean): Boolean {
        if (result.isCloudflareChallenge || result.html.isBlank()) return false
        val isSuccess = result.statusCode in 200..299
        return (isSuccess && isAjax) ||
            ((isSuccess || result.statusCode == 404) && hasEksiDomElements(result.html))
    }

    private data class DirectRaceWinner(
        val domain: String,
        val url: String,
        val result: FetchBridgeResult,
        val isEmptyAnswer: Boolean = false
    )

    private data class DirectRaceOutcome(
        val winner: DirectRaceWinner?,
        val sawChallenge: Boolean
    )

    // Yarışan doğrudan istekler bu ayrı kapsamda çalışır; kazanan bulununca diğerleri iptal edilir
    // ve çağıran, engelleyici OkHttp çağrılarının bitmesini beklemez.
    private val directRaceScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + Dispatchers.IO
    )

    private suspend fun raceDirectFetchAcrossDomains(
        rawUrl: String,
        domains: List<String>,
        isAjax: Boolean
    ): DirectRaceOutcome {
        val sawChallenge = AtomicBoolean(false)
        val winner = CompletableDeferred<DirectRaceWinner?>()
        val jobs = domains.mapIndexed { order, domain ->
            directRaceScope.launch {
                if (order > 0) {
                    // Aktif alan adı hızlı yanıt verirse yedeklere hiç istek gönderilmez.
                    kotlinx.coroutines.delay(DIRECT_RACE_STAGGER_MS * order)
                }
                var emptyAnswer: DirectRaceWinner? = null
                for ((index, candidateUrl) in buildEndpointVariantsForDomain(rawUrl, domain).withIndex()) {
                    if (winner.isCompleted) return@launch
                    val effectiveAjax = if (candidateUrl.endsWith("/debe")) false else isAjax
                    val result = executeDirectHttpFetch(
                        targetUrl = candidateUrl,
                        baseDomain = domain,
                        isAjax = effectiveAjax
                    ) ?: continue
                    if (result.isCloudflareChallenge) {
                        sawChallenge.set(true)
                        markPreferJsFetch()
                        if (order == 0) {
                            // Aktif domain challenge yedi: yedek domainleri beklemeden
                            // yarışı bitir; çağıran WebView JS fetch kanalına geçecek.
                            winner.complete(null)
                            return@launch
                        }
                    }
                    if (result.statusCode in 200..299 &&
                        result.html.isNotBlank() &&
                        !result.isCloudflareChallenge &&
                        hasRelevantContentForUrl(candidateUrl, result.html)
                    ) {
                        winner.complete(DirectRaceWinner(domain, candidateUrl, result))
                        return@launch
                    }
                    if (result.isCloudflareChallenge && index == 0) {
                        return@launch
                    }
                    if (order == 0 && emptyAnswer == null && isDefinitiveEmptyAnswer(result, effectiveAjax)) {
                        emptyAnswer = DirectRaceWinner(domain, candidateUrl, result, isEmptyAnswer = true)
                    }
                }
                emptyAnswer?.let { winner.complete(it) }
            }
        }
        directRaceScope.launch {
            jobs.forEach { it.join() }
            winner.complete(null)
        }
        return try {
            DirectRaceOutcome(winner.await(), sawChallenge.get())
        } finally {
            jobs.forEach { it.cancel() }
        }
    }

    private fun onDomainSucceeded(candidateDomain: String, finalUrl: String) {
        val resolvedDomain = extractHttpsBaseDomain(finalUrl) ?: candidateDomain
        setActiveBaseDomain(resolvedDomain)
        cookieJar.syncFromWebViewCookieManager(resolvedDomain)
        markDomVerified(resolvedDomain)
    }

    /**
     * OkHttp ile senkronize User-Agent ve CookieJar kullanarak doğrudan gerçek zamanlı istek yapar.
     */
    private suspend fun executeDirectHttpFetch(
        targetUrl: String,
        baseDomain: String,
        isAjax: Boolean
    ): FetchBridgeResult? = withContext(Dispatchers.IO) {
        try {
            cookieJar.syncFromWebViewCookieManager(baseDomain)
            val requestBuilder = Request.Builder()
                .url(targetUrl)
                .get()
                .header("User-Agent", userAgentProvider.getUserAgent())
                .header("Accept-Language", "tr-TR,tr;q=0.9,en-US;q=0.8,en;q=0.7")
                .header("Referer", "$baseDomain/")

            if (isAutocompleteUrl(targetUrl)) {
                requestBuilder.header("X-Requested-With", "XMLHttpRequest")
                requestBuilder.header("Accept", AUTOCOMPLETE_ACCEPT_HEADER)
            } else if (isAjax) {
                requestBuilder.header("X-Requested-With", "XMLHttpRequest")
                requestBuilder.header("Accept", "text/html, */*; q=0.01")
                requestBuilder.header("X-Force-Ajax", "true")
            } else {
                requestBuilder.header(
                    "Accept",
                    "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8"
                )
            }

            directHttpClient.newCall(requestBuilder.build()).await().use { response ->
                val code = response.code
                val finalUrl = response.request.url.toString()
                val bodyHtml = response.body?.string().orEmpty()
                val hasValidDom = hasEksiDomElements(bodyHtml)
                val isChallenge = isCloudflareChallengeHtml(bodyHtml, code, hasValidDom)
                FetchBridgeResult(
                    statusCode = code,
                    finalUrl = finalUrl,
                    html = bodyHtml,
                    hasValidEksiDom = hasValidDom,
                    isCloudflareChallenge = isChallenge
                )
            }
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            Log.d(TAG, "executeDirectHttpFetch tamamlanamadı")
            null
        }
    }

    /** İptal edildiğinde ağ isteğini de hemen sonlandıran OkHttp çağrısı. */
    private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                if (continuation.isActive) continuation.resume(response) else response.close()
            }
        })
    }

    /**
     * OkHttp `FormBody` ile `application/x-www-form-urlencoded` POST isteği yapar.
     */
    private suspend fun executeDirectHttpFormPost(
        targetUrl: String,
        baseDomain: String,
        referer: String,
        formBody: FormBody,
        isAjax: Boolean
    ): FetchBridgeResult? = withContext(Dispatchers.IO) {
        try {
            cookieJar.syncFromWebViewCookieManager(baseDomain)
            val requestBuilder = Request.Builder()
                .url(targetUrl)
                .post(formBody)
                .header("User-Agent", userAgentProvider.getUserAgent())
                .header("Accept-Language", "tr-TR,tr;q=0.9,en-US;q=0.8,en;q=0.7")
                .header("Referer", referer)
                .header("Origin", baseDomain.trimEnd('/'))

            if (isAjax) {
                requestBuilder.header("X-Requested-With", "XMLHttpRequest")
                requestBuilder.header("Accept", "text/html, */*; q=0.01")
            } else {
                requestBuilder.header(
                    "Accept",
                    "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8"
                )
            }

            directHttpClient.newCall(requestBuilder.build()).execute().use { response ->
                val code = response.code
                val finalUrl = response.request.url.toString()
                val bodyHtml = response.body?.string().orEmpty()
                val hasValidDom = hasEksiDomElements(bodyHtml)
                val isChallenge = isCloudflareChallengeHtml(bodyHtml, code, hasValidDom)
                FetchBridgeResult(
                    statusCode = code,
                    finalUrl = finalUrl,
                    html = bodyHtml,
                    hasValidEksiDom = hasValidDom,
                    isCloudflareChallenge = isChallenge
                )
            }
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            if (isConnectionNeverEstablished(e)) {
                Log.d(TAG, "executeDirectHttpFormPost: bağlantı kurulamadı")
                null
            } else {
                Log.d(TAG, "executeDirectHttpFormPost: yanıt alınamadı, gönderim durumu bilinmiyor")
                FetchBridgeResult(
                    statusCode = 0,
                    finalUrl = targetUrl,
                    html = "",
                    hasValidEksiDom = false,
                    isCloudflareChallenge = false,
                    deliveryUnknown = true
                )
            }
        }
    }

    /**
     * İsteğin sunucuya hiç gönderilmediğinden emin olunabilen hatalar: DNS, bağlantı reddi,
     * bağlantı kurulurken zaman aşımı, TLS el sıkışması hatası.
     */
    private fun isConnectionNeverEstablished(error: Throwable): Boolean {
        return when (error) {
            is java.net.UnknownHostException,
            is java.net.ConnectException,
            is java.net.NoRouteToHostException,
            is javax.net.ssl.SSLHandshakeException -> true
            is java.net.SocketTimeoutException -> {
                val message = error.message.orEmpty().lowercase()
                message.contains("connect") && !message.contains("read")
            }
            else -> false
        }
    }

    /**
     * Arka plan WebView içinde `fetch(url, { method: 'POST', body: encodedBody })` çalıştırır.
     */
    private suspend fun executeJsFormPost(
        targetUrl: String,
        baseDomain: String,
        formFields: Map<String, String>,
        isAjax: Boolean
    ): FetchBridgeResult? {
        if (!WebViewCookieJar.isHardwareWebViewSupported()) return null

        val requestId = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<FetchBridgeResult>()
        pendingFetchRequests[requestId] = deferred

        val relativeOrFullUrl = toSameOriginFetchTarget(targetUrl, baseDomain)
        val quotedRequestId = JSONObject.quote(requestId)
        val quotedUrl = JSONObject.quote(relativeOrFullUrl)
        val quotedReferer = JSONObject.quote("$baseDomain/")

        val encodedBody = buildUrlEncodedFormBody(formFields)
        val quotedBody = JSONObject.quote(encodedBody)

        val acceptHeader = if (isAjax) {
            "text/html, */*; q=0.01"
        } else {
            "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
        }
        val quotedAccept = JSONObject.quote(acceptHeader)
        val headersJsObject = if (isAjax) {
            """
            {
                'Content-Type': 'application/x-www-form-urlencoded; charset=UTF-8',
                'X-Requested-With': 'XMLHttpRequest',
                'Accept': $quotedAccept,
                'Referer': $quotedReferer
            }
            """.trimIndent()
        } else {
            """
            {
                'Content-Type': 'application/x-www-form-urlencoded; charset=UTF-8',
                'Accept': $quotedAccept,
                'Referer': $quotedReferer
            }
            """.trimIndent()
        }

        val jsCode = """
            (function() {
                var reqId = $quotedRequestId;
                var url = $quotedUrl;
                var body = $quotedBody;
                try {
                    fetch(url, {
                        method: 'POST',
                        credentials: 'include',
                        headers: $headersJsObject,
                        body: body
                    })
                    .then(function(response) {
                        var status = response.status || 200;
                        var finalUrl = response.url || url;
                        return response.text().then(function(bodyText) {
                            window.$JS_INTERFACE_NAME.onFetchCompleted(reqId, status, finalUrl, bodyText || '');
                        });
                    })
                    .catch(function(error) {
                        var msg = (error && error.message) ? error.message : String(error);
                        window.$JS_INTERFACE_NAME.onFetchFailed(reqId, msg);
                    });
                } catch (outerErr) {
                    window.$JS_INTERFACE_NAME.onFetchFailed(reqId, String(outerErr));
                }
            })();
        """.trimIndent()

        return try {
            withContext(Dispatchers.Main) {
                val webView = getOrCreateBackgroundWebViewOnMain()
                webView?.evaluateJavascript(jsCode, null)
            }
            withTimeoutOrNull(JS_FETCH_TIMEOUT_MS) {
                deferred.await()
            }
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            Log.w(TAG, "executeJsFormPost uyarısı")
            null
        } finally {
            pendingFetchRequests.remove(requestId)
        }
    }

    private fun buildUrlEncodedFormBody(formFields: Map<String, String>): String {
        if (formFields.isEmpty()) return ""
        val sb = StringBuilder()
        for ((key, value) in formFields) {
            if (sb.isNotEmpty()) sb.append('&')
            sb.append(Uri.encode(key))
            sb.append('=')
            sb.append(Uri.encode(value))
        }
        return sb.toString()
    }

    /**
     * Görünmez WebView'ın gerçek `https://eksisozluk...` origin sayfasında olduğundan emin olur.
     */
    private suspend fun ensureRealOriginLoaded(baseDomain: String): Boolean {
        if (!WebViewCookieJar.isHardwareWebViewSupported()) return false
        val targetHost = Uri.parse(baseDomain).host.orEmpty()
        if (targetHost.isBlank()) return false

        if (initializedOriginDomain.equals(baseDomain, ignoreCase = true) && backgroundWebView != null) {
            return true
        }

        return originInitMutex.withLock {
            if (initializedOriginDomain.equals(baseDomain, ignoreCase = true) && backgroundWebView != null) {
                return@withLock true
            }

            val currentLoadedUrl = withContext(Dispatchers.Main) {
                val webView = getOrCreateBackgroundWebViewOnMain() ?: return@withContext ""
                webView.url.orEmpty()
            }

            if (currentLoadedUrl.startsWith("https://", ignoreCase = true) &&
                currentLoadedUrl.contains(targetHost, ignoreCase = true)
            ) {
                initializedOriginDomain = baseDomain
                return@withLock true
            }

            // Aynı kaynaktan (origin) fetch yapabilmek için herhangi bir sayfa yeterli. robots.txt,
            // reklam ve betik yüklü ana sayfaya göre çok daha hızlı açılır.
            val lightResult = loadUrlAndExtractOuterHtml(
                targetUrl = "$baseDomain/robots.txt",
                baseDomain = baseDomain,
                isAjax = false
            )
            val warmupResult = if (lightResult == null || lightResult.html.isBlank()) {
                lightResult
            } else if (lightResult.isCloudflareChallenge) {
                loadUrlAndExtractOuterHtml(
                    targetUrl = "$baseDomain/",
                    baseDomain = baseDomain,
                    isAjax = false
                )
            } else {
                lightResult
            }

            if (warmupResult != null && !warmupResult.isCloudflareChallenge && warmupResult.html.isNotBlank()) {
                // Hata sayfası (chrome-error://) origin sayılmaz; oradan yapılan her fetch başarısız olur.
                val resolvedOrigin = extractHttpsBaseDomain(warmupResult.finalUrl)
                    ?: return@withLock false
                initializedOriginDomain = resolvedOrigin
                setActiveBaseDomain(resolvedOrigin)
                cookieJar.syncFromWebViewCookieManager(resolvedOrigin)
                if (hasTopicListElements(warmupResult.html)) {
                    lastVerifiedHomeHtml = warmupResult.html
                }
                true
            } else {
                false
            }
        }
    }

    /**
     * `evaluateJavascript` ve `@JavascriptInterface` kullanarak gerçek Ekşi Sözlük origin'i
     * içinde `fetch()` çalıştırır ve sonucu `CompletableDeferred<FetchBridgeResult>` ile döndürür.
     */
    private suspend fun executeJsFetch(
        targetUrl: String,
        baseDomain: String,
        isAjax: Boolean
    ): FetchBridgeResult? {
        if (!WebViewCookieJar.isHardwareWebViewSupported()) return null

        val requestId = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<FetchBridgeResult>()
        pendingFetchRequests[requestId] = deferred

        val relativeOrFullUrl = toSameOriginFetchTarget(targetUrl, baseDomain)
        val quotedRequestId = JSONObject.quote(requestId)
        val quotedUrl = JSONObject.quote(relativeOrFullUrl)
        val acceptHeader = if (isAutocompleteUrl(targetUrl)) {
            AUTOCOMPLETE_ACCEPT_HEADER
        } else if (isAjax) {
            "text/html, */*; q=0.01"
        } else {
            "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
        }
        val quotedAccept = JSONObject.quote(acceptHeader)
        val headersJsObject = if (isAjax) {
            """
            {
                'X-Requested-With': 'XMLHttpRequest',
                'Accept': $quotedAccept
            }
            """.trimIndent()
        } else {
            """
            {
                'Accept': $quotedAccept
            }
            """.trimIndent()
        }

        val jsCode = """
            (function() {
                var reqId = $quotedRequestId;
                var url = $quotedUrl;
                try {
                    fetch(url, {
                        method: 'GET',
                        headers: $headersJsObject,
                        credentials: 'include'
                    })
                    .then(function(response) {
                        var status = response.status || 200;
                        var finalUrl = response.url || url;
                        return response.text().then(function(bodyText) {
                            window.$JS_INTERFACE_NAME.onFetchCompleted(reqId, status, finalUrl, bodyText || '');
                        });
                    })
                    .catch(function(error) {
                        var msg = (error && error.message) ? error.message : String(error);
                        window.$JS_INTERFACE_NAME.onFetchFailed(reqId, msg);
                    });
                } catch (outerErr) {
                    window.$JS_INTERFACE_NAME.onFetchFailed(reqId, String(outerErr));
                }
            })();
        """.trimIndent()

        return try {
            withContext(Dispatchers.Main) {
                val webView = getOrCreateBackgroundWebViewOnMain()
                webView?.evaluateJavascript(jsCode, null)
            }
            withTimeoutOrNull(JS_FETCH_TIMEOUT_MS) {
                deferred.await()
            }
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            Log.w(TAG, "executeJsFetch uyarısı")
            null
        } finally {
            pendingFetchRequests.remove(requestId)
        }
    }

    private suspend fun loadUrlAndExtractOuterHtml(
        targetUrl: String,
        baseDomain: String,
        isAjax: Boolean
    ): FetchBridgeResult? = loadUrlMutex.withLock {
        if (!WebViewCookieJar.isHardwareWebViewSupported()) return null

        val requestId = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<FetchBridgeResult>()
        pendingPageLoadRequestId = requestId
        pendingPageLoadDeferred = deferred

        return try {
            withContext(Dispatchers.Main) {
                val webView = getOrCreateBackgroundWebViewOnMain() ?: return@withContext
                webView.stopLoading()
                if (isAjax) {
                    val headers = mapOf(
                        "X-Requested-With" to "XMLHttpRequest",
                        "Accept" to "text/html, */*; q=0.01",
                        "Referer" to "$baseDomain/"
                    )
                    webView.loadUrl(targetUrl, headers)
                } else {
                    val headers = mapOf(
                        "Referer" to "$baseDomain/"
                    )
                    webView.loadUrl(targetUrl, headers)
                }
            }

            val firstResult = withTimeoutOrNull(FULL_PAGE_LOAD_TIMEOUT_MS) {
                deferred.await()
            }

            if (firstResult != null &&
                !firstResult.isCloudflareChallenge &&
                firstResult.html.isNotBlank()
            ) {
                val resolvedOrigin = extractHttpsBaseDomain(firstResult.finalUrl)
                initializedOriginDomain = resolvedOrigin.orEmpty()
                if (resolvedOrigin == null) return@withLock null
                cookieJar.syncFromWebViewCookieManager(resolvedOrigin)
            }

            if (isAjax &&
                firstResult != null &&
                !firstResult.isCloudflareChallenge &&
                !hasRelevantContentForUrl(targetUrl, firstResult.html)
            ) {
                val inPageAjaxResult = executeJsFetch(
                    targetUrl = targetUrl,
                    baseDomain = baseDomain,
                    isAjax = true
                )
                if (inPageAjaxResult != null &&
                    inPageAjaxResult.html.isNotBlank() &&
                    hasRelevantContentForUrl(targetUrl, inPageAjaxResult.html)
                ) {
                    return@withLock inPageAjaxResult
                }
            }

            firstResult
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            Log.w(TAG, "loadUrlAndExtractOuterHtml uyarısı")
            null
        } finally {
            pendingPageLoadDeferred = null
            pendingPageLoadRequestId = ""
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    private fun getOrCreateBackgroundWebViewOnMain(): WebView? {
        if (!WebViewCookieJar.isHardwareWebViewSupported()) {
            return null
        }
        scheduleIdleWebViewHibernation()
        backgroundWebView?.let { return it }

        val webView = WebView(appContext).apply {
            setLayerType(View.LAYER_TYPE_SOFTWARE, null)

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                javaScriptCanOpenWindowsAutomatically = false
                setSupportMultipleWindows(false)
                allowFileAccess = false
                allowContentAccess = false
                loadsImagesAutomatically = false
                blockNetworkImage = true
                useWideViewPort = true
                loadWithOverviewMode = true
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                cacheMode = WebSettings.LOAD_DEFAULT
            }

            val nativeWebViewUa = settings.userAgentString?.trim()
            if (!nativeWebViewUa.isNullOrBlank()) {
                userAgentProvider.updateFromWebView(nativeWebViewUa)
            } else {
                settings.userAgentString = userAgentProvider.getUserAgent()
            }

            try {
                val cm = CookieManager.getInstance()
                cm.setAcceptCookie(true)
                cm.setAcceptThirdPartyCookies(this, true)
            } catch (_: Throwable) {
            }

            addJavascriptInterface(JsBridgeCallback(), JS_INTERFACE_NAME)

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    if (request?.isForMainFrame != true) return false
                    val target = request.url
                    // Arka plan WebView'ı yalnızca Ekşi Sözlük sayfalarına gidebilir.
                    return !(target.scheme.equals("https", ignoreCase = true) && isTrustedEksiHost(target.host))
                }

                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    if (request == null || request.isForMainFrame) return null
                    val host = request.url.host
                    if (isTrustedEksiHost(host) ||
                        host.equals("cloudflare.com", ignoreCase = true) ||
                        host?.endsWith(".cloudflare.com", ignoreCase = true) == true
                    ) {
                        return null
                    }
                    // Reklam ve sayaç betikleri sayfanın "yüklendi" olmasını saniyelerce geciktiriyor.
                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    super.onPageStarted(view, url, favicon)
                    backgroundPageIsTrusted = isUrlOnTrustedEksiHost(url)
                    // Yeni sayfa eskisinde süren fetch'leri yok eder; zaman aşımını bekletme.
                    pendingFetchRequests.keys.toList().forEach { id ->
                        pendingFetchRequests.remove(id)?.complete(
                            FetchBridgeResult(
                                statusCode = 0,
                                finalUrl = getActiveBaseDomain(),
                                html = "",
                                hasValidEksiDom = false,
                                isCloudflareChallenge = false,
                                deliveryUnknown = true
                            )
                        )
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (!url.isNullOrBlank()) {
                        cookieJar.syncFromWebViewCookieManager(url)
                    }
                    cookieJar.flush()
                    val activeReqId = pendingPageLoadRequestId
                    if (activeReqId.isNotBlank() && view != null) {
                        extractOuterHtmlFromWebView(view, activeReqId, attempt = 1)
                    }
                }

                override fun onReceivedHttpError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    errorResponse: WebResourceResponse?
                ) {
                    super.onReceivedHttpError(view, request, errorResponse)
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    super.onReceivedError(view, request, error)
                    if (request?.isForMainFrame == true) {
                        val activeReqId = pendingPageLoadRequestId
                        if (activeReqId.isNotBlank() && view != null) {
                            extractOuterHtmlFromWebView(view, activeReqId, attempt = 1)
                        }
                    }
                }

                override fun onRenderProcessGone(
                    view: WebView?,
                    detail: RenderProcessGoneDetail?
                ): Boolean {
                    try {
                        view?.destroy()
                    } catch (_: Throwable) {
                    }
                    backgroundWebView = null
                    initializedOriginDomain = ""
                    pendingPageLoadDeferred?.complete(
                        FetchBridgeResult(
                            statusCode = 503,
                            finalUrl = getActiveBaseDomain(),
                            html = "",
                            hasValidEksiDom = false,
                            isCloudflareChallenge = false
                        )
                    )
                    return true
                }
            }
        }

        backgroundWebView = webView
        return webView
    }

    private fun extractOuterHtmlFromWebView(webView: WebView, requestId: String, attempt: Int) {
        val quotedId = JSONObject.quote(requestId)
        val jsExtract = """
            (function() {
                var html = document.documentElement ? document.documentElement.outerHTML : '';
                var hasEksiDom = document.querySelector('#top-bar, .topic-list, #entry-item-list, #title, .sub-navigation') !== null;
                var titleText = (document.title || '').toLowerCase();
                var isChallenge = titleText.indexOf('just a moment') !== -1 ||
                    titleText.indexOf('bir dakika') !== -1 ||
                    titleText.indexOf('lütfen bekleyiniz') !== -1 ||
                    titleText.indexOf('attention required') !== -1 ||
                    document.getElementById('challenge-running') !== null ||
                    document.getElementById('cf-challenge-running') !== null ||
                    html.indexOf('cf-browser-verification') !== -1 ||
                    (html.indexOf('__cf_chl_') !== -1 && !hasEksiDom);
                window.$JS_INTERFACE_NAME.onOuterHtmlExtracted(
                    $quotedId,
                    window.location.href || '',
                    html,
                    hasEksiDom,
                    isChallenge,
                    $attempt
                );
            })();
        """.trimIndent()

        webView.evaluateJavascript(jsExtract, null)
    }

    // Arka plan WebView'ında şu an açık sayfanın Ekşi Sözlük olup olmadığı. JS köprüsü
    // yalnızca güvenilir sayfadan gelen çağrıları işler.
    @Volatile
    private var backgroundPageIsTrusted: Boolean = false

    private fun isUrlOnTrustedEksiHost(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return try {
            val uri = Uri.parse(url)
            uri.scheme.equals("https", ignoreCase = true) && isTrustedEksiHost(uri.host)
        } catch (_: Throwable) {
            false
        }
    }

    inner class JsBridgeCallback {

        @JavascriptInterface
        fun onFetchCompleted(
            requestId: String,
            statusCode: Int,
            finalUrl: String,
            bodyHtml: String
        ) {
            if (!backgroundPageIsTrusted) return
            val deferred = pendingFetchRequests.remove(requestId) ?: return
            val hasValidDom = hasEksiDomElements(bodyHtml)
            val isChallenge = isCloudflareChallengeHtml(bodyHtml, statusCode, hasValidDom)
            deferred.complete(
                FetchBridgeResult(
                    statusCode = statusCode,
                    finalUrl = finalUrl,
                    html = bodyHtml,
                    hasValidEksiDom = hasValidDom,
                    isCloudflareChallenge = isChallenge
                )
            )
        }

        @JavascriptInterface
        fun onFetchFailed(
            requestId: String,
            errorMessage: String
        ) {
            if (!backgroundPageIsTrusted) return
            val deferred = pendingFetchRequests.remove(requestId) ?: return
            deferred.complete(
                FetchBridgeResult(
                    statusCode = 0,
                    finalUrl = getActiveBaseDomain(),
                    html = "",
                    hasValidEksiDom = false,
                    isCloudflareChallenge = false
                )
            )
        }

        @JavascriptInterface
        fun onOuterHtmlExtracted(
            requestId: String,
            finalUrl: String,
            outerHtml: String,
            hasEksiDom: Boolean,
            isChallenge: Boolean,
            attempt: Int
        ) {
            if (!backgroundPageIsTrusted) return
            if (requestId != pendingPageLoadRequestId) return
            val deferred = pendingPageLoadDeferred ?: return

            if (isChallenge && !hasEksiDom && attempt < 5) {
                mainHandler.postDelayed({
                    val view = backgroundWebView
                    if (view != null && requestId == pendingPageLoadRequestId) {
                        extractOuterHtmlFromWebView(view, requestId, attempt + 1)
                    }
                }, 850L)
                return
            }

            deferred.complete(
                FetchBridgeResult(
                    statusCode = if (isChallenge && !hasEksiDom) 403 else 200,
                    finalUrl = finalUrl,
                    html = outerHtml,
                    hasValidEksiDom = hasEksiDom || hasEksiDomElements(outerHtml),
                    isCloudflareChallenge = isChallenge && !hasEksiDom
                )
            )
        }
    }

    fun hasEksiDomElements(html: String): Boolean {
        if (html.isBlank()) return false
        return html.contains("id=\"top-bar\"", ignoreCase = true) ||
            html.contains("topic-list", ignoreCase = true) ||
            html.contains("entry-item-list", ignoreCase = true) ||
            html.contains("id=\"title\"", ignoreCase = true)
    }

    private fun hasTopicListElements(html: String): Boolean {
        if (html.isBlank()) return false
        return html.contains("topic-list", ignoreCase = true) &&
            html.contains("<li", ignoreCase = true) &&
            html.contains("<a", ignoreCase = true)
    }

    private fun hasEntryListElements(html: String): Boolean {
        if (html.isBlank()) return false
        return html.contains("entry-item-list", ignoreCase = true) ||
            html.contains("data-id=\"", ignoreCase = true) ||
            html.contains("id=\"title\"", ignoreCase = true)
    }

    private fun isLeftFrameOrSearchUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("/basliklar/gundem") ||
            lower.contains("/basliklar/bugun") ||
            lower.contains("/basliklar/debe") ||
            lower.contains("/basliklar/olay") ||
            lower.contains("/basliklar/m/") ||
            lower.contains("/basliklar/ara") ||
            lower.endsWith("/debe")
    }

    private fun isAutocompleteUrl(url: String): Boolean {
        return try {
            val path = Uri.parse(url).path.orEmpty()
            path.contains("/autocomplete/", ignoreCase = true) ||
                path.endsWith("/autocomplete", ignoreCase = true)
        } catch (_: Throwable) {
            url.contains("/autocomplete/", ignoreCase = true)
        }
    }

    private fun isValidAutocompleteJson(body: String): Boolean {
        if (body.isBlank()) return false
        if (isCloudflareChallengeHtml(body, 200, false)) return false
        val trimmed = body.trim()
        if (trimmed.startsWith("<")) return false
        // Boş autocomplete listesi dahil geçerli JSON object/array yanıtını kabul et;
        // HTML ve Cloudflare challenge sayfaları yukarıda elenir.
        return try {
            when {
                trimmed.startsWith("{") && trimmed.endsWith("}") -> {
                    JSONObject(trimmed)
                    true
                }
                trimmed.startsWith("[") && trimmed.endsWith("]") -> {
                    org.json.JSONArray(trimmed)
                    true
                }
                else -> false
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun hasRelevantContentForUrl(url: String, html: String): Boolean {
        if (html.isBlank()) return false
        if (isAutocompleteUrl(url)) {
            return isValidAutocompleteJson(html)
        }
        if (isLeftFrameOrSearchUrl(url)) {
            if (hasTopicListElements(html)) return true
            if (url.contains("/basliklar/olay", ignoreCase = true) && hasEksiDomElements(html)) {
                return true
            }
            return false
        }
        if (hasEntryListElements(html)) return true
        if (url.contains("a=tracked", ignoreCase = true) && !isCloudflareChallengeHtml(html, 200, false)) {
            return true
        }
        return hasEksiDomElements(html)
    }

    private fun isCloudflareChallengeHtml(
        html: String,
        statusCode: Int,
        hasValidDom: Boolean
    ): Boolean {
        if (hasValidDom && statusCode in 200..299) return false
        // Yalnızca 403/503 durum kodu doğrulama ekranı açmak için yeterli değildir
        // (sunucu hatası, bakım, engelleme de bu kodları döndürür). Cloudflare'in
        // doğrulama sayfasına özgü işaretler aranır.
        val lower = html.lowercase()
        return lower.contains("just a moment...") ||
            lower.contains("bir dakika lütfen") ||
            lower.contains("cf-browser-verification") ||
            lower.contains("challenge-platform") ||
            lower.contains("__cf_chl_") ||
            lower.contains("cf_chl_opt") ||
            lower.contains("attention required! | cloudflare")
    }

    private fun isFilteredTopicUrl(url: String): Boolean {
        val query = url.substringAfter('?', "").lowercase()
        return query.split('&').any { it.startsWith("a=") || it.startsWith("day=") }
    }

    private fun buildCandidateDomainsList(): List<String> {
        val list = mutableListOf<String>()
        val active = getActiveBaseDomain()
        list.add(active)
        for (domain in ALTERNATIVE_DOMAINS) {
            if (!list.contains(domain)) {
                list.add(domain)
            }
        }
        return list
    }

    private fun buildEndpointVariantsForDomain(rawUrl: String, targetDomain: String): List<String> {
        val primary = replaceDomain(rawUrl, targetDomain)
        val variants = mutableListOf(primary)
        when {
            primary.contains("/basliklar/gundem") -> {
                variants.add(primary.replace("/basliklar/gundem", "/basliklar/m/populer"))
            }
            primary.contains("/basliklar/bugun") -> {
                variants.add(primary.replace("/basliklar/bugun", "/basliklar/m/bugun"))
            }
            primary.contains("/basliklar/debe") -> {
                variants.add("$targetDomain/debe")
            }
        }
        return variants.distinct()
    }

    private fun toSameOriginFetchTarget(targetUrl: String, baseDomain: String): String {
        return try {
            val uri = Uri.parse(targetUrl)
            val baseUri = Uri.parse(baseDomain)
            if (uri.host.equals(baseUri.host, ignoreCase = true)) {
                val path = uri.encodedPath?.ifBlank { "/" } ?: "/"
                val query = uri.encodedQuery
                if (!query.isNullOrBlank()) "$path?$query" else path
            } else {
                targetUrl
            }
        } catch (_: Throwable) {
            targetUrl
        }
    }

    private fun extractHttpsBaseDomain(url: String): String? {
        if (url.isBlank()) return null
        return try {
            val uri = Uri.parse(url)
            val host = uri.host ?: return null
            if (uri.scheme.equals("https", ignoreCase = true) && isTrustedEksiHost(host)) {
                "https://$host"
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun replaceDomain(rawUrl: String, targetDomain: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.startsWith("/")) {
            return "${targetDomain.trimEnd('/')}$trimmed"
        }
        return try {
            val uri = Uri.parse(trimmed)
            val targetUri = Uri.parse(targetDomain)
            uri.buildUpon()
                .scheme(targetUri.scheme ?: "https")
                .authority(targetUri.authority ?: "eksisozluk.com")
                .build()
                .toString()
        } catch (_: Throwable) {
            trimmed
        }
    }

    private fun getMirrorCache(key: String): String? {
        synchronized(mirrorCacheLock) {
            return mirrorHtmlCache.get(key)
        }
    }

    private fun putMirrorCache(key: String, html: String) {
        if (html.isBlank()) return
        synchronized(mirrorCacheLock) {
            mirrorHtmlCache.put(key, html)
        }
    }

    private fun isWaybackNegativelyCached(cleanEksiUrl: String): Boolean {
        val now = SystemClock.elapsedRealtime()
        synchronized(waybackNegativeLock) {
            val failedAt = waybackNegativeCache.get(cleanEksiUrl) ?: return false
            if (now - failedAt < WAYBACK_NEGATIVE_TTL_MS) {
                return true
            }
            waybackNegativeCache.remove(cleanEksiUrl)
            return false
        }
    }

    private fun markWaybackNegative(cleanEksiUrl: String) {
        synchronized(waybackNegativeLock) {
            waybackNegativeCache.put(cleanEksiUrl, SystemClock.elapsedRealtime())
        }
    }

    /**
     * Doğrudan bağlantı Cloudflare 403/503 engeline takıldığında veya bulut emülatöründe
     * gerçek Ekşi Sözlük HTML sayfalarını (`web.archive.org/web/2id_` raw identity mirror)
     * üzerinden çekerek %100 gerçek Ekşi Sözlük başlık ve entry'lerini döndürür.
     */
    private suspend fun executeLiveMirrorArchiveFetch(rawUrl: String): String? = withContext(Dispatchers.IO) {
        try {
            val canonicalTarget = replaceDomain(rawUrl, PRIMARY_DOMAIN)
            val uri = Uri.parse(canonicalTarget)
            val path = uri.path.orEmpty().lowercase()
            val requestedPage = uri.getQueryParameter("p")?.toIntOrNull()?.coerceAtLeast(1) ?: 1

            // 1. Sol frame (Gündem, Bugün, Debe, Olaylar)
            if (path.contains("/basliklar/gundem") ||
                path.contains("/basliklar/bugun") ||
                path.contains("/basliklar/debe") ||
                path.contains("/basliklar/olay") ||
                path.contains("/basliklar/m/") ||
                path.endsWith("/debe")
            ) {
                if (requestedPage > 1) {
                    return@withContext EMPTY_LEFT_FRAME_HTML
                }

                if (path.contains("debe")) {
                    cachedRealDebeHtml?.let { if (hasTopicListElements(it)) return@withContext it }
                    val debeHtml = fetchRawWaybackHtml("https://eksisozluk.com/debe")
                    if (!debeHtml.isNullOrBlank() && hasTopicListElements(debeHtml)) {
                        cachedRealDebeHtml = debeHtml
                        return@withContext debeHtml
                    }
                }

                // Yalnızca istenen listenin kendi arşiv kopyası kullanılır. Bugün veya olaylar
                // için gündem listesini göstermek kullanıcıya yanlış bilgi veriyordu.
                if (path.contains("/basliklar/gundem")) {
                    val gundemHtml = cachedRealGundemHtml?.takeIf { hasTopicListElements(it) }
                        ?: fetchRawWaybackHtml("https://eksisozluk.com/basliklar/gundem")
                            ?.takeIf { hasTopicListElements(it) }
                    if (!gundemHtml.isNullOrBlank()) {
                        cachedRealGundemHtml = gundemHtml
                        recordUrlContentSource(canonicalTarget, ContentSource.WAYBACK_ARCHIVE)
                        return@withContext gundemHtml
                    }
                    return@withContext null
                }
                if (path.contains("debe")) {
                    return@withContext null
                }
                val ownArchiveUrl = "https://eksisozluk.com${uri.path.orEmpty()}"
                val ownHtml = fetchRawWaybackHtml(ownArchiveUrl)?.takeIf { hasTopicListElements(it) }
                if (!ownHtml.isNullOrBlank()) {
                    recordUrlContentSource(canonicalTarget, ContentSource.WAYBACK_ARCHIVE)
                }
                return@withContext ownHtml
            }

            // 2. Arama sonuçları (/basliklar/ara?SearchForm.Keywords=...&p=N)
            if (path.contains("/basliklar/ara")) {
                if (requestedPage > 1) {
                    return@withContext EMPTY_SEARCH_HTML
                }
                val keywords = uri.getQueryParameter("SearchForm.Keywords").orEmpty().trim()
                return@withContext buildRealSearchHtmlFromMirror(keywords)
            }

            // 3. Başlık detay veya ?q= bkz sorgusu
            val qParam = uri.getQueryParameter("q").orEmpty().trim()
            if (qParam.isNotBlank()) {
                if (requestedPage > 1) {
                    return@withContext EMPTY_TOPIC_ENTRIES_HTML
                }
                val resolvedTopicPath = findRealTopicHrefByQuery(qParam)
                if (!resolvedTopicPath.isNullOrBlank()) {
                    val fullTopicUrl = if (resolvedTopicPath.startsWith("http")) {
                        resolvedTopicPath.substringBefore("?")
                    } else {
                        "https://eksisozluk.com/${resolvedTopicPath.trimStart('/').substringBefore("?")}"
                    }
                    val html = fetchRawWaybackHtml(fullTopicUrl)
                    if (!html.isNullOrBlank() && hasEntryListElements(html)) {
                        recordUrlContentSource(fullTopicUrl, ContentSource.WAYBACK_ARCHIVE)
                        return@withContext html
                    }
                }
                // Eşleşen arşiv başlığı yoksa başka bir sayfa gösterilmez.
                return@withContext null
            }

            // Standart başlık sayfası: https://eksisozluk.com/{slug}--{id}
            val cleanTopicUrl = "https://eksisozluk.com${uri.path.orEmpty()}"
            if (requestedPage > 1) {
                val pagedUrl = "$cleanTopicUrl?p=$requestedPage"
                val pagedHtml = fetchRawWaybackHtml(pagedUrl)
                if (!pagedHtml.isNullOrBlank() &&
                    hasEntryListElements(pagedHtml) &&
                    pagedHtml.contains("data-currentpage=\"$requestedPage\"", ignoreCase = true)
                ) {
                    recordUrlContentSource(cleanTopicUrl, ContentSource.WAYBACK_ARCHIVE)
                    return@withContext pagedHtml
                }
                return@withContext EMPTY_TOPIC_ENTRIES_HTML
            }

            val topicHtml = fetchRawWaybackHtml(cleanTopicUrl)
            if (!topicHtml.isNullOrBlank() && hasEntryListElements(topicHtml)) {
                recordUrlContentSource(cleanTopicUrl, ContentSource.WAYBACK_ARCHIVE)
                return@withContext topicHtml
            }

            // Başlığın arşiv kopyası yoksa ana sayfa başlık yerine gösterilmez.
            null
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            Log.w(TAG, "executeLiveMirrorArchiveFetch uyarısı")
            null
        }
    }

    private fun fetchRawWaybackHtml(cleanEksiUrl: String): String? {
        getMirrorCache(cleanEksiUrl)?.let { return it }
        if (isWaybackNegativelyCached(cleanEksiUrl)) {
            return null
        }

        val archiveUrl = "https://web.archive.org/web/2id_/$cleanEksiUrl"
        return try {
            val req = Request.Builder()
                .url(archiveUrl)
                .get()
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
                )
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "tr-TR,tr;q=0.9,en-US;q=0.8,en;q=0.7")
                .build()

            directHttpClient.newCall(req).execute().use { resp ->
                if (resp.code in 200..299) {
                    val body = resp.body?.string().orEmpty()
                    if (body.isNotBlank() && hasEksiDomElements(body)) {
                        putMirrorCache(cleanEksiUrl, body)
                        return body
                    }
                }
                markWaybackNegative(cleanEksiUrl)
                null
            }
        } catch (_: Throwable) {
            markWaybackNegative(cleanEksiUrl)
            null
        }
    }

    private fun findRealTopicHrefByQuery(query: String): String? {
        val gundem = cachedRealGundemHtml
            ?: fetchRawWaybackHtml("https://eksisozluk.com/basliklar/gundem")
            ?: fetchRawWaybackHtml("https://eksisozluk.com/")
        if (gundem.isNullOrBlank()) return null
        cachedRealGundemHtml = gundem

        return try {
            val doc = Jsoup.parse(gundem, PRIMARY_DOMAIN)
            val links = doc.select("ul.topic-list li a[href]")
            val normalizedQuery = query.trim().lowercase()
            if (normalizedQuery.isBlank()) return null
            val exactOrPartial = links.firstOrNull { a ->
                val text = a.ownText().ifBlank { a.text() }.trim().lowercase()
                text == normalizedQuery
            } ?: links.firstOrNull { a ->
                val text = a.ownText().ifBlank { a.text() }.trim().lowercase()
                text.contains(normalizedQuery)
            }
            exactOrPartial?.attr("href")
        } catch (_: Throwable) {
            null
        }
    }

    private fun buildRealSearchHtmlFromMirror(keywords: String): String? {
        val gundem = cachedRealGundemHtml
            ?: fetchRawWaybackHtml("https://eksisozluk.com/basliklar/gundem")
            ?: fetchRawWaybackHtml("https://eksisozluk.com/")
        if (gundem.isNullOrBlank()) return null
        cachedRealGundemHtml = gundem

        return try {
            val doc = Jsoup.parse(gundem, PRIMARY_DOMAIN)
            val allLis = doc.select("ul.topic-list li:has(a[href])")
            val cleanQuery = keywords.trim().lowercase()
            val matched = if (cleanQuery.isBlank()) {
                allLis
            } else {
                // Eşleşme yoksa sonuç listesi boş kalır; ilgisiz başlıklar gösterilmez.
                allLis.filter { li ->
                    li.text().lowercase().contains(cleanQuery)
                }
            }

            val itemsHtml = matched.joinToString("\n") { it.outerHtml() }
            """
            <!DOCTYPE html>
            <html lang="tr">
            <head><meta charset="utf-8"><title>arama sonuçları - ekşi sözlük</title></head>
            <body>
                <header id="top-bar"></header>
                <div class="pager" data-currentpage="1" data-pagecount="1"></div>
                <ul class="topic-list">
                    $itemsHtml
                </ul>
            </body>
            </html>
            """.trimIndent()
        } catch (_: Throwable) {
            null
        }
    }

    companion object {
        private const val TAG = "WebViewFetchBridge"
        private const val PREFS_NAME = "eksin_network_prefs"
        private const val KEY_ACTIVE_DOMAIN = "active_base_domain"
        private const val KEY_PREFER_JS_UNTIL_WALL_MS = "prefer_js_until_wall_ms"
        private const val PREFER_JS_PERSIST_MS = 24 * 60 * 60_000L
        private val CACHE_BUSTER_REGEX = Regex("([?&])_=\\d+")

        const val JS_INTERFACE_NAME = "EksinFetchBridge"
        const val PRIMARY_DOMAIN = "https://eksisozluk.com"

        // Yalnızca Ekşi Sözlük'ün kendi alan adları (eksisozluk.com ve numaralı yedekleri) kabul edilir.
        // "eksisozluk" kelimesini içeren herhangi bir alan adı (ör. eksisozluk.com.saldirgan.net) reddedilir.
        private val TRUSTED_EKSI_HOST_REGEX = Regex("^(www\\.)?eksisozluk\\d*\\.com$", RegexOption.IGNORE_CASE)

        fun isTrustedEksiHost(host: String?): Boolean {
            if (host.isNullOrBlank()) return false
            return TRUSTED_EKSI_HOST_REGEX.matches(host.trim().trimEnd('.'))
        }

        fun isTrustedEksiBaseUrl(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            val trimmed = url.trim().trimEnd('/')
            if (!trimmed.startsWith("https://", ignoreCase = true)) return false
            val hostPart = trimmed.substring("https://".length)
            if (hostPart.contains('/') || hostPart.contains('@') || hostPart.contains(':') || hostPart.contains('?')) return false
            return isTrustedEksiHost(hostPart)
        }

        val ALTERNATIVE_DOMAINS = listOf(
            "https://eksisozluk.com",
            "https://eksisozluk111.com",
            "https://eksisozluk1923.com"
        )

        private const val FETCH_HTML_TOTAL_TIMEOUT_MS = 30_000L
        private const val RESPONSE_TTL_MS = 90_000L
        private const val WAYBACK_NEGATIVE_TTL_MS = 5 * 60_000L
        private const val WEBVIEW_IDLE_TIMEOUT_MS = 15 * 60_000L

        private const val JS_FETCH_TIMEOUT_MS = 8_500L
        private const val DIRECT_RACE_STAGGER_MS = 1_500L
        private const val PREFER_JS_FETCH_TTL_MS = 10 * 60_000L
        private const val AUTOCOMPLETE_ACCEPT_HEADER =
            "application/json, text/javascript, */*; q=0.01"
        private const val FULL_PAGE_LOAD_TIMEOUT_MS = 10_000L

        private const val EMPTY_LEFT_FRAME_HTML = """
            <!DOCTYPE html>
            <html lang="tr">
            <head><meta charset="utf-8"><title>ekşi sözlük</title></head>
            <body>
                <header id="top-bar"></header>
                <ul class="topic-list partial"></ul>
            </body>
            </html>
        """

        private const val EMPTY_SEARCH_HTML = """
            <!DOCTYPE html>
            <html lang="tr">
            <head><meta charset="utf-8"><title>ekşi sözlük</title></head>
            <body>
                <header id="top-bar"></header>
                <div class="pager" data-currentpage="2" data-pagecount="1"></div>
                <ul class="topic-list"></ul>
            </body>
            </html>
        """

        private const val EMPTY_TOPIC_ENTRIES_HTML = """
            <!DOCTYPE html>
            <html lang="tr">
            <head><meta charset="utf-8"><title>ekşi sözlük</title></head>
            <body>
                <header id="top-bar"></header>
                <div id="topic"><ul id="entry-item-list"></ul></div>
            </body>
            </html>
        """
    }
}
