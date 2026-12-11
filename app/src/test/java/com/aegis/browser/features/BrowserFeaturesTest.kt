package com.aegis.browser.features

import com.aegis.browser.data.model.BookmarkEntity
import com.aegis.browser.data.model.BrowserSettings
import com.aegis.browser.data.model.FingerprintProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM coverage for the browser feature layer.
 *
 * Everything exercised here is Android-free: no `Context`, no `WebView`, no Room
 * runtime. Only `generateStrongPassword` touches `java.security`, which is plain
 * JDK.
 */
class BrowserFeaturesTest {

    // =====================================================================
    // AdBlockEngine
    // =====================================================================

    private val adBlock = AdBlockEngine()

    @Test
    fun builtinDomainListsCoverTheUsualSuspectsAndAreLarge() {
        val ads = adBlock.adDomains()
        val trackers = adBlock.trackerDomains()

        assertTrue("expected 100+ curated hosts", ads.size + trackers.size >= 100)
        assertTrue(ads.contains("doubleclick.net"))
        assertTrue(ads.contains("googlesyndication.com"))
        assertTrue(ads.contains("adservice.google.com"))
        assertTrue(ads.contains("facebook.net"))
        assertTrue(ads.contains("taboola.com"))
        assertTrue(ads.contains("outbrain.com"))
        assertTrue(ads.contains("criteo.com"))
        assertTrue(ads.contains("cpro.baidu.com"))
        assertTrue(trackers.contains("google-analytics.com"))
        assertTrue(trackers.contains("cnzz.com"))
        assertTrue(trackers.contains("umeng.com"))
    }

    @Test
    fun blocksAdRequestsFromThirdPartyHosts() {
        assertTrue(
            adBlock.shouldBlock(
                "https://securepubads.g.doubleclick.net/tag/js/gpt.js",
                "news.example.test",
                blockAds = true,
                blockTrackers = true,
            ),
        )
        assertTrue(
            adBlock.shouldBlock(
                "https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js",
                "news.example.test",
                blockAds = true,
                blockTrackers = true,
            ),
        )
    }

    @Test
    fun trackerAndAdFlagsAreIndependent() {
        // doubleclick.net is an ad host: blocking trackers only must not touch it.
        assertFalse(
            adBlock.shouldBlock(
                "https://ad.doubleclick.net/a.gif",
                "news.example.test",
                blockAds = false,
                blockTrackers = true,
            ),
        )
        // google-analytics.com is a tracker: the ad flag alone must not block it.
        assertFalse(
            adBlock.shouldBlock(
                "https://www.google-analytics.com/collect?v=2",
                "news.example.test",
                blockAds = true,
                blockTrackers = false,
            ),
        )
        assertTrue(
            adBlock.shouldBlock(
                "https://www.google-analytics.com/collect?v=2",
                "news.example.test",
                blockAds = false,
                blockTrackers = true,
            ),
        )
    }

    @Test
    fun bothFlagsOffNeverBlocks() {
        assertFalse(
            adBlock.shouldBlock(
                "https://securepubads.g.doubleclick.net/tag/js/gpt.js",
                "news.example.test",
                blockAds = false,
                blockTrackers = false,
            ),
        )
    }

    @Test
    fun urlPathPatternsBlockAdSlotsAndTrackers() {
        // Path rule: /ads/
        assertTrue(
            adBlock.shouldBlock(
                "https://cdn.example.test/ads/leaderboard.jpg",
                "news.example.test",
                blockAds = true,
                blockTrackers = true,
            ),
        )
        // Path rule: /adserver/
        assertTrue(
            adBlock.shouldBlock(
                "https://static.example.test/adserver/serve?z=1",
                "news.example.test",
                blockAds = true,
                blockTrackers = true,
            ),
        )
        // Path rule: telemetry (tracker)
        assertTrue(
            adBlock.shouldBlock(
                "https://api.example.test/telemetry/v1/events",
                "news.example.test",
                blockAds = false,
                blockTrackers = true,
            ),
        )
        // Harmless path stays untouched.
        assertFalse(
            adBlock.shouldBlock(
                "https://cdn.example.test/static/app.css",
                "news.example.test",
                blockAds = true,
                blockTrackers = true,
            ),
        )
    }

