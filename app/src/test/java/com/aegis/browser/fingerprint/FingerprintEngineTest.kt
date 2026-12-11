package com.aegis.browser.fingerprint

import com.aegis.browser.data.model.FingerprintProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests for the fingerprint engine.
 *
 * Nothing here touches the Android framework: presets, the script generator,
 * the Netscape codec and the profile JSON codec are all plain Kotlin, so the
 * suite runs under `testDebugUnitTest` with no device and no Robolectric.
 */
class FingerprintEngineTest {

    private val generator = FingerprintScriptGenerator()
    private val cookieManager = CookieProfileManager()

    private fun profileWith(
        seed: Long = 1_234_567_890L,
        osPreset: String = "ANDROID_CHROME",
        id: String = "test-profile",
        canvasMode: String = FingerprintMode.CANVAS_NOISE,
        webglMode: String = FingerprintMode.WEBGL_NOISE,
        audioMode: String = FingerprintMode.AUDIO_NOISE,
        webrtcMode: String = FingerprintMode.WEBRTC_DISABLED,
        webrtcPublicIp: String = "",
        clientRectsNoise: Boolean = true,
        fontsMasking: Boolean = true,
    ): FingerprintProfile = FingerprintPresets.buildProfile(
        preset = FingerprintPresets.presetFor(osPreset),
        id = id,
        name = "Test profile",
        seed = seed,
    ).copy(
        canvasMode = canvasMode,
        webglMode = webglMode,
        audioMode = audioMode,
        webrtcMode = webrtcMode,
        webrtcPublicIp = webrtcPublicIp,
        clientRectsNoise = clientRectsNoise,
        fontsMasking = fontsMasking,
    )

    private fun noiseSeedIn(script: String): String {
        val match = Regex("\"noiseSeed\":(\\d+)").find(script)
        assertNotNull("script must carry an embedded noiseSeed", match)
        return requireNotNull(match).groupValues[1]
    }

    // ------------------------------------------------------------------
    // Presets
    // ------------------------------------------------------------------

    @Test
    fun defaultProfileSatisfiesTheDocumentedContract() {
        val profile = FingerprintPresets.createDefaultProfile()

        assertEquals("default-profile", profile.id)
        assertTrue(profile.isDefault)
        assertEquals("Default", profile.groupName)
        assertEquals("ANDROID_CHROME", profile.osPreset)
        assertEquals(FingerprintPresets.DEFAULT_SEED, profile.seed)
        assertEquals(FingerprintPreset.ANDROID_CHROME.userAgent, profile.userAgent)
        assertEquals("NOISE", profile.canvasMode)
        assertEquals("DISABLED", profile.webrtcMode)
        assertEquals("[]", profile.cookiesJson)

        // Deterministic: two calls describe the exact same virtual device.
        val other = FingerprintPresets.createDefaultProfile()
        assertEquals(profile.seed, other.seed)
        assertEquals(profile.userAgent, other.userAgent)
        assertEquals(profile.screenWidth, other.screenWidth)
    }

    @Test
    fun everyPresetIsCoherentAndDistinct() {
        val presets = FingerprintPresets.all()
        assertEquals(6, presets.size)

        val userAgents = presets.map { it.userAgent }.toSet()
        assertEquals("presets must not share a user agent", presets.size, userAgents.size)

        presets.forEach { preset ->
            assertTrue(preset.userAgent.startsWith("Mozilla/5.0 "))
            assertTrue("platform for " + preset.key, preset.platform.isNotBlank())
            assertTrue(preset.screenWidth > 0 && preset.screenHeight > 0)
            assertTrue(preset.devicePixelRatio > 0f)
            assertTrue(preset.hardwareConcurrency >= 2)
            assertTrue(preset.deviceMemory >= 2)
            assertTrue(preset.webglVendor.isNotBlank())
            assertTrue(preset.webglRenderer.isNotBlank())
            assertTrue(preset.fonts.isNotEmpty())
            assertTrue(preset.acceptLanguage.isNotBlank())
            assertTrue(preset.timezone.isNotBlank())
            assertEquals(preset.userAgent.removePrefix("Mozilla/"), preset.appVersion)
        }

        // Client Hints are only meaningful for the Chromium-family presets.
        assertTrue(FingerprintPreset.ANDROID_CHROME.uaBrands.isNotEmpty())
        assertTrue(FingerprintPreset.WINDOWS_EDGE.uaBrands.any { it.first == "Microsoft Edge" })
        assertTrue(FingerprintPreset.IOS_SAFARI.uaBrands.isEmpty())
    }

