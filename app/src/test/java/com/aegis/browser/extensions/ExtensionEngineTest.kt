package com.aegis.browser.extensions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Pure-JVM tests for the extension runtime. No Android framework class is
 * touched: CRX headers, URL parsing, match patterns, manifest / userscript
 * parsing and the generated polyfill are all plain Kotlin.
 */
class ExtensionEngineTest {

    private val chromeId = "cjpalhdlnbpafiamejdnhcphjbkeiagm"
    private val edgeId = "odfafepnkmbhccpbejgmiehpchacaeak"

    // ================================================================ fixtures

    private fun uint32(value: Int): ByteArray = byteArrayOf(
        (value and 0xFF).toByte(),
        ((value ushr 8) and 0xFF).toByte(),
        ((value ushr 16) and 0xFF).toByte(),
        ((value ushr 24) and 0xFF).toByte(),
    )

    /** A minimal, structurally valid ZIP archive. */
    private fun buildZip(vararg entries: Pair<String, String>): ByteArray {
        val buffer = ByteArrayOutputStream()
        ZipOutputStream(buffer).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return buffer.toByteArray()
    }

    private fun buildCrx2(payload: ByteArray, publicKey: ByteArray, signature: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("Cr24".toByteArray(Charsets.US_ASCII))
        out.write(uint32(2))
        out.write(uint32(publicKey.size))
        out.write(uint32(signature.size))
        out.write(publicKey)
        out.write(signature)
        out.write(payload)
        return out.toByteArray()
    }

    private fun buildCrx3(payload: ByteArray, header: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("Cr24".toByteArray(Charsets.US_ASCII))
        out.write(uint32(3))
        out.write(uint32(header.size))
        out.write(header)
        out.write(payload)
        return out.toByteArray()
    }

    private fun createTempDir(): File =
        File(System.getProperty("java.io.tmpdir"), "aegis-ext-test-${System.nanoTime()}").apply { mkdirs() }

    // =================================================================== CRX2

    @Test
    fun crx2HeaderIsStrippedAndPayloadPreserved() {
        val payload = buildZip("manifest.json" to "{\"name\":\"Aegis\"}")
        val publicKey = ByteArray(64) { (it + 1).toByte() }
        val signature = ByteArray(128) { (it + 7).toByte() }

        val parsed = CrxParser.parse(buildCrx2(payload, publicKey, signature))

        assertEquals(2, parsed.version)
        assertTrue(parsed.zipBytes.contentEquals(payload))
        assertTrue(parsed.publicKey!!.contentEquals(publicKey))
        assertTrue(parsed.signature!!.contentEquals(signature))
        assertNull(parsed.crx3Header)
        assertTrue(CrxParser.isZip(parsed.zipBytes))
    }

    @Test
    fun crx2WithEmptyKeyAndSignatureStillParses() {
        val payload = buildZip("a.txt" to "a")
        val parsed = CrxParser.parse(buildCrx2(payload, ByteArray(0), ByteArray(0)))

        assertEquals(2, parsed.version)
        assertEquals(0, parsed.publicKey?.size)
        assertEquals(0, parsed.signature?.size)
        assertTrue(parsed.zipBytes.contentEquals(payload))
    }

    @Test
    fun crx2WithOverlongDeclaredLengthsIsRejected() {
        val payload = buildZip("a.txt" to "a")
        val corrupt = buildCrx2(payload, ByteArray(4), ByteArray(4))
        // Corrupt pubKeyLen so the declared header runs past the buffer.
        uint32(4096).copyInto(corrupt, 8)

        assertThrows(CrxParser.CrxFormatException::class.java) { CrxParser.parse(corrupt) }
    }

    // =================================================================== CRX3

