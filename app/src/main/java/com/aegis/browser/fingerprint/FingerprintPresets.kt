package com.aegis.browser.fingerprint

import com.aegis.browser.data.model.FingerprintProfile
import java.util.UUID
import kotlin.random.Random

/**
 * Curated "virtual device" presets.
 *
 * Every preset is a coherent bundle: the user agent, the `platform` string,
 * the Client Hints identity, the screen metrics and the WebGL strings all
 * describe the *same* machine. Mixing those across presets is the single most
 * reliable way to get flagged, so they are kept together here and never
 * composed ad hoc.
 *
 * Values are realistic as of Chrome 131 / Safari 17.6 / Edge 131 and are
 * entirely synthetic descriptors — no real device is impersonated.
 */
enum class FingerprintPreset(
    val userAgent: String,
    val platform: String,
    val acceptLanguage: String,
    val timezone: String,
    val screenWidth: Int,
    val screenHeight: Int,
    val devicePixelRatio: Float,
    val hardwareConcurrency: Int,
    val deviceMemory: Int,
    val webglVendor: String,
    val webglRenderer: String,
    val uaPlatform: String,
    val uaPlatformVersion: String,
    val uaArchitecture: String,
    val uaModel: String,
    val uaBrands: List<Pair<String, String>>,
    val uaFullVersion: String,
    val mobile: Boolean,
    val maxTouchPoints: Int,
    val fonts: List<String>,
) {

    ANDROID_CHROME(
        userAgent = "Mozilla/5.0 (Linux; Android 14; Pixel 8 Pro Build/AP2A.240905.003) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
        platform = "Linux armv8l",
        acceptLanguage = "zh-CN,zh;q=0.9,en;q=0.8",
        timezone = "Asia/Shanghai",
        screenWidth = 412,
        screenHeight = 915,
        devicePixelRatio = 2.625f,
        hardwareConcurrency = 8,
        deviceMemory = 8,
        webglVendor = "Qualcomm",
        webglRenderer = "Adreno (TM) 750",
        uaPlatform = "Android",
        uaPlatformVersion = "14.0.0",
        uaArchitecture = "",
        uaModel = "Pixel 8 Pro",
        uaBrands = listOf(
            "Chromium" to "131",
            "Google Chrome" to "131",
            "Not_A Brand" to "24",
        ),
        uaFullVersion = "131.0.6778.104",
        mobile = true,
        maxTouchPoints = 5,
        fonts = listOf("roboto", "noto sans", "noto serif", "droid sans", "cutive mono"),
    ),

    IOS_SAFARI(
        userAgent = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_6 like Mac OS X) " +
            "AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.6 Mobile/15E148 Safari/604.1",
        platform = "iPhone",
        acceptLanguage = "zh-CN,zh-Hans;q=0.9,en;q=0.8",
        timezone = "Asia/Shanghai",
        screenWidth = 393,
        screenHeight = 852,
        devicePixelRatio = 3.0f,
        hardwareConcurrency = 6,
        deviceMemory = 4,
        webglVendor = "Apple Inc.",
        webglRenderer = "Apple GPU",
        uaPlatform = "iOS",
        uaPlatformVersion = "17.6.0",
        uaArchitecture = "arm",
        uaModel = "iPhone",
        uaBrands = emptyList(),
        uaFullVersion = "",
        mobile = true,
        maxTouchPoints = 5,
        fonts = listOf("helvetica", "sf pro", "sf ui", "times", "courier", "menlo"),
    ),

    WINDOWS_CHROME(
        userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
        platform = "Win32",
        acceptLanguage = "en-US,en;q=0.9",
        timezone = "America/New_York",
        screenWidth = 1920,
        screenHeight = 1080,
        devicePixelRatio = 1.0f,
        hardwareConcurrency = 16,
        deviceMemory = 8,
        webglVendor = "Google Inc. (NVIDIA)",
        webglRenderer = "ANGLE (NVIDIA, NVIDIA GeForce RTX 3060 Direct3D11 vs_5_0 ps_5_0, D3D11)",
        uaPlatform = "Windows",
        uaPlatformVersion = "15.0.0",
        uaArchitecture = "x86",
        uaModel = "",
        uaBrands = listOf(
            "Chromium" to "131",
            "Google Chrome" to "131",
            "Not_A Brand" to "24",
        ),
        uaFullVersion = "131.0.6778.104",
        mobile = false,
        maxTouchPoints = 0,
        fonts = listOf(
            "arial", "calibri", "segoe ui", "times new roman", "tahoma",
            "verdana", "courier new", "consolas",
        ),
    ),

    WINDOWS_EDGE(
        userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36 Edg/131.0.0.0",
        platform = "Win32",
        acceptLanguage = "en-US,en;q=0.9",
        timezone = "America/Chicago",
        screenWidth = 2560,
        screenHeight = 1440,
        devicePixelRatio = 1.25f,
        hardwareConcurrency = 12,
        deviceMemory = 8,
        webglVendor = "Google Inc. (Intel)",
        webglRenderer = "ANGLE (Intel, Intel(R) UHD Graphics 770 Direct3D11 vs_5_0 ps_5_0, D3D11)",
        uaPlatform = "Windows",
        uaPlatformVersion = "15.0.0",
        uaArchitecture = "x86",
        uaModel = "",
        uaBrands = listOf(
            "Chromium" to "131",
            "Microsoft Edge" to "131",
            "Not_A Brand" to "24",
        ),
        uaFullVersion = "131.0.2903.86",
        mobile = false,
        maxTouchPoints = 10,
        fonts = listOf(
            "arial", "calibri", "segoe ui", "times new roman", "tahoma",
            "verdana", "courier new", "candara",
        ),
    ),

    MACOS_CHROME(
        userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
        platform = "MacIntel",
        acceptLanguage = "en-US,en;q=0.9",
        timezone = "America/Los_Angeles",
        screenWidth = 1512,
        screenHeight = 982,
        devicePixelRatio = 2.0f,
        hardwareConcurrency = 10,
        deviceMemory = 8,
        webglVendor = "Google Inc. (Apple)",
        webglRenderer = "ANGLE (Apple, ANGLE Metal Renderer: Apple M2, Unspecified Version)",
        uaPlatform = "macOS",
        uaPlatformVersion = "14.2.1",
        uaArchitecture = "arm",
        uaModel = "",
        uaBrands = listOf(
            "Chromium" to "131",
            "Google Chrome" to "131",
            "Not_A Brand" to "24",
        ),
        uaFullVersion = "131.0.6778.104",
        mobile = false,
        maxTouchPoints = 0,
        fonts = listOf(
            "helvetica", "sf pro", "sf ui", "menlo", "times", "arial",
            "courier", "monaco",
        ),
    ),

    LINUX_CHROME(
        userAgent = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
        platform = "Linux x86_64",
        acceptLanguage = "en-US,en;q=0.9",
        timezone = "Europe/Berlin",
        screenWidth = 1920,
        screenHeight = 1080,
        devicePixelRatio = 1.0f,
        hardwareConcurrency = 8,
        deviceMemory = 8,
        webglVendor = "Google Inc. (Intel)",
        webglRenderer = "ANGLE (Intel, Mesa Intel(R) UHD Graphics 620 (KBL GT2), OpenGL 4.6)",
        uaPlatform = "Linux",
        uaPlatformVersion = "6.5.0",
        uaArchitecture = "x86",
        uaModel = "",
        uaBrands = listOf(
            "Chromium" to "131",
            "Google Chrome" to "131",
            "Not_A Brand" to "24",
        ),
        uaFullVersion = "131.0.6778.104",
        mobile = false,
        maxTouchPoints = 0,
        fonts = listOf(
            "dejavu sans", "dejavu serif", "liberation sans", "cantarell",
            "ubuntu", "noto sans",
        ),
    ),
    ;

    /** Stable identifier persisted in [FingerprintProfile.osPreset]. */
    val key: String get() = name

    /** `navigator.appVersion` is the user agent with the `Mozilla/` prefix stripped. */
    val appVersion: String get() = userAgent.removePrefix("Mozilla/")

    /** Height left for page content once the OS status bar is accounted for. */
    val availHeight: Int get() = if (mobile) (screenHeight - 56).coerceAtLeast(320) else screenHeight - 40

    /** Width left for page content; identical to [screenWidth] everywhere today. */
    val availWidth: Int get() = screenWidth
}