    @Test
    fun whitelistDisablesBlockingAndSupportsParentDomains() {
        adBlock.addWhitelist("blog.example.test")

        assertTrue(adBlock.isWhitelisted("blog.example.test"))
        assertTrue("subdomains inherit the whitelist", adBlock.isWhitelisted("m.blog.example.test"))
        assertFalse(adBlock.isWhitelisted("other.example.test"))

        assertFalse(
            adBlock.shouldBlock(
                "https://securepubads.g.doubleclick.net/tag/js/gpt.js",
                "blog.example.test",
                blockAds = true,
                blockTrackers = true,
            ),
        )
        // A whitelisted page does not whitelist other sites.
        assertTrue(
            adBlock.shouldBlock(
                "https://securepubads.g.doubleclick.net/tag/js/gpt.js",
                "other.example.test",
                blockAds = true,
                blockTrackers = true,
            ),
        )

        adBlock.removeWhitelist("blog.example.test")
        assertFalse(adBlock.isWhitelisted("blog.example.test"))
        assertTrue(
            adBlock.shouldBlock(
                "https://securepubads.g.doubleclick.net/tag/js/gpt.js",
                "blog.example.test",
                blockAds = true,
                blockTrackers = true,
            ),
        )
    }

    @Test
    fun customRulesExtendBlockingAndValidateInput() {
        val engine = AdBlockEngine()
        val url = "https://metrics.example.net/p.gif"

        assertFalse(
            engine.shouldBlock(url, "news.example.test", blockAds = true, blockTrackers = true),
        )

        assertTrue(engine.addCustomRule("||metrics.example.net^"))
        assertEquals(1, engine.customRuleCount)
        assertTrue(
            engine.shouldBlock(url, "news.example.test", blockAds = true, blockTrackers = true),
        )

        assertFalse("blank rules are rejected", engine.addCustomRule("   "))
        assertFalse("malformed regex is rejected", engine.addCustomRule("/[unclosed/"))

        engine.clearCustomRules()
        assertEquals(0, engine.customRuleCount)
        assertFalse(
            engine.shouldBlock(url, "news.example.test", blockAds = true, blockTrackers = true),
        )
    }

    @Test
    fun cosmeticCssIsEmittedOnlyForNonWhitelistedSites() {
        val css = adBlock.getCosmeticHideCss("news.example.test")
        assertTrue(css.contains("display: none !important"))
        assertTrue(css.contains(".adsbygoogle"))
        assertTrue(css.contains(".taboola"))

        val youtube = adBlock.getCosmeticHideCss("www.youtube.com")
        assertTrue(youtube.contains("#player-ads"))

        adBlock.addWhitelist("news.example.test")
        assertEquals("", adBlock.getCosmeticHideCss("news.example.test"))
    }

    @Test
    fun nonNetworkSchemesAreNeverBlocked() {
        assertFalse(adBlock.shouldBlock("data:image/png;base64,AAAA", "news.example.test", true, true))
        assertFalse(adBlock.shouldBlock("blob:https://news.example.test/1234", "news.example.test", true, true))
        assertFalse(adBlock.shouldBlock("about:blank", "news.example.test", true, true))
        assertFalse(adBlock.shouldBlock("", "news.example.test", true, true))
    }

    // =====================================================================
    // SearchEngineManager
    // =====================================================================

    private val search = SearchEngineManager()

    @Test
    fun builtinEngineRegistryIsComplete() {
        val ids = search.engines.map { it.id }.toSet()
        listOf("google", "bing", "duckduckgo", "baidu", "yandex", "brave", "custom")
            .forEach { assertTrue("missing engine $it", ids.contains(it)) }

        assertEquals("bing", search.engineFor("bing")?.id)
        assertEquals("engine ids are case-insensitive", "baidu", search.engineFor("BAIDU")?.id)
        assertEquals("unknown ids fall back", "google", search.engineFor("nope")?.id)
    }