    @Test
    fun crx3HeaderIsSkippedByDeclaredSize() {
        val payload = buildZip("manifest.json" to "{}")
        val header = ByteArray(37) { (it * 3).toByte() }

        val parsed = CrxParser.parse(buildCrx3(payload, header))

        assertEquals(3, parsed.version)
        assertTrue(parsed.zipBytes.contentEquals(payload))
        assertTrue(parsed.crx3Header!!.contentEquals(header))
        assertNull(parsed.publicKey)
        assertNull(parsed.signature)
    }

    @Test
    fun crx3WithZeroLengthHeaderKeepsWholePayload() {
        val payload = buildZip("a.txt" to "a")
        val parsed = CrxParser.parse(buildCrx3(payload, ByteArray(0)))

        assertEquals(3, parsed.version)
        assertEquals(0, parsed.crx3Header?.size)
        assertTrue(parsed.zipBytes.contentEquals(payload))
    }

    @Test
    fun unknownMagicAndVersionsAreRejected() {
        assertFalse(CrxParser.isCrx("PK\u0003\u0004".toByteArray(Charsets.ISO_8859_1)))
        assertThrows(CrxParser.CrxFormatException::class.java) {
            CrxParser.parse("Cr24".toByteArray(Charsets.US_ASCII) + uint32(9) + uint32(0))
        }
        assertThrows(CrxParser.CrxFormatException::class.java) {
            CrxParser.parse(buildZip("a.txt" to "a"))
        }
    }

    @Test
    fun bareZipPassesThroughZipBytes() {
        val zip = buildZip("a.txt" to "a")

        assertTrue(CrxParser.zipBytes(zip).contentEquals(zip))
        assertTrue(CrxParser.isZip(zip))
        assertEquals(listOf("a.txt"), CrxParser.listEntries(zip))
        assertEquals("a", CrxParser.readEntryText(zip, "a.txt"))
        assertNull(CrxParser.readEntryText(zip, "../a.txt"))
    }

    // ============================================================ zip extraction

    @Test
    fun extractZipSafelyWritesEntriesUnderTheDestination() {
        val dest = File(createTempDir(), "out")
        val zip = buildZip("manifest.json" to "{\"name\":\"X\"}", "js/content.js" to "1;")

        val count = CrxParser.extractZipSafely(zip, dest)

        assertEquals(2, count)
        assertEquals("{\"name\":\"X\"}", File(dest, "manifest.json").readText())
        assertEquals("1;", File(File(dest, "js"), "content.js").readText())
        dest.parentFile?.deleteRecursively()
    }

    @Test
    fun extractZipSafelyBlocksZipSlipTraversal() {
        val parent = createTempDir()
        val dest = File(parent, "nested/out")
        val zip = buildZip("../escaped.txt" to "owned")

        assertThrows(SecurityException::class.java) { CrxParser.extractZipSafely(zip, dest) }
        assertFalse(File(parent, "escaped.txt").exists())
        parent.deleteRecursively()
    }

    @Test
    fun extractZipSafelyBlocksAbsoluteEntryNames() {
        val dest = File(createTempDir(), "out")
        val zip = buildZip("/absolute.txt" to "owned")

        assertThrows(SecurityException::class.java) { CrxParser.extractZipSafely(zip, dest) }
        dest.parentFile?.deleteRecursively()
    }

    // ================================================================ store URLs

    @Test
    fun detectsChromeWebStoreDetailUrl() {
        val ref = ExtensionStoreClient.detectStoreUrl(
            "https://chromewebstore.google.com/detail/ublock-origin/$chromeId",
        )

        assertNotNull(ref)
        assertEquals(chromeId, ref!!.extensionId)
        assertEquals(ExtensionStore.CHROME_WEB_STORE, ref.store)
        assertEquals("ublock origin", ref.name)
        assertTrue(ref.canonicalUrl.contains(chromeId))
    }

    @Test
    fun detectsLegacyChromeWebStoreDetailUrl() {
        val ref = ExtensionStoreClient.detectStoreUrl(
            "https://chrome.google.com/webstore/detail/ublock-origin/$chromeId?hl=en",
        )

        assertNotNull(ref)
        assertEquals(chromeId, ref!!.extensionId)
        assertEquals(ExtensionStore.CHROME_WEB_STORE, ref.store)
    }