    @Test
    fun randomProfileHonoursTheRequestedPreset() {
        val profile = FingerprintPresets.createRandomProfile(
            name = "Edge Box",
            osPreset = "WINDOWS_EDGE",
            groupName = "Work",
        )

        assertEquals("WINDOWS_EDGE", profile.osPreset)
        assertEquals("Work", profile.groupName)
        assertEquals("Edge Box", profile.name)
        assertEquals(FingerprintPreset.WINDOWS_EDGE.userAgent, profile.userAgent)
        assertEquals("Win32", profile.platform)
        assertFalse(profile.isDefault)
        assertTrue(profile.userAgent.contains("Edg/"))
        assertTrue(profile.id.startsWith("profile-"))
    }

    @Test
    fun presetLookupIsCaseInsensitiveAndFallsBack() {
        assertEquals(FingerprintPreset.MACOS_CHROME, FingerprintPresets.presetFor("macos_chrome"))
        assertEquals(FingerprintPreset.MACOS_CHROME, FingerprintPresets.presetFor("  MacOS_Chrome "))
        assertEquals(FingerprintPresets.fallback, FingerprintPresets.presetFor("BEOS_MOSAIC"))
        assertEquals(FingerprintPresets.fallback, FingerprintPresets.presetFor(null))
    }

    // ------------------------------------------------------------------
    // Determinism
    // ------------------------------------------------------------------

    @Test
    fun noiseSeedIsStableAndFitsIn32Bits() {
        val seed = 987_654_321L
        val first = FingerprintScriptGenerator.noiseSeedFor(seed)
        val second = FingerprintScriptGenerator.noiseSeedFor(seed)

        assertEquals(first, second)
        assertTrue(first in 0 until 0x1_0000_0000L)
        assertNotEquals(first, FingerprintScriptGenerator.noiseSeedFor(seed + 1))
    }

    @Test
    fun sameSeedProducesByteIdenticalScripts() {
        val a = profileWith(seed = 4_242_424_242L, id = "profile-a")
        val b = profileWith(seed = 4_242_424_242L, id = "profile-b")

        val first = generator.generateDocumentStartScript(a)
        val second = generator.generateDocumentStartScript(b)
        val third = generator.generateDocumentStartScript(a)

        // Identity (id/name/timestamps) is not part of the payload, so two rows
        // describing the same virtual device must produce the same bytes.
        assertEquals(first, second)
        assertEquals(first, third)
    }

    @Test
    fun differentSeedsProduceDifferentNoiseSeeds() {
        val a = generator.generateDocumentStartScript(profileWith(seed = 11L, id = "a"))
        val b = generator.generateDocumentStartScript(profileWith(seed = 12L, id = "b"))

        assertNotEquals(a, b)
        assertNotEquals(noiseSeedIn(a), noiseSeedIn(b))
    }

    @Test
    fun scriptIsASelfExecutingIifeWithSeededPrng() {
        val script = generator.generateDocumentStartScript(profileWith())

        assertTrue(script.startsWith("(function () {"))
        assertTrue(script.trimEnd().endsWith("})();"))
        assertTrue(script.contains("function mulberry32(a)"))
        assertTrue(script.contains("var CFG = ("))
        // Stealth wrapper must keep spoofed natives looking native.
        assertTrue(script.contains("[native code]"))
        assertTrue(script.contains("Function.prototype.toString"))
    }

    // ------------------------------------------------------------------
    // WebRTC branches
    // ------------------------------------------------------------------

    @Test
    fun webrtcDisabledSwallowsCandidates() {
        val disabled = generator.generateDocumentStartScript(
            profileWith(webrtcMode = FingerprintMode.WEBRTC_DISABLED),
        )
        val real = generator.generateDocumentStartScript(
            profileWith(webrtcMode = FingerprintMode.WEBRTC_REAL),
        )

        assertTrue(disabled.contains("\"webrtcMode\":\"DISABLED\""))
        assertTrue(disabled.contains("rtcDrop"))
        assertTrue(disabled.contains("iceServers: []"))

        // REAL is "hands off": no patch block at all, and the payload differs.
        assertTrue(real.contains("\"webrtcMode\":\"REAL\""))
        assertFalse(real.contains("rtcDrop"))
        assertFalse(real.contains("scrubSdp"))
        assertNotEquals(disabled, real)
    }