    @Test
    fun resolvesPlainTextToSearchUrl() {
        val resolved = search.resolveOmniboxInput("kotlin coroutines", BrowserSettings())
        assertTrue(resolved.startsWith("https://www.google.com/search?q="))
        assertTrue(resolved.contains("kotlin%20coroutines"))
    }

    @Test
    fun resolvesBareDomainToHttpsAndKeepsPath() {
        assertEquals(
            "https://example.com",
            search.resolveOmniboxInput("example.com", BrowserSettings()),
        )
        assertEquals(
            "https://docs.example.co.uk:8443/guide?page=2",
            search.resolveOmniboxInput("docs.example.co.uk:8443/guide?page=2", BrowserSettings()),
        )
    }

    @Test
    fun keepsExplicitUrlsAndInternalSchemesUntouched() {
        listOf(
            "https://example.com/path?a=1",
            "http://example.com/plain",
            "about:blank",
            "aegis://settings/privacy",
            "chrome-extension://abcdefghijklmnopqrstuvwxyz/popup.html",
        ).forEach { input ->
            assertEquals(input, search.resolveOmniboxInput(input, BrowserSettings()))
        }
    }

    @Test
    fun resolvesIpAndLocalhostToHttp() {
        assertEquals(
            "http://192.168.1.10:8080/admin",
            search.resolveOmniboxInput("192.168.1.10:8080/admin", BrowserSettings()),
        )
        assertEquals("http://127.0.0.1", search.resolveOmniboxInput("127.0.0.1", BrowserSettings()))
        assertEquals(
            "http://localhost:3000/dev",
            search.resolveOmniboxInput("localhost:3000/dev", BrowserSettings()),
        )
        assertEquals(
            "http://[::1]:9000/health",
            search.resolveOmniboxInput("[::1]:9000/health", BrowserSettings()),
        )
    }

    @Test
    fun rejectsOutOfRangeIpv4AndFallsBackToSearch() {
        val resolved = search.resolveOmniboxInput("999.1.1.1", BrowserSettings())
        assertTrue(resolved.startsWith("https://www.google.com/search?q="))
    }

    @Test
    fun honoursAlternateEnginesAndCustomTemplates() {
        val baidu = search.resolveOmniboxInput(
            "安卓浏览器",
            BrowserSettings(searchEngineId = "baidu"),
        )
        assertTrue(baidu.startsWith("https://www.baidu.com/s?"))
        assertTrue(baidu.contains("wd="))

        val custom = search.resolveOmniboxInput(
            "privacy browser",
            BrowserSettings(
                searchEngineId = "custom",
                customSearchUrl = "https://search.example.test/?q=%s",
            ),
        )
        assertEquals("https://search.example.test/?q=privacy%20browser", custom)

        val fallback = search.resolveOmniboxInput(
            "privacy browser",
            BrowserSettings(searchEngineId = "custom", customSearchUrl = ""),
        )
        assertTrue(
            "blank custom template falls back to the default engine",
            fallback.startsWith("https://www.google.com/search?q="),
        )
    }

    @Test
    fun blankInputResolvesToBlankPage() {
        assertEquals("about:blank", search.resolveOmniboxInput("", BrowserSettings()))
        assertEquals("about:blank", search.resolveOmniboxInput("   ", BrowserSettings()))
    }

    @Test
    fun parsesOpenSearchJsonSuggestions() {
        assertEquals(
            listOf("kotlin", "kotlin coroutines"),
            search.parseSuggestions("[\"kot\",[\"kotlin\",\"kotlin coroutines\"]]"),
        )
        assertEquals(
            listOf("百度", "百度网盘"),
            search.parseSuggestions("{\"q\":\"baidu\",\"g\":[{\"q\":\"百度\"},{\"q\":\"百度网盘\"}]}"),
        )
        assertEquals(
            listOf("duck"),
            search.parseSuggestions("[{\"phrase\":\"duck\"}]"),
        )
    }

    @Test
    fun malformedSuggestionsDegradeToEmptyList() {
        assertTrue(search.parseSuggestions("").isEmpty())
        assertTrue(search.parseSuggestions("not json at all").isEmpty())
        assertTrue(search.parseSuggestions("{\"unexpected\":true}").isEmpty())
    }