    @Test
    fun detectsChromeStoreUrlWithoutSlug() {
        val ref = ExtensionStoreClient.detectStoreUrl("https://chromewebstore.google.com/detail/$chromeId")

        assertNotNull(ref)
        assertEquals(chromeId, ref!!.extensionId)
        assertNull(ref.name)
    }

    @Test
    fun detectsEdgeAddonsDetailUrl() {
        val ref = ExtensionStoreClient.detectStoreUrl(
            "https://microsoftedge.microsoft.com/addons/detail/ublock-origin/$edgeId",
        )

        assertNotNull(ref)
        assertEquals(edgeId, ref!!.extensionId)
        assertEquals(ExtensionStore.EDGE_ADDONS, ref.store)
        assertTrue(ref.canonicalUrl.startsWith("https://microsoftedge.microsoft.com/addons/detail/"))
    }

    @Test
    fun rejectsNonStoreUrls() {
        assertNull(ExtensionStoreClient.detectStoreUrl("https://example.com/detail/$chromeId"))
        assertNull(ExtensionStoreClient.detectStoreUrl("https://chromewebstore.google.com/"))
        assertNull(ExtensionStoreClient.detectStoreUrl(""))
        assertNull(ExtensionStoreClient.detectStoreUrl("https://microsoftedge.microsoft.com/extensions"))
    }

    @Test
    fun crxUpdateUrlsMatchStoreContracts() {
        assertEquals(
            "https://clients2.google.com/service/update2/crx?response=redirect" +
                "&prodversion=131.0.6778.200&acceptformat=crx2,crx3&x=id%3D$chromeId%26uc",
            ExtensionStoreClient.buildChromeCrxUrl(chromeId),
        )
        assertEquals(
            "https://edge.microsoft.com/extensionwebstorebase/v1/crx?response=redirect" +
                "&prod=chromiumcrx&prodchannel=&x=id%3D$edgeId%26installsource%3Dondemand%26uc",
            ExtensionStoreClient.buildEdgeCrxUrl(edgeId),
        )
    }

    @Test
    fun resolvesBareIdsAndChromeExtensionUrls() {
        val bare = ExtensionStoreClient.resolveInput(chromeId)
        assertNotNull(bare)
        assertEquals(ExtensionStore.CHROME_WEB_STORE, bare!!.store)

        val edge = ExtensionStoreClient.resolveInput(edgeId, "EDGE_ADDONS")
        assertNotNull(edge)
        assertEquals(ExtensionStore.EDGE_ADDONS, edge!!.store)

        val forExtension = ExtensionStoreClient.resolveInput("chrome-extension://$chromeId/popup.html")
        assertNotNull(forExtension)
        assertEquals(chromeId, forExtension!!.extensionId)

        assertNull(ExtensionStoreClient.resolveInput("not-an-extension"))
        assertTrue(ExtensionStoreClient.isValidExtensionId(chromeId))
        assertFalse(ExtensionStoreClient.isValidExtensionId("cjpalhdlnbpafiamejdnhcphjbkeiag"))
    }

    // ============================================================= match patterns

    @Test
    fun allUrlsMatchesEverythingNavigable() {
        assertTrue(MatchPatternMatcher.matches("<all_urls>", "https://example.com/a"))
        assertTrue(MatchPatternMatcher.matches("<all_urls>", "http://example.com/"))
        assertTrue(MatchPatternMatcher.matches("<all_urls>", "file:///sdcard/a.html"))
        assertFalse(MatchPatternMatcher.matches("<all_urls>", "chrome://settings"))
    }

