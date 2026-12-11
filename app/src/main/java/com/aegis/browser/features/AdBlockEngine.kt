package com.aegis.browser.features

import java.util.Collections
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/**
 * In-process ad / tracker blocking engine.
 *
 * The engine is pure Kotlin (no Android APIs) so it can be exercised by plain
 * JVM unit tests and reused from both the WebView interceptor and the
 * `WebViewClient.shouldInterceptRequest` fast path.
 *
 * Three rule layers are evaluated in order:
 *
 *  1. **Site whitelist** — a whitelisted page host disables every rule for that
 *     page, which is what a user means when tapping "disable for this site".
 *  2. **Custom rules** — user supplied, always honoured regardless of the
 *     ad/tracker toggles (`||example.com^`, bare domains, `/regex/`, tokens).
 *  3. **Built-in curated lists** — EasyList / EasyPrivacy style domain sets plus
 *     URL path patterns, filtered by the [shouldBlock] category flags.
 *
 * All host matching is suffix based, so `ad.doubleclick.net` is covered by the
 * `doubleclick.net` entry without enumerating every subdomain.
 */
class AdBlockEngine(
    /**
     * When true, requests whose host is the page host itself (or a subdomain of
     * it) are never blocked. Off by default: real blockers do drop first-party
     * `/ads/`, `/adserver/`, `telemetry` style paths.
     */
    private val allowFirstPartyRequests: Boolean = false,
    private val siteCosmetics: Map<String, List<String>> = DEFAULT_SITE_COSMETICS,
) {

    /** What an individual rule protects against. */
    enum class Category {
        ADS,
        TRACKERS,
        BOTH,
        ;

        internal fun applies(blockAds: Boolean, blockTrackers: Boolean): Boolean = when (this) {
            ADS -> blockAds
            TRACKERS -> blockTrackers
            BOTH -> blockAds || blockTrackers
        }
    }

    private val builtinDomains: Map<String, Category> = buildMap {
        for (host in AD_HOSTS) put(host, Category.ADS)
        for (host in TRACKER_HOSTS) put(host, if (containsKey(host)) Category.BOTH else Category.TRACKERS)
    }

    private val whitelist: MutableSet<String> = Collections.synchronizedSet(LinkedHashSet())

    private val customRules = CopyOnWriteArrayList<CustomRule>()

    private val blockCounter = AtomicLong(0L)

    /** Number of requests rejected since construction. Useful for the "blocked" badge. */
    val blockedRequestCount: Long
        get() = blockCounter.get()

    // ---------------------------------------------------------------------
    // Public rule management
    // ---------------------------------------------------------------------

    /** Whitelists a page host. Accepts a bare host or a full URL. */
    fun addWhitelist(hostOrUrl: String) {
        normaliseHost(hostOrUrl)?.let { whitelist.add(it) }
    }

    /** Removes a previously whitelisted page host. */
    fun removeWhitelist(hostOrUrl: String) {
        val host = normaliseHost(hostOrUrl) ?: return
        whitelist.remove(host)
    }

    /** True when [hostOrUrl] (or any parent domain of it) is whitelisted. */
    fun isWhitelisted(hostOrUrl: String): Boolean {
        val host = normaliseHost(hostOrUrl) ?: return false
        val snapshot = synchronized(whitelist) { whitelist.toList() }
        if (snapshot.isEmpty()) return false
        return snapshot.any { it == host || host.endsWith(".$it") }
    }

    /** Snapshot of the current whitelist, for persistence. */
    fun whitelistedHosts(): Set<String> = synchronized(whitelist) { whitelist.toSet() }

    /** Replaces the whole whitelist (used to restore persisted state). */
    fun replaceWhitelist(hosts: Collection<String>) {
        synchronized(whitelist) {
            whitelist.clear()
            for (host in hosts) normaliseHost(host)?.let(whitelist::add)
        }
    }

    /**
     * Registers one custom rule. Returns false when the rule is empty or a
     * malformed regex, so callers can surface validation errors.
     *
     * Supported shapes:
     *  - `doubleclick.net`            → domain rule
     *  - `||ads.example.com^`         → AdBlock-style domain rule
     *  - `https://cdn.example.com/x`  → host + path token rule
     *  - `/ads?erver/`                → regular expression rule
     *  - `popunder`                   → literal token rule
     */
    fun addCustomRule(rawRule: String): Boolean {
        val rule = rawRule.trim()
        if (rule.isEmpty()) return false
        val parsed = parseCustomRule(rule) ?: return false
        customRules.add(parsed)
        return true
    }

    fun clearCustomRules() {
        customRules.clear()
    }

    val customRuleCount: Int
        get() = customRules.size

    /** Built-in ad host snapshot (for the settings UI / tests). */
    fun adDomains(): Set<String> = AD_HOSTS

    /** Built-in tracker host snapshot (for the settings UI / tests). */
    fun trackerDomains(): Set<String> = TRACKER_HOSTS

    // ---------------------------------------------------------------------
    // Decision API
    // ---------------------------------------------------------------------

    /**
     * Decides whether [requestUrl] (a sub-resource of [pageHost]) must be blocked.
     *
     * Returns false for non-network schemes (`data:`, `blob:`, `about:`, …), for
     * whitelisted pages, and when both category flags are off.
     */
    fun shouldBlock(
        requestUrl: String,
        pageHost: String,
        blockAds: Boolean,
        blockTrackers: Boolean,
    ): Boolean {
        if (!blockAds && !blockTrackers) return false
        if (requestUrl.isBlank()) return false

        // Cosmetic-only requests must never be treated as blockable.
        if (requestUrl.startsWith("data:", ignoreCase = true) ||
            requestUrl.startsWith("blob:", ignoreCase = true) ||
            requestUrl.startsWith("about:", ignoreCase = true)
        ) {
            return false
        }

        val request = UrlParts.parse(requestUrl) ?: return false
        if (!request.isNetworkScheme) return false

        val page = normaliseHost(pageHost)
        if (page != null && isWhitelisted(page)) return false

        val requestHost = request.host
        if (requestHost != null && isWhitelisted(requestHost)) return false

        if (allowFirstPartyRequests && requestHost != null && page != null &&
            (requestHost == page || requestHost.endsWith(".$page"))
        ) {
            return false
        }

        val blocked = matchedCategories(request).any { it.applies(blockAds, blockTrackers) }
        if (blocked) blockCounter.incrementAndGet()
        return blocked
    }

    /**
     * Cosmetic filter sheet for [pageHost]: a `display:none` rule set that hides
     * leftover ad slots. Empty string when the site is whitelisted.
     */
    fun getCosmeticHideCss(pageHost: String): String {
        val host = normaliseHost(pageHost) ?: return ""
        if (isWhitelisted(host)) return ""

        val selectors = LinkedHashSet(GENERIC_COSMETIC_SELECTORS)
        for ((suffix, extra) in siteCosmetics) {
            if (host == suffix || host.endsWith(".$suffix")) selectors.addAll(extra)
        }
        if (selectors.isEmpty()) return ""

        val builder = StringBuilder(512)
        builder.append("/* Aegis AdBlock cosmetic filters: ").append(host).append(" */\n")
        builder.append(selectors.joinToString(",\n"))
        builder.append("\n{ display: none !important; visibility: hidden !important; }\n")
        return builder.toString()
    }

    // ---------------------------------------------------------------------
    // Matching internals
    // ---------------------------------------------------------------------

    private fun matchedCategories(request: UrlParts): Set<Category> {
        val matched = LinkedHashSet<Category>(4)
        val host = request.host

        if (host != null) {
            domainCategory(host)?.let { matched.add(it) }
        }

        val pathAndQuery = request.pathWithQuery
        if (pathAndQuery.isNotEmpty()) {
            for (rule in BUILTIN_PATH_RULES) {
                if (rule.regex.containsMatchIn(pathAndQuery)) matched.add(rule.category)
            }
        }

        if (customRules.isNotEmpty()) {
            for (rule in customRules) {
                if (rule.matches(host, pathAndQuery, request.original)) matched.add(Category.BOTH)
            }
        }
        return matched
    }

    private fun domainCategory(host: String): Category? {
        var current = host
        var depth = 0
        while (current.isNotEmpty() && depth < 8) {
            builtinDomains[current]?.let { return it }
            val dot = current.indexOf('.')
            if (dot < 0) return null
            current = current.substring(dot + 1)
            depth++
        }
        return null
    }

    private fun parseCustomRule(rule: String): CustomRule? {
        // AdBlock "||domain^" (with an optional trailing $options block).
        if (rule.startsWith("||")) {
            val body = rule.substring(2).substringBefore('$')
            val host = body.trimEnd('^', '/').trim().lowercase(Locale.ROOT)
            return if (looksLikeHost(host)) CustomRule.DomainRule(host) else null
        }
        // Regex rule: /pattern/
        if (rule.length > 2 && rule.startsWith("/") && rule.endsWith("/")) {
            val body = rule.substring(1, rule.length - 1)
            return runCatching { CustomRule.RegexRule(Regex(body, RegexOption.IGNORE_CASE)) }.getOrNull()
        }
        // Full URL rule: block the host, and require the path when present.
        if (rule.contains("://")) {
            val parts = UrlParts.parse(rule) ?: return null
            val host = parts.host ?: return null
            val path = parts.pathWithQuery
            return if (path.isEmpty() || path == "/") {
                CustomRule.DomainRule(host)
            } else {
                CustomRule.TokenRule("$host$path".lowercase(Locale.ROOT))
            }
        }
        if (looksLikeHost(rule)) return CustomRule.DomainRule(rule.lowercase(Locale.ROOT))
        return CustomRule.TokenRule(rule.lowercase(Locale.ROOT))
    }

    private sealed interface CustomRule {
        fun matches(host: String?, pathWithQuery: String, haystack: String): Boolean

        data class DomainRule(val host: String) : CustomRule {
            override fun matches(host: String?, pathWithQuery: String, haystack: String): Boolean {
                val target = host ?: return false
                return target == this.host || target.endsWith(".${this.host}")
            }
        }

        data class RegexRule(val regex: Regex) : CustomRule {
            override fun matches(host: String?, pathWithQuery: String, haystack: String): Boolean =
                regex.containsMatchIn(haystack) ||
                    (pathWithQuery.isNotEmpty() && regex.containsMatchIn("${host ?: ""}$pathWithQuery"))
        }

        data class TokenRule(val token: String) : CustomRule {
            override fun matches(host: String?, pathWithQuery: String, haystack: String): Boolean =
                token.isNotEmpty() && haystack.lowercase(Locale.ROOT).contains(token)
        }
    }

    // ---------------------------------------------------------------------
    // URL / host helpers (no android.net.Uri — keeps this JVM-testable)
    // ---------------------------------------------------------------------

    private class UrlParts private constructor(
        val original: String,
        val scheme: String,
        val host: String?,
        val pathWithQuery: String,
    ) {
        val isNetworkScheme: Boolean
            get() = scheme == "http" || scheme == "https"

        companion object {
            private val SCHEME = Regex("^([a-zA-Z][a-zA-Z0-9+.\\-]*):")

            fun parse(raw: String): UrlParts? {
                val value = raw.trim()
                if (value.isEmpty()) return null

                val schemeMatch = SCHEME.find(value)
                var scheme = schemeMatch?.groupValues?.get(1)?.lowercase(Locale.ROOT) ?: ""
                var rest = value
                if (schemeMatch != null) {
                    rest = value.substring(schemeMatch.range.last + 1)
                }
                if (rest.startsWith("//")) rest = rest.substring(2)
                if (scheme.isEmpty()) scheme = "https"

                val authorityEnd = rest.indexOfAny(charArrayOf('/', '?', '#'))
                val authority = if (authorityEnd < 0) rest else rest.substring(0, authorityEnd)
                val path = if (authorityEnd < 0) "" else rest.substring(authorityEnd)

                val hostPort = authority.substringAfterLast('@')
                val host: String? = when {
                    hostPort.startsWith("[") -> {
                        val close = hostPort.indexOf(']')
                        if (close < 0) null else hostPort.substring(0, close + 1).lowercase(Locale.ROOT)
                    }
                    else -> hostPort.substringBefore(':')
                        .trim()
                        .trimEnd('.')
                        .lowercase(Locale.ROOT)
                        .ifEmpty { null }
                }

                return UrlParts(
                    original = value,
                    scheme = scheme,
                    host = host,
                    pathWithQuery = path,
                )
            }
        }
    }

    private companion object {

        private val HOST_LIKE =
            Regex("^[a-z0-9]([a-z0-9_-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9_-]*[a-z0-9])?)+$")

        fun looksLikeHost(value: String): Boolean = HOST_LIKE.matches(value.lowercase(Locale.ROOT))

        fun normaliseHost(hostOrUrl: String): String? {
            val raw = hostOrUrl.trim()
            if (raw.isEmpty()) return null
            // Bare host fast path (also covers pageHost, which never has a scheme).
            if (!raw.contains("://") && !raw.contains('/') && !raw.contains('?')) {
                val bare = raw.substringBefore(':').trim().trimEnd('.').lowercase(Locale.ROOT)
                return bare.ifEmpty { null }
            }
            val parsed = UrlParts.parse(raw)?.host?.trimEnd('.')
            if (!parsed.isNullOrEmpty()) return parsed
            return raw.trimEnd('.').lowercase(Locale.ROOT).ifEmpty { null }
        }

        // -----------------------------------------------------------------
        // Curated EasyList / EasyPrivacy style host lists
        // -----------------------------------------------------------------

        /** Advertising / adserving / programmatic delivery hosts. */
        val AD_HOSTS: Set<String> = setOf(
            // Google advertising stack
            "doubleclick.net",
            "ad.doubleclick.net",
            "static.doubleclick.net",
            "googleadservices.com",
            "googlesyndication.com",
            "pagead2.googlesyndication.com",
            "tpc.googlesyndication.com",
            "adservice.google.com",
            "adservice.google.com.hk",
            "adservice.google.co.jp",
            "googletagservices.com",
            "2mdn.net",
            // Meta / Amazon / Microsoft / LinkedIn
            "facebook.net",
            "connect.facebook.net",
            "an.facebook.com",
            "amazon-adsystem.com",
            "assoc-amazon.com",
            "ads.linkedin.com",
            "bat.bing.com",
            "ads.microsoft.com",
            // Independent ad networks, SSPs and DSPs
            "taboola.com",
            "cdn.taboola.com",
            "outbrain.com",
            "criteo.com",
            "criteo.net",
            "adsrvr.org",
            "rubiconproject.com",
            "pubmatic.com",
            "openx.net",
            "openx.com",
            "appnexus.com",
            "adnxs.com",
            "casalemedia.com",
            "smartadserver.com",
            "indexexchange.com",
            "yieldmo.com",
            "teads.tv",
            "spotxchange.com",
            "spotx.tv",
            "sharethrough.com",
            "triplelift.com",
            "media.net",
            "contextweb.com",
            "sovrn.com",
            "lijit.com",
            "gumgum.com",
            "districtm.io",
            "33across.com",
            "bidswitch.net",
            "adform.net",
            "1rx.io",
            "adroll.com",
            "moatads.com",
            "advertising.com",
            "ads.yahoo.com",
            "adtech.de",
            // Mobile ad SDKs
            "adcolony.com",
            "applovin.com",
            "unityads.unity3d.com",
            "vungle.com",
            "chartboost.com",
            "inmobi.com",
            "startapp.com",
            "mopub.com",
            "ironsrc.com",
            "supersonicads.com",
            "fyber.com",
            "smaato.net",
            // Native / push / pop ad networks
            "mgid.com",
            "revcontent.com",
            "zergnet.com",
            "popads.net",
            "popcash.net",
            "propellerads.com",
            "propellerpops.com",
            "adcash.com",
            "exoclick.com",
            "juicyads.com",
            "trafficjunky.net",
            "adsterra.com",
            "hilltopads.net",
            "clickadu.com",
            // China / CN ad exchanges
            "cpro.baidu.com",
            "eclick.baidu.com",
            "pos.baidu.com",
            "mobads.baidu.com",
            "cbjs.baidu.com",
            "union.baidu.com",
            "tanx.com",
            "alimama.com",
            "atanx.alicdn.com",
            "gdt.qq.com",
            "e.qq.com",
            "v.gdt.qq.com",
            "pgdt.gtimg.cn",
            "miaozhen.com",
            "admaster.com.cn",
            "ipinyou.com",
            "mediav.com",
            "allyes.com",
            "adview.cn",
            "domob.cn",
            "smartmad.com",
            "adwo.com",
            "casdon.com",
            "kejet.net",
        )

        /** Analytics / telemetry / session-replay hosts (EasyPrivacy flavour). */
        val TRACKER_HOSTS: Set<String> = setOf(
            // Google analytics stack
            "google-analytics.com",
            "www.google-analytics.com",
            "ssl.google-analytics.com",
            "analytics.google.com",
            "googletagmanager.com",
            // Product analytics & session replay
            "hotjar.com",
            "hotjar.io",
            "mixpanel.com",
            "segment.com",
            "segment.io",
            "api.segment.io",
            "amplitude.com",
            "fullstory.com",
            "mouseflow.com",
            "crazyegg.com",
            "inspectlet.com",
            "luckyorange.com",
            "smartlook.com",
            "clarity.ms",
            "newrelic.com",
            "nr-data.net",
            "bugsnag.com",
            "sentry.io",
            "raygun.io",
            "logrocket.com",
            "lr-ingest.io",
            "heapanalytics.com",
            "heap.io",
            "countly.com",
            "kissmetrics.com",
            "clicky.com",
            "statcounter.com",
            "histats.com",
            "chartbeat.com",
            "parsely.com",
            "quantserve.com",
            "quantcount.com",
            "scorecardresearch.com",
            "comscore.com",
            "imrworldwide.com",
            // Mobile attribution & push
            "appsflyer.com",
            "adjust.com",
            "branch.io",
            "app.link",
            "kochava.com",
            "singular.net",
            "onesignal.com",
            "pushwoosh.com",
            "go.urbanairship.com",
            "clevertap.com",
            "batch.com",
            "airship.com",
            "braze.com",
            "iterable.com",
            // Yandex / misc
            "mc.yandex.ru",
            "metrika.yandex.ru",
            "top-fwz1.mail.ru",
            "stats.wp.com",
            // China analytics
            "hm.baidu.com",
            "tongji.baidu.com",
            "cnzz.com",
            "umeng.com",
            "umeng.co",
            "alog.umeng.com",
            "ulogs.umeng.com",
            "talkingdata.com",
            "talkingdata.net",
            "growingio.com",
            "sensorsdata.cn",
            "sensorsdata.com",
            "getui.com",
            "igexin.com",
            "jpush.cn",
            "umengcloud.com",
        )

        /** URL path / query signatures shared across ad and tracker serving. */
        val BUILTIN_PATH_RULES: List<PathRule> = listOf(
            PathRule("ad-path", Regex("(^|/)ads?/", RegexOption.IGNORE_CASE), Category.ADS),
            PathRule("adserver", Regex("/adserver", RegexOption.IGNORE_CASE), Category.ADS),
            PathRule("adframe", Regex("/adframe", RegexOption.IGNORE_CASE), Category.ADS),
            PathRule("pagead", Regex("pagead", RegexOption.IGNORE_CASE), Category.ADS),
            PathRule("adsense", Regex("adsense", RegexOption.IGNORE_CASE), Category.ADS),
            PathRule("banner-ad", Regex("banner_ad|ad_banner|ad-banner", RegexOption.IGNORE_CASE), Category.ADS),
            PathRule("popunder", Regex("popunder|pop-under|popup_ad", RegexOption.IGNORE_CASE), Category.ADS),
            PathRule("prebid", Regex("prebid", RegexOption.IGNORE_CASE), Category.ADS),
            PathRule("gpt-js", Regex("/gpt\\.js|/pubads_impl", RegexOption.IGNORE_CASE), Category.ADS),
            PathRule("advertisement", Regex("advertisement|/sponsor", RegexOption.IGNORE_CASE), Category.ADS),
            PathRule("telemetry", Regex("telemetry", RegexOption.IGNORE_CASE), Category.TRACKERS),
            PathRule("pixel-gif", Regex("pixel\\.gif|/pixel\\?|/pixel\\.", RegexOption.IGNORE_CASE), Category.TRACKERS),
            PathRule("beacon", Regex("[/_-]beacon[/_.?]", RegexOption.IGNORE_CASE), Category.TRACKERS),
            PathRule("track-endpoint", Regex("/(track|tracking|collect|event)(\\?|/|\\.)", RegexOption.IGNORE_CASE), Category.TRACKERS),
            PathRule("analytics", Regex("/(analytics|gtag|gtm|metrics|stats?)/", RegexOption.IGNORE_CASE), Category.TRACKERS),
            PathRule("gtag-js", Regex("gtag/js|gtm\\.js|ga\\.js", RegexOption.IGNORE_CASE), Category.TRACKERS),
            PathRule("fingerprint", Regex("fingerprint|canvas_hash|browser_fp", RegexOption.IGNORE_CASE), Category.TRACKERS),
        )

        /** Container selectors hidden on every non-whitelisted page. */
        val GENERIC_COSMETIC_SELECTORS: List<String> = listOf(
            ".adsbygoogle",
            "ins.adsbygoogle",
            ".ad-banner",
            ".ad-container",
            ".ad-slot",
            ".ad-wrapper",
            ".advert",
            ".advertisement",
            ".adsbox",
            ".adunit",
            "#ad_banner",
            "#ad-slot",
            "#ad-wrapper",
            "#ads",
            "[id^=\"div-gpt-ad\"]",
            "[id^=\"google_ads\"]",
            "[id^=\"ad-slot\"]",
            "[class^=\"ad-slot\"]",
            "[class*=\"-ad-container\"]",
            "[data-ad-slot]",
            "[data-ad-client]",
            "iframe[src*=\"doubleclick.net\"]",
            "iframe[src*=\"googlesyndication.com\"]",
            "iframe[src*=\"adservice.google.com\"]",
            "img[src*=\"/ads/\"]",
            "img[src*=\"pagead\"]",
            "div[aria-label=\"advertisement\"]",
            "div[aria-label=\"Advertisement\"]",
            ".taboola",
            ".outbrain",
            "#taboola-below-article",
            ".sponsored-content",
            ".sponsored-post",
            ".trc_related_container",
        )

        /** Per-site extras, matched by host suffix. */
        val DEFAULT_SITE_COSMETICS: Map<String, List<String>> = mapOf(
            "youtube.com" to listOf(
                "#player-ads",
                "#masthead-ad",
                ".ytp-ad-overlay-container",
                ".ytp-ad-image-overlay",
                "ytd-promoted-sparkles-web-renderer",
                "ytd-display-ad-renderer",
            ),
            "facebook.com" to listOf(
                ".ad-placement",
                "[aria-label=\"Advertise on Facebook\"]",
            ),
            "baidu.com" to listOf(
                "#content_left .ec_tuiguang",
                "#content_left .result-op[data-tuiguang]",
                ".cpro-wrapper",
            ),
            "weibo.com" to listOf(
                ".WB_cardwrap[node-type=\"feed_ad\"]",
                "[action-type=\"feed_list_ad\"]",
            ),
            "bilibili.com" to listOf(
                ".ad-report",
                ".bili-video-card__info--ad",
                ".slide-ad-exp",
            ),
            "x.com" to listOf(
                "[data-testid=\"placementTracking\"]",
            ),
        )

        data class PathRule(val label: String, val regex: Regex, val category: Category)
    }
}