    // =====================================================================
    // PasswordVaultManager.generateStrongPassword
    // =====================================================================

    @Test
    fun generatesPasswordsOfTheRequestedLength() {
        assertEquals(16, PasswordVaultManager.generateStrongPassword().length)
        assertEquals(24, PasswordVaultManager.generateStrongPassword(24).length)
    }

    @Test
    fun generatedPasswordsMixCharacterClasses() {
        val password = PasswordVaultManager.generateStrongPassword(32)
        assertTrue("lowercase", password.any { it.isLowerCase() })
        assertTrue("uppercase", password.any { it.isUpperCase() })
        assertTrue("digit", password.any { it.isDigit() })
        assertTrue("symbol", password.any { !it.isLetterOrDigit() })
        assertFalse("ambiguous glyphs are excluded", password.any { it == 'I' || it == 'l' || it == '1' || it == 'O' || it == '0' })
    }

    @Test
    fun generatedPasswordsAreUnique() {
        val samples = (1..200).map { PasswordVaultManager.generateStrongPassword(20) }.toSet()
        assertEquals(200, samples.size)
    }

    @Test
    fun passwordLengthIsClampedToSafeBounds() {
        assertEquals(
            PasswordVaultManager.MIN_PASSWORD_LENGTH,
            PasswordVaultManager.generateStrongPassword(2).length,
        )
        assertEquals(
            PasswordVaultManager.MAX_PASSWORD_LENGTH,
            PasswordVaultManager.generateStrongPassword(4096).length,
        )
    }

    @Test
    fun originKeyIsCanonicalised() {
        assertEquals("https://example.com", PasswordVaultManager.originKey(" HTTPS://Example.com/ "))
        assertEquals("https://example.com", PasswordVaultManager.originKey("https://example.com//"))
    }

    // =====================================================================
    // BackupManager — Netscape bookmarks
    // =====================================================================

    private val backup = BackupManager()

    private fun sampleBookmarks() = listOf(
        BookmarkEntity(
            id = "b1",
            title = "Example & Co <docs>",
            url = "https://example.test/a?x=1&y=2",
            folder = "Default",
            createdAt = 1_700_000_000_000L,
        ),
        BookmarkEntity(
            id = "b2",
            title = "Second root",
            url = "https://example.test/b",
            folder = "Default",
            createdAt = 1_700_000_100_000L,
        ),
        BookmarkEntity(
            id = "b3",
            title = "Kotlin docs",
            url = "https://example.test/kotlin",
            folder = "Tech",
            createdAt = 1_700_000_200_000L,
        ),
    )

    @Test
    fun exportBookmarksHtmlUsesTheNetscapeFormat() {
        val html = backup.exportBookmarksHtml(sampleBookmarks())

        assertTrue(html.startsWith("<!DOCTYPE NETSCAPE-Bookmark-file-1>"))
        assertTrue(html.contains("<TITLE>Bookmarks</TITLE>"))
        assertTrue(html.contains("<H1>Bookmarks</H1>"))
        assertTrue(html.contains("<DL><p>"))
        assertTrue(html.contains("<H3 ADD_DATE=\"1700000200\" LAST_MODIFIED=\"1700000200\">Tech</H3>"))
        assertTrue(
            html.contains("<DT><A HREF=\"https://example.test/b\" ADD_DATE=\"1700000100\">Second root</A>"),
        )
        assertTrue("titles are HTML-escaped", html.contains("Example &amp; Co &lt;docs&gt;"))
        assertFalse("no raw ampersand leaks into the document", html.contains("Example & Co"))
    }

    @Test
    fun bookmarksHtmlRoundTrips() {
        val original = sampleBookmarks()
        val imported = backup.importBookmarksHtml(backup.exportBookmarksHtml(original))

        assertEquals(original.size, imported.size)

        val byUrl = imported.associateBy { it.url }
        val first = byUrl.getValue("https://example.test/a?x=1&y=2")
        assertEquals("Example & Co <docs>", first.title)
        assertEquals("Default", first.folder)
        assertEquals("ADD_DATE is epoch seconds", 1_700_000_000_000L, first.createdAt)

        val tech = byUrl.getValue("https://example.test/kotlin")
        assertEquals("Kotlin docs", tech.title)
        assertEquals("Tech", tech.folder)
    }