    @Test
    fun wildcardSubdomainMatchesHostAndChildrenOnly() {
        val pattern = "*://*.domain.com/*"

        assertTrue(MatchPatternMatcher.matches(pattern, "https://domain.com/"))
        assertTrue(MatchPatternMatcher.matches(pattern, "http://deep.sub.domain.com/a/b?c=1"))
        assertFalse(MatchPatternMatcher.matches(pattern, "https://evil-domain.com/"))
        assertFalse(MatchPatternMatcher.matches(pattern, "ftp://domain.com/"))
    }

    @Test
    fun pathGlobsRespectSchemeAndPrefix() {
        val pattern = "https://example.com/path/*"

        assertTrue(MatchPatternMatcher.matches(pattern, "https://example.com/path/deep/x.js"))
        assertFalse(MatchPatternMatcher.matches(pattern, "https://example.com/other"))
        assertFalse(MatchPatternMatcher.matches(pattern, "http://example.com/path/x"))
    }

    @Test
    fun exactHostPatternIgnoresSubdomains() {
        val pattern = "https://example.com/*"

        assertTrue(MatchPatternMatcher.matches(pattern, "https://example.com/"))
        assertFalse(MatchPatternMatcher.matches(pattern, "https://www.example.com/"))
    }

    @Test
    fun excludesAlwaysWin() {
        val include = listOf("*://*.example.com/*")
        val exclude = listOf("*://private.example.com/*")

        assertTrue(MatchPatternMatcher.matchesAny(include, "https://www.example.com/x"))
        assertFalse(MatchPatternMatcher.matchesAny(include, "https://private.example.com/x", exclude))
    }

    @Test
    fun patternValidityIsEnforced() {
        assertTrue(MatchPatternMatcher.isValidPattern("<all_urls>"))
        assertTrue(MatchPatternMatcher.isValidPattern("*://*/*"))
        assertTrue(MatchPatternMatcher.isValidPattern("https://example.com/*"))
        assertFalse(MatchPatternMatcher.isValidPattern("*:/example.com/*"))
        assertFalse(MatchPatternMatcher.isValidPattern("https://ex*ample.com/*"))
        assertFalse(MatchPatternMatcher.isValidPattern("https://example.com"))
    }

    @Test
    fun userscriptGlobsAndRegexesMatch() {
        assertTrue(MatchPatternMatcher.matchesGlob("*", "https://anything.test/x"))
        assertTrue(MatchPatternMatcher.matchesGlob("*://*.example.com/*", "https://a.example.com/x"))
        assertTrue(MatchPatternMatcher.matchesGlob("*example.com*", "https://example.com/a"))
        assertTrue(MatchPatternMatcher.matchesGlob("/news\\.example\\.com/", "https://news.example.com/a"))
        assertFalse(MatchPatternMatcher.matchesGlob("/news\\.example\\.com/", "https://example.com/a"))
    }

    @Test
    fun dnrUrlFiltersFollowAdblockSyntax() {
        assertTrue(MatchPatternMatcher.matchesDnrUrlFilter("||ads.example.com^", "https://ads.example.com/x"))
        assertTrue(MatchPatternMatcher.matchesDnrUrlFilter("||ads.example.com^", "http://sub.ads.example.com/x"))
        assertFalse(MatchPatternMatcher.matchesDnrUrlFilter("||ads.example.com^", "https://notads.example.com/x"))
        assertTrue(MatchPatternMatcher.matchesDnrUrlFilter("/tracker.js", "https://cdn.test/js/tracker.js"))
        assertFalse(MatchPatternMatcher.matchesDnrUrlFilter("/tracker.js", "https://cdn.test/js/app.js"))
    }

    // ================================================================== manifests