/**
 * Factories for [FingerprintProfile] rows.
 *
 * Keeping this in one place means the UI, the browser worker and the tests all
 * agree on what a "default" or "random" profile looks like.
 */
object FingerprintPresets {

    /** Canonical id of the singleton default profile. */
    const val DEFAULT_PROFILE_ID: String = "default-profile"

    /** Fixed seed so the default profile fingerprints identically on every device. */
    const val DEFAULT_SEED: Long = 0x5EED0BEEFL

    /** Fallback when a persisted `osPreset` no longer maps to an enum entry. */
    val fallback: FingerprintPreset = FingerprintPreset.ANDROID_CHROME

    /** All presets, in declaration order. */
    fun all(): List<FingerprintPreset> = FingerprintPreset.entries

    /** Resolve a persisted `osPreset` string, tolerating case and stray whitespace. */
    fun presetFor(osPreset: String?): FingerprintPreset =
        FingerprintPreset.entries.firstOrNull { it.key.equals(osPreset?.trim(), ignoreCase = true) }
            ?: fallback

    /**
     * The one profile that always exists. Deterministic seed, deterministic
     * fingerprint, `isDefault = true`.
     */
    fun createDefaultProfile(): FingerprintProfile =
        buildProfile(
            preset = FingerprintPreset.ANDROID_CHROME,
            id = DEFAULT_PROFILE_ID,
            name = "Default Profile",
            groupName = "Default",
            seed = DEFAULT_SEED,
            isDefault = true,
        )