    @Test
    fun bookmarksHtmlImportIsIdempotent() {
        val html = backup.exportBookmarksHtml(sampleBookmarks())
        val first = backup.importBookmarksHtml(html)
        val second = backup.importBookmarksHtml(html)
        assertEquals(first.map { it.id }, second.map { it.id })
        assertEquals(first, second)
    }

    @Test
    fun bookmarksHtmlImportToleratesForeignMarkup() {
        val chromeExport = """
            <!DOCTYPE NETSCAPE-Bookmark-file-1>
            <META HTTP-EQUIV="Content-Type" CONTENT="text/html; charset=UTF-8">
            <TITLE>Bookmarks</TITLE>
            <H1>Bookmarks</H1>
            <DL><p>
                <DT><H3 ADD_DATE="1600000000" LAST_MODIFIED="1600000000" PERSONAL_TOOLBAR_FOLDER="true">Bookmarks bar</H3>
                <DL><p>
                    <DT><A HREF="https://example.test/one" ADD_DATE="1600000001" ICON="data:image/png;base64,AAA">One &amp; only</A>
                    <DT><H3 ADD_DATE="1600000002">Nested</H3>
                    <DL><p>
                        <DT><A HREF="https://example.test/two" ADD_DATE="1600000003">Two</A>
                    </DL><p>
                </DL><p>
                <DT><A HREF="https://example.test/root" ADD_DATE="1600000004">Root level</A>
            </DL><p>
        """.trimIndent()

        val imported = backup.importBookmarksHtml(chromeExport)
        assertEquals(3, imported.size)

        val one = imported.first { it.url == "https://example.test/one" }
        assertEquals("One & only", one.title)
        assertEquals("Bookmarks bar", one.folder)

        val two = imported.first { it.url == "https://example.test/two" }
        assertEquals("nested folders are flattened", "Bookmarks bar/Nested", two.folder)

        val root = imported.first { it.url == "https://example.test/root" }
        assertEquals("Default", root.folder)
    }

    @Test
    fun emptyBookmarkListStillProducesAValidDocument() {
        val html = backup.exportBookmarksHtml(emptyList())
        assertTrue(html.contains("<!DOCTYPE NETSCAPE-Bookmark-file-1>"))
        assertTrue(backup.importBookmarksHtml(html).isEmpty())
        assertTrue(backup.importBookmarksHtml("").isEmpty())
    }

    // =====================================================================
    // BackupManager — full JSON bundle
    // =====================================================================

    private fun sampleProfile() = FingerprintProfile(
        id = "profile-1",
        name = "Pixel 8 CN",
        seed = 42L,
        userAgent = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
        proxyType = "SOCKS5",
        proxyHost = "127.0.0.1",
        proxyPort = 1080,
    )

    @Test
    fun fullBackupJsonRoundTrips() {
        val profiles = listOf(sampleProfile())
        val bookmarks = sampleBookmarks()
        val settings = BrowserSettings(
            searchEngineId = "bing",
            adBlockEnabled = false,
            blockTrackers = true,
            forceDarkMode = true,
            activeProfileId = "profile-1",
        )
        val exportedAt = 1_700_000_300_000L

        val jsonText = backup.exportFullBackupJson(
            profiles = profiles,
            bookmarks = bookmarks,
            settings = settings,
            exportedAt = exportedAt,
        )
        assertTrue(jsonText.contains("\"schemaVersion\""))
        assertTrue(jsonText.contains("\"exportedAt\""))
        assertTrue(jsonText.contains("Pixel 8 CN"))

        val bundle = backup.importFullBackupJson(jsonText)
        assertEquals(BrowserBackupBundle.CURRENT_SCHEMA_VERSION, bundle.schemaVersion)
        assertEquals(exportedAt, bundle.exportedAt)
        assertEquals(profiles, bundle.profiles)
        assertEquals(bookmarks, bundle.bookmarks)
        assertEquals(settings, bundle.settings)
    }