    private val mv3Manifest = """
        {
          "manifest_version": 3,
          "name": "__MSG_extName__",
          "version": "2.1.0",
          "description": "__MSG_extDesc__",
          "default_locale": "en",
          "action": { "default_popup": "popup.html" },
          "options_ui": { "page": "options.html" },
          "icons": { "16": "icon16.png", "128": "icon128.png" },
          "permissions": ["storage", "scripting"],
          "host_permissions": ["https://*.example.com/*"],
          "background": { "service_worker": "sw.js" },
          "content_scripts": [
            {
              "matches": ["https://*.example.com/*"],
              "exclude_matches": ["https://private.example.com/*"],
              "js": ["cs.js"],
              "css": ["cs.css"],
              "run_at": "document_start",
              "all_frames": true
            }
          ],
          "web_accessible_resources": [
            { "resources": ["img/*.png", "styles/*.css"], "matches": ["<all_urls>"] }
          ],
          "declarative_net_request": {
            "rule_resources": [
              { "id": "ruleset_1", "enabled": true, "path": "rules.json" },
              { "id": "ruleset_off", "enabled": false, "path": "off.json" }
            ]
          }
        }
    """.trimIndent()

    private val mv3Messages = """
        { "extName": { "message": "Aegis Test Ext" }, "extDesc": { "message": "Blocks things" } }
    """.trimIndent()

    @Test
    fun parsesManifestV3WithLocaleResolution() {
        val manifest = ManifestParser.parseWithLocales(mv3Manifest, mapOf("en" to mv3Messages))

        assertEquals(3, manifest.manifestVersion)
        assertEquals("Aegis Test Ext", manifest.name)
        assertEquals("Blocks things", manifest.description)
        assertEquals("2.1.0", manifest.version)
        assertEquals("en", manifest.defaultLocale)
        assertEquals("popup.html", manifest.defaultPopup)
        assertEquals("options.html", manifest.optionsPage)
        assertEquals("icon128.png", manifest.iconPath)
        assertEquals("sw.js", manifest.backgroundServiceWorker)
        assertEquals(listOf("storage", "scripting"), manifest.permissions)
        assertEquals(listOf("https://*.example.com/*"), manifest.hostPermissions)
        assertEquals(listOf("https://*.example.com/*"), manifest.allHostPatterns)
        assertEquals(listOf("img/*.png", "styles/*.css"), manifest.webAccessibleResources)
        // The disabled ruleset is dropped, the enabled one is kept.
        assertEquals(listOf("rules.json"), manifest.dnrRuleFiles)

        assertEquals(1, manifest.contentScripts.size)
        val spec = manifest.contentScripts.first()
        assertEquals(listOf("https://*.example.com/*"), spec.matches)
        assertEquals(listOf("https://private.example.com/*"), spec.excludeMatches)
        assertEquals(listOf("cs.js"), spec.js)
        assertEquals(listOf("cs.css"), spec.css)
        assertEquals("document_start", spec.runAt)
        assertTrue(spec.allFrames)
        assertFalse(manifest.isUserScript)
    }

    private val mv2Manifest = """
        {
          "manifest_version": 2,
          "name": "Legacy Ext",
          "version": "1.4.2",
          "browser_action": { "default_popup": "popup.html" },
          "permissions": ["storage", "tabs", "https://api.example.com/*"],
          "content_scripts": [ { "matches": ["*://*/*"], "js": ["legacy.js"] } ]
        }
    """.trimIndent()

    @Test
    fun parsesManifestV2BrowserActionAndHostPermissions() {
        val manifest = ManifestParser.parse(mv2Manifest)

        assertEquals(2, manifest.manifestVersion)
        assertEquals("Legacy Ext", manifest.name)
        assertEquals("popup.html", manifest.defaultPopup)
        assertEquals(3, manifest.permissions.size)
        assertEquals(listOf("https://api.example.com/*"), manifest.allHostPatterns)
        assertEquals(1, manifest.contentScripts.size)
        assertEquals("document_idle", manifest.contentScripts.first().runAt)
        assertFalse(manifest.contentScripts.first().allFrames)
        assertTrue(manifest.dnrRuleFiles.isEmpty())
    }

    @Test
    fun pageActionIsUsedWhenBrowserActionIsMissing() {
        val manifest = ManifestParser.parse(
            """{"manifest_version":2,"name":"P","version":"1.0","page_action":{"default_popup":"p.html"}}""",
        )
        assertEquals("p.html", manifest.defaultPopup)
    }