    @Test
    fun webrtcAlteredRewritesCandidatesToThePublicIp() {
        val altered = generator.generateDocumentStartScript(
            profileWith(
                webrtcMode = FingerprintMode.WEBRTC_ALTERED,
                webrtcPublicIp = "203.0.113.42",
            ),
        )

        assertTrue(altered.contains("\"webrtcMode\":\"ALTERED\""))
        assertTrue(altered.contains("\"webrtcPublicIp\":\"203.0.113.42\""))
        assertTrue(altered.contains("scrubSdp"))
        assertTrue(altered.contains("rewriteIp"))
        assertFalse(altered.contains("rtcDrop"))
    }

    // ------------------------------------------------------------------
    // Canvas / WebGL / Audio modes
    // ------------------------------------------------------------------

    @Test
    fun canvasModesProduceDistinctPayloads() {
        val noise = generator.generateDocumentStartScript(
            profileWith(canvasMode = FingerprintMode.CANVAS_NOISE),
        )
        val block = generator.generateDocumentStartScript(
            profileWith(canvasMode = FingerprintMode.CANVAS_BLOCK),
        )
        val off = generator.generateDocumentStartScript(
            profileWith(canvasMode = FingerprintMode.CANVAS_OFF),
        )

        assertTrue(noise.contains("\"canvasMode\":\"NOISE\""))
        assertTrue(noise.contains("cnvPerturb"))
        assertTrue(noise.contains("HTMLCanvasElement.prototype"))
        assertFalse(noise.contains("BLANK_PNG"))

        assertTrue(block.contains("\"canvasMode\":\"BLOCK\""))
        assertTrue(block.contains("BLANK_PNG"))
        assertFalse(block.contains("cnvPerturb"))

        // OFF must leave the surface completely untouched.
        assertTrue(off.contains("\"canvasMode\":\"OFF\""))
        assertFalse(off.contains("cnvPerturb"))
        assertFalse(off.contains("BLANK_PNG"))
        assertNotEquals(noise, block)
        assertNotEquals(noise, off)
    }

    @Test
    fun webglModesSpoofVendorAndRenderer() {
        val noise = generator.generateDocumentStartScript(
            profileWith(osPreset = "WINDOWS_CHROME", webglMode = FingerprintMode.WEBGL_NOISE),
        )
        val block = generator.generateDocumentStartScript(
            profileWith(osPreset = "WINDOWS_CHROME", webglMode = FingerprintMode.WEBGL_BLOCK),
        )
        val off = generator.generateDocumentStartScript(
            profileWith(osPreset = "WINDOWS_CHROME", webglMode = FingerprintMode.WEBGL_OFF),
        )

        assertTrue(noise.contains("glPatchNoise"))
        assertTrue(noise.contains("37445"))
        assertTrue(noise.contains("37446"))
        assertTrue(noise.contains(FingerprintPreset.WINDOWS_CHROME.webglVendor))
        assertTrue(noise.contains("WebGL2RenderingContext"))

        assertTrue(block.contains("glPatchBlock"))
        assertFalse(block.contains("glPatchNoise"))

        assertFalse(off.contains("glPatchNoise"))
        assertFalse(off.contains("glPatchBlock"))
    }

    @Test
    fun audioSpoofIsOptionalButNoisyWhenEnabled() {
        val noise = generator.generateDocumentStartScript(
            profileWith(audioMode = FingerprintMode.AUDIO_NOISE),
        )
        val off = generator.generateDocumentStartScript(
            profileWith(audioMode = FingerprintMode.AUDIO_OFF),
        )

        assertTrue(noise.contains("getChannelData"))
        assertTrue(noise.contains("getFloatFrequencyData"))
        assertTrue(noise.contains("AudioBuffer"))

        assertFalse(off.contains("getFloatFrequencyData"))
        assertNotEquals(noise, off)
    }

    // ------------------------------------------------------------------
    // navigator / screen / timezone / misc layers
    // ------------------------------------------------------------------