    @Test
    fun fullBackupImportIgnoresUnknownKeysAndNormalisesBlanks() {
        val json = """
            {
              "schemaVersion": 1,
              "appVersion": "aegis-browser/9.9.9",
              "someFutureField": {"nested": true},
              "profiles": [],
              "bookmarks": [
                {"id": "b1", "title": "T", "url": "https://example.test", "folder": "", "createdAt": 1}
              ],
              "settings": {"searchEngineId": "", "toolbarPosition": ""}
            }
        """.trimIndent()

        val bundle = backup.importFullBackupJson(json)
        assertEquals(1, bundle.bookmarks.size)
        assertEquals("blank folder is normalised", BackupManager.DEFAULT_FOLDER, bundle.bookmarks[0].folder)
        assertEquals("blank engine falls back to default", "google", bundle.settings.searchEngineId)
        assertEquals("blank toolbar falls back to default", "BOTTOM", bundle.settings.toolbarPosition)
    }

    @Test
    fun malformedOrUnsupportedBackupsAreRejected() {
        assertFalse(runCatching { backup.importFullBackupJson("") }.isSuccess)
        assertFalse(runCatching { backup.importFullBackupJson("{\"profiles\":") }.isSuccess)
        assertFalse(runCatching { backup.importFullBackupJson("{\"schemaVersion\": 99}") }.isSuccess)

        assertNull(backup.tryImportFullBackupJson("not a backup"))
        assertNotNull(backup.tryImportFullBackupJson("{\"schemaVersion\": 1}"))
    }

    // =====================================================================
    // PageEnhancerScripts — structural assertions
    // =====================================================================

    @Test
    fun readerToggleScriptExposesBothDirections() {
        val script = PageEnhancerScripts.readerModeToggleScript()
        assertTrue(script.contains("__aegisReaderState"))
        assertTrue(script.contains("reader:on"))
        assertTrue(script.contains("reader:off"))
        assertTrue("theme cycle", script.contains("sepia") && script.contains("dark"))
        assertTrue("font controls", script.contains("A+"))
        assertTrue("restores the page", script.contains("restore"))
    }

    @Test
    fun forceDarkScriptAvoidsDoubleInvertingMedia() {
        val enabled = PageEnhancerScripts.forceDarkCssScript(true)
        assertTrue(enabled.contains("invert(1) hue-rotate(180deg)"))
        assertTrue("images are re-inverted", enabled.contains("img"))
        assertTrue("video is re-inverted", enabled.contains("video"))
        assertTrue(enabled.contains("already-dark"))

        val disabled = PageEnhancerScripts.forceDarkCssScript(false)
        assertTrue(disabled.contains("forceDark:off"))
        assertFalse(disabled.contains("hue-rotate"))
    }

    @Test
    fun translateUrlBuildsWrapperLinks() {
        val google = PageEnhancerScripts.pageTranslateUrl("https://example.test/a?b=1")
        assertTrue(google.startsWith("https://translate.google.com/translate?"))
        assertTrue(google.contains("tl=zh-cn"))
        assertTrue(google.contains("u=https%3A%2F%2Fexample.test%2Fa%3Fb%3D1"))

        val bing = PageEnhancerScripts.pageTranslateUrl("https://example.test/", "ja", "bing")
        assertTrue(bing.startsWith("https://www.translatetheweb.com/?"))
        assertTrue(bing.contains("to=ja"))
    }

    @Test
    fun autofillScriptEscapesInjectedValues() {
        val script = PageEnhancerScripts.autofillDetectAndFillScript(
            username = "demo@example.test",
            password = "p\"a\\ss<word>",
        )
        assertTrue(script.contains("\"demo@example.test\""))
        assertFalse("raw password never appears verbatim", script.contains("p\"a\\ss<word>"))
        assertTrue("angle brackets are escaped", script.contains("\\u003c"))
        assertTrue(script.contains("input[type=\\\"password\\\"]"))
    }
}