    @Test
    fun unknownMessagesKeepTheirToken() {
        val manifest = ManifestParser.parse(
            """{"manifest_version":3,"name":"__MSG_missing__","version":"1.0"}""",
        )

        assertEquals("__MSG_missing__", manifest.name)
        assertEquals("__MSG_missing__", ManifestParser.resolveMessage("__MSG_missing__", emptyMap()))
        assertTrue(ManifestParser.isMessageReference("__MSG_extName__"))
    }

    @Test
    fun localeMessagesAreFlattenedAndCaseInsensitive() {
        val messages = ManifestParser.parseMessages(mv3Messages)
        assertEquals("Aegis Test Ext", messages["extname"])
        assertEquals("Blocks things", messages["extdesc"])

        val manifest = ManifestParser.parse(
            """{"manifest_version":3,"name":"__MSG_EXTNAME__","version":"1.0"}""",
            messages,
        )
        assertEquals("Aegis Test Ext", manifest.name)
    }

    @Test
    fun preferredLocaleWinsOverFallback() {
        val zh = """{ "extName": { "message": "Aegis 测试扩展" } }"""
        val manifest = ManifestParser.parseWithLocales(
            mv3Manifest,
            mapOf("en" to mv3Messages, "zh_CN" to zh),
            preferredLocales = listOf("zh_CN", "en"),
        )

        assertEquals("Aegis 测试扩展", manifest.name)
        assertEquals("zh_CN", manifest.defaultLocale)
    }

    @Test
    fun malformedManifestYieldsEmptyDefaults() {
        val manifest = ManifestParser.parse("not json at all")

        assertEquals(3, manifest.manifestVersion)
        assertEquals("", manifest.name)
        assertTrue(manifest.contentScripts.isEmpty())
        assertEquals(0, manifest.dnrRules.size)
    }

    @Test
    fun parsesStaticDnrRuleset() {
        val rules = ManifestParser.parseDnrRules(
            """
            [
              { "id": 1, "priority": 1, "action": { "type": "block" }, "condition": { "urlFilter": "||ads.example.com^" } },
              { "id": 2, "priority": 1, "action": { "type": "allow" }, "condition": { "regexFilter": "example\\.com/ok" } },
              { "id": 3, "priority": 1, "action": { "type": "block" }, "condition": {} }
            ]
            """.trimIndent(),
        )

        assertEquals(2, rules.size)
        assertEquals(1, rules[0].id)
        assertEquals("||ads.example.com^", rules[0].urlFilter)
        assertEquals("block", rules[0].actionType)
        assertTrue(rules[0].isBlock)
        assertFalse(rules[0].isRegex)

        assertEquals("allow", rules[1].actionType)
        assertTrue(rules[1].isRegex)
        assertFalse(rules[1].isBlock)
    }

    // ================================================================ userscripts

    private val userScript = """
        // ==UserScript==
        // @name         Aegis Helper
        // @namespace    https://aegis.example
        // @version      2.3.4
        // @description  Adds a banner
        // @match        https://*.example.com/*
        // @include      /https:\/\/news\.example\.com\/.*/
        // @exclude      https://private.example.com/*
        // @run-at       document-idle
        // @grant        GM_setValue
        // @noframes
        // ==/UserScript==

        console.log("hi from userscript");
    """.trimIndent()

    @Test
    fun parsesUserScriptHeader() {
        val script = ManifestParser.parseUserscript(userScript, "fallback")

        assertEquals("Aegis Helper", script.name)
        assertEquals("2.3.4", script.version)
        assertEquals("Adds a banner", script.description)
        assertEquals("https://aegis.example", script.namespace)
        assertEquals(listOf("https://*.example.com/*"), script.matches)
        assertEquals(1, script.includes.size)
        assertEquals(listOf("https://private.example.com/*"), script.excludes)
        assertEquals("document_idle", script.runAt)
        assertEquals(listOf("GM_setValue"), script.grants)
        assertFalse(script.allFrames)
        assertTrue(script.meta.containsKey("@name"))
        assertTrue(script.body.contains("console.log"))
        assertFalse(script.body.contains("==UserScript=="))
        assertTrue(script.allPatterns.contains("https://*.example.com/*"))
    }