    @Test
    fun navigatorAndScreenAreSpoofedFromTheProfile() {
        val script = generator.generateDocumentStartScript(profileWith(osPreset = "MACOS_CHROME"))

        assertTrue(script.contains("\"platform\":\"MacIntel\""))
        assertTrue(script.contains("devicePixelRatio"))
        assertTrue(script.contains("\"dpr\":2.0"))
        assertTrue(script.contains("hardwareConcurrency"))
        assertTrue(script.contains("deviceMemory"))
        assertTrue(script.contains("webdriver"))
        assertTrue(script.contains("userAgentData"))
        assertTrue(script.contains("getHighEntropyValues"))
        assertTrue(script.contains(FingerprintPreset.MACOS_CHROME.webglVendor))
        assertTrue(script.contains("\"screen\""))
        assertTrue(script.contains("\"colorDepth\":24"))
        assertTrue(script.contains("\"availHeight\""))
    }

    @Test
    fun timezoneOffsetIsDerivedFromIanaZone() {
        assertEquals(-480, FingerprintScriptGenerator.timezoneOffsetMinutes("Asia/Shanghai"))
        assertEquals(300, FingerprintScriptGenerator.timezoneOffsetMinutes("America/New_York"))
        assertEquals(0, FingerprintScriptGenerator.timezoneOffsetMinutes("Europe/London"))
        assertEquals(0, FingerprintScriptGenerator.timezoneOffsetMinutes("Mars/Olympus_Mons"))

        val script = generator.generateDocumentStartScript(profileWith())
        assertTrue(script.contains("\"timezoneOffsetMinutes\":-480"))
        assertTrue(script.contains("getTimezoneOffset"))
        assertTrue(script.contains("resolvedOptions"))
        assertTrue(script.contains("Intl.DateTimeFormat"))
    }

    @Test
    fun optionalLayersCanBeDisabled() {
        val enabled = generator.generateDocumentStartScript(profileWith())
        val disabled = generator.generateDocumentStartScript(
            profileWith(clientRectsNoise = false, fontsMasking = false),
        )

        assertTrue(enabled.contains("rectNoise"))
        assertTrue(enabled.contains("FONT_ALLOW"))
        assertTrue(enabled.contains("getBoundingClientRect"))
        assertTrue(enabled.contains("getClientRects"))

        assertFalse(disabled.contains("rectNoise"))
        assertFalse(disabled.contains("FONT_ALLOW"))
        assertNotEquals(enabled, disabled)
    }

    @Test
    fun batteryAndMediaDevicesAreSpoofed() {
        val script = generator.generateDocumentStartScript(profileWith())

        assertTrue(script.contains("getBattery"))
        assertTrue(script.contains("\"charging\""))
        assertTrue(script.contains("enumerateDevices"))
        assertTrue(script.contains("audioinput"))
        assertTrue(script.contains("videoinput"))
    }

    @Test
    fun languagesAreParsedFromTheAcceptLanguageHeader() {
        assertEquals(
            listOf("zh-CN", "zh", "en"),
            FingerprintScriptGenerator.parseLanguages("zh-CN,zh;q=0.9,en;q=0.8"),
        )
        assertEquals(listOf("en-US"), FingerprintScriptGenerator.parseLanguages(""))

        val script = generator.generateDocumentStartScript(profileWith())
        assertTrue(script.contains("\"languages\":[\"zh-CN\",\"zh\",\"en\"]"))
        assertTrue(script.contains("\"language\":\"zh-CN\""))
    }

    // ------------------------------------------------------------------
    // Netscape cookie conversion
    // ------------------------------------------------------------------

    @Test
    fun netscapeConversionRoundTripsEveryField() {
        val original = listOf(
            CookieRecord(
                name = "session_id",
                value = "abc123",
                domain = "example.test",
                path = "/",
                expires = 1_767_225_600L,
                secure = true,
                httpOnly = true,
                session = false,
            ),
            CookieRecord(
                name = "theme",
                value = "dark",
                domain = ".example.test",
                path = "/app",
                expires = 0L,
                secure = false,
                httpOnly = false,
                session = true,
            ),
        )

        val json = CookieProfileManager.encode(original)
        val netscape = cookieManager.exportNetscapeCookies(json)

        assertTrue(netscape.startsWith("# Netscape HTTP Cookie File"))
        assertTrue(
            netscape.contains(
                "#HttpOnly_example.test\tFALSE\t/\tTRUE\t1767225600\tsession_id\tabc123",
            ),
        )
        assertTrue(netscape.contains(".example.test\tTRUE\t/app\tFALSE\t0\ttheme\tdark"))

        val restored = CookieProfileManager.decode(cookieManager.importNetscapeCookies(netscape))
        assertEquals(original, restored)
        assertTrue(restored[0].httpOnly)
        assertFalse(restored[0].session)
        assertFalse(restored[1].hostOnly)
    }