    /**
     * A new virtual device seeded from [Random.nextLong], with light, plausible
     * jitter so two "random" profiles never look like carbon copies.
     */
    fun createRandomProfile(
        name: String,
        osPreset: String = "ANDROID_CHROME",
        groupName: String = "Default",
    ): FingerprintProfile {
        val preset = presetFor(osPreset)
        val seed = Random.nextLong()
        val random = Random(seed)
        return buildProfile(
            preset = preset,
            id = newProfileId(),
            name = name.ifBlank { "Profile " + newProfileId().takeLast(4) },
            groupName = groupName.ifBlank { "Default" },
            seed = seed,
            isDefault = false,
        ).copy(
            hardwareConcurrency = jitteredCores(preset, random),
            deviceMemory = jitteredMemory(preset, random),
        )
    }

    /** Build a profile straight from a preset with an explicit seed/id. */
    fun buildProfile(
        preset: FingerprintPreset,
        id: String,
        name: String,
        groupName: String = "Default",
        seed: Long,
        isDefault: Boolean = false,
        notes: String = "",
    ): FingerprintProfile {
        val now = System.currentTimeMillis()
        return FingerprintProfile(
            id = id,
            name = name,
            groupName = groupName.ifBlank { "Default" },
            notes = notes,
            seed = seed,
            isDefault = isDefault,
            osPreset = preset.key,
            userAgent = preset.userAgent,
            platform = preset.platform,
            acceptLanguage = preset.acceptLanguage,
            timezone = preset.timezone,
            screenWidth = preset.screenWidth,
            screenHeight = preset.screenHeight,
            devicePixelRatio = preset.devicePixelRatio,
            hardwareConcurrency = preset.hardwareConcurrency,
            deviceMemory = preset.deviceMemory,
            canvasMode = FingerprintMode.CANVAS_NOISE,
            webglMode = FingerprintMode.WEBGL_NOISE,
            webglVendor = preset.webglVendor,
            webglRenderer = preset.webglRenderer,
            audioMode = FingerprintMode.AUDIO_NOISE,
            webrtcMode = FingerprintMode.WEBRTC_DISABLED,
            webrtcPublicIp = "",
            clientRectsNoise = true,
            fontsMasking = true,
            batterySpoof = true,
            mediaDevicesSpoof = true,
            doNotTrack = true,
            proxyType = ProxyEngine.TYPE_DIRECT,
            cookiesJson = "[]",
            createdAt = now,
            updatedAt = now,
        )
    }

    /** `profile-<uuid>` helper shared by every creation path. */
    fun newProfileId(): String = "profile-" + UUID.randomUUID().toString()

    private fun jitteredCores(preset: FingerprintPreset, random: Random): Int {
        val pool = if (preset.mobile) listOf(4, 6, 8) else listOf(4, 8, 12, 16)
        return if (pool.isEmpty()) preset.hardwareConcurrency else pool[random.nextInt(pool.size)]
    }

    private fun jitteredMemory(preset: FingerprintPreset, random: Random): Int {
        val pool = if (preset.mobile) listOf(4, 6, 8) else listOf(4, 8, 16)
        return pool[random.nextInt(pool.size)]
    }
}

/** Canonical string constants for the per-layer spoof modes. */
object FingerprintMode {
    const val CANVAS_NOISE: String = "NOISE"
    const val CANVAS_BLOCK: String = "BLOCK"
    const val CANVAS_OFF: String = "OFF"

    const val WEBGL_NOISE: String = "NOISE"
    const val WEBGL_BLOCK: String = "BLOCK"
    const val WEBGL_OFF: String = "OFF"

    const val AUDIO_NOISE: String = "NOISE"
    const val AUDIO_OFF: String = "OFF"

    const val WEBRTC_DISABLED: String = "DISABLED"
    const val WEBRTC_ALTERED: String = "ALTERED"
    const val WEBRTC_REAL: String = "REAL"
}