    @Test
    fun userScriptWithoutHeaderFallsBackToAllUrls() {
        val script = ManifestParser.parseUserscript("console.log(1);", "Inline Script")

        assertEquals("Inline Script", script.name)
        assertEquals(listOf("<all_urls>"), script.includes)
        assertTrue(script.body.contains("console.log(1)"))
        assertFalse(ManifestParser.isUserScript("console.log(1);"))
    }

    @Test
    fun runAtValuesAreNormalized() {
        assertEquals("document_start", ManifestParser.normalizeRunAt("document-start"))
        assertEquals("document_end", ManifestParser.normalizeRunAt("document-end"))
        assertEquals("document_idle", ManifestParser.normalizeRunAt("document-idle"))
        assertEquals("document_end", ManifestParser.normalizeRunAt("something-else"))
    }

    @Test
    fun userScriptManifestViewReusesTheInstallerPath() {
        val manifest = ParsedManifest.fromUserScript(ManifestParser.parseUserscript(userScript, "fallback"))

        assertTrue(manifest.isUserScript)
        assertEquals("Aegis Helper", manifest.name)
        assertEquals(1, manifest.contentScripts.size)
        assertEquals("document_idle", manifest.contentScripts.first().runAt)
        assertTrue(manifest.contentScripts.first().matches.contains("https://*.example.com/*"))
    }

    // =================================================================== polyfill

    @Test
    fun polyfillInstallsChromeAndGmSurface() {
        val script = ExtensionApiBridge.generateChromePolyfillScript(
            extensionId = chromeId,
            manifestJson = """{"name":"Aegis","version":"1.0"}""",
            i18nMessagesJson = """{"extname":"Aegis"}""",
        )

        assertTrue(script.contains("window.chrome"))
        assertTrue(script.contains("window.browser"))
        assertTrue(script.contains("chromeApi.storage"))
        assertTrue(script.contains("chromeApi.tabs"))
        assertTrue(script.contains("chromeApi.i18n"))
        assertTrue(script.contains("chromeApi.scripting"))
        assertTrue(script.contains("GM_getValue"))
        assertTrue(script.contains("GM_setValue"))
        assertTrue(script.contains("GM_deleteValue"))
        assertTrue(script.contains("GM_addStyle"))
        assertTrue(script.contains("GM_xmlhttpRequest"))
        assertTrue(script.contains(chromeId))
        assertTrue(script.contains("AegisBridge"))

        // The dollar-sign escape must be fully resolved, and the JSON inlined.
        assertFalse(script.contains("§"))
        assertTrue(script.contains("{\"name\":\"Aegis\",\"version\":\"1.0\"}"))
    }

    @Test
    fun polyfillToleratesInvalidJsonInputs() {
        val script = ExtensionApiBridge.generateChromePolyfillScript(chromeId, "not json", "")

        assertTrue(script.contains("var MANIFEST = {};"))
        assertTrue(script.contains("var I18N = {};"))
        assertTrue(script.contains(chromeId))
    }

    @Test
    fun bridgeContractConstantsAreStable() {
        assertEquals("AegisBridge", ExtensionApiBridge.BRIDGE_NAME)
        assertEquals("ext_storage", AegisExtensionBridge.STORAGE_DIR)
        assertEquals("_aegis_messages.json", ExtensionManager.AEGIS_MESSAGES_FILE)
        assertEquals("extensions", ExtensionManager.EXTENSIONS_DIR)
        assertEquals("chrome-extension://", ExtensionManager.EXTENSION_SCHEME)
        assertEquals("main.user.js", ExtensionManager.USERSCRIPT_FILE)
    }
}