    @Test
    fun netscapeImportIgnoresCommentsAndJunk() {
        val text = buildString {
            appendLine("# HTTP Cookie File")
            appendLine()
            appendLine("not-a-cookie-line")
            appendLine("#HttpOnly_.example.test\tTRUE\t/\tTRUE\t1767225600\ttoken\tv=1")
            appendLine("example.test\tFALSE\t/\tFALSE\t0\tplain\tvalue")
        }

        val parsed = CookieProfileManager.decode(cookieManager.importNetscapeCookies(text))

        assertEquals(2, parsed.size)
        assertEquals("token", parsed[0].name)
        assertEquals("v=1", parsed[0].value)
        assertTrue(parsed[0].httpOnly)
        assertEquals(".example.test", parsed[0].domain)
        assertEquals("plain", parsed[1].name)
        assertTrue(parsed[1].session)
    }

    @Test
    fun cookieHeaderParsingSplitsPairsAndKeepsValuesIntact() {
        val records = CookieProfileManager.parseCookieHeader(
            "a=1; b=two=three; ; broken",
            host = "example.test",
        )

        assertEquals(2, records.size)
        assertEquals("a", records[0].name)
        assertEquals("1", records[0].value)
        assertEquals("b", records[1].name)
        assertEquals("two=three", records[1].value)
        assertEquals("example.test", records[1].domain)
    }

    // ------------------------------------------------------------------
    // Profile JSON export / import
    // ------------------------------------------------------------------

    @Test
    fun profilesJsonRoundTrips() {
        val profiles = listOf(
            FingerprintPresets.createDefaultProfile(),
            FingerprintPresets.buildProfile(
                preset = FingerprintPreset.LINUX_CHROME,
                id = "profile-linux",
                name = "Linux box",
                seed = 7L,
            ),
        )

        val json = ProfileManager.exportProfilesJson(profiles)
        assertTrue(json.contains("\"default-profile\""))

        val restored = ProfileManager.importProfilesJson(json)
        assertEquals(profiles, restored)
        assertTrue(restored[0].isDefault)
        assertFalse(restored[1].isDefault)
    }

    @Test
    fun profileImportDropsInvalidRowsAndDedupesIds() {
        val valid = FingerprintPresets.buildProfile(
            preset = FingerprintPreset.WINDOWS_CHROME,
            id = "dup",
            name = "First",
            seed = 1L,
            isDefault = true,
        )
        val duplicate = valid.copy(name = "Second", isDefault = true)
        val broken = valid.copy(id = "broken", userAgent = "")
        val secondDefault = valid.copy(id = "other", name = "Other", isDefault = true)

        val json = ProfileManager.exportProfilesJson(listOf(valid, duplicate, broken, secondDefault))
        val restored = ProfileManager.importProfilesJson(json)

        assertEquals(2, restored.size)
        assertEquals("First", restored[0].name)
        assertEquals(1, restored.count { it.isDefault })
    }

    @Test
    fun profileImportIsTotalOnGarbage() {
        assertTrue(ProfileManager.importProfilesJson("").isEmpty())
        assertTrue(ProfileManager.importProfilesJson("not json at all").isEmpty())
        assertTrue(ProfileManager.importProfilesJson("{}").isEmpty())
        assertTrue(ProfileManager.importProfilesJson("[{\"id\":\"x\"}]").isEmpty())
    }

    @Test
    fun exportedProfilesAreUsableForScriptGeneration() {
        val json = ProfileManager.exportProfilesJson(listOf(profileWith(seed = 99L, id = "round-trip")))
        val restored = ProfileManager.importProfilesJson(json).single()

        assertEquals(
            generator.generateDocumentStartScript(profileWith(seed = 99L, id = "round-trip")),
            generator.generateDocumentStartScript(restored),
        )
    }
}
