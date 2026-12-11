package com.aegis.browser.fingerprint

import com.aegis.browser.data.model.FingerprintProfile
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.random.Random

/**
 * Builds the `document-start` injection payload for one [FingerprintProfile].
 *
 * ## Why a generated script and not a static asset
 * Every layer that gets spoofed needs per-profile values *and* per-profile
 * noise. Shipping one static JS file would make every profile share the same
 * canvas hash. Instead the payload is assembled from the profile, with a
 * Mulberry32 PRNG seeded from `profile.seed` so the *noise itself* is stable:
 * the same profile produces byte-identical hashes across sessions and devices,
 * while two profiles never collide.
 *
 * ## Determinism contract
 * `generateDocumentStartScript(p)` is a pure function of `p`. Same profile in,
 * byte-identical string out — this is asserted by `FingerprintEngineTest`.
 *
 * ## Layering
 * The payload is a single IIFE that installs, in order: navigator + Client
 * Hints, screen + DPR, canvas, WebGL/WebGL2, audio, WebRTC, timezone,
 * ClientRects, font enumeration, battery, media devices. Each layer is
 * independently guarded by try/catch so one hostile page cannot disable the
 * rest by freezing a prototype.
 */
class FingerprintScriptGenerator {

    /**
     * Full self-executing payload for [profile], safe to hand to
     * `WebViewCompat.addDocumentStartJavaScript`.
     */
    fun generateDocumentStartScript(profile: FingerprintProfile): String {
        val blocks = buildList {
            add(PRELUDE_JS)
            add(NAVIGATOR_JS)
            add(SCREEN_JS)
            canvasBlock(profile.canvasMode)?.let { add(it) }
            webglBlock(profile.webglMode)?.let { add(it) }
            audioBlock(profile.audioMode)?.let { add(it) }
            webrtcBlock(profile.webrtcMode)?.let { add(it) }
            add(TIMEZONE_JS)
            if (profile.clientRectsNoise) add(CLIENT_RECTS_JS)
            if (profile.fontsMasking) add(FONTS_JS)
            if (profile.batterySpoof) add(BATTERY_JS)
            if (profile.mediaDevicesSpoof) add(MEDIA_DEVICES_JS)
        }

        return buildString(4096) {
            append("(function () {\n'use strict';\nvar CFG = (")
            append(buildConfigJson(profile))
            append(");\n")
            blocks.forEach { block ->
                append(block.trimIndent())
                append('\n')
            }
            append("})();\n")
        }
    }

    // ------------------------------------------------------------------
    // Mode dispatch (an absent block means "leave the native surface alone")
    // ------------------------------------------------------------------

    private fun canvasBlock(mode: String): String? = when (mode.trim().uppercase()) {
        FingerprintMode.CANVAS_NOISE -> CANVAS_NOISE_JS
        FingerprintMode.CANVAS_BLOCK -> CANVAS_BLOCK_JS
        else -> null
    }

    private fun webglBlock(mode: String): String? = when (mode.trim().uppercase()) {
        FingerprintMode.WEBGL_NOISE -> WEBGL_NOISE_JS
        FingerprintMode.WEBGL_BLOCK -> WEBGL_BLOCK_JS
        else -> null
    }

    private fun audioBlock(mode: String): String? = when (mode.trim().uppercase()) {
        FingerprintMode.AUDIO_NOISE -> AUDIO_JS
        else -> null
    }

    private fun webrtcBlock(mode: String): String? = when (mode.trim().uppercase()) {
        FingerprintMode.WEBRTC_DISABLED -> WEBRTC_DISABLED_JS
        FingerprintMode.WEBRTC_ALTERED -> WEBRTC_ALTERED_JS
        else -> null
    }

    // ------------------------------------------------------------------
    // Config serialisation
    // ------------------------------------------------------------------

    /**
     * Serialises everything the payload needs into one JSON literal.
     *
     * Insertion order is deterministic (the builder is backed by a
     * `LinkedHashMap`), which is what makes the whole script reproducible.
     */
    internal fun buildConfigJson(profile: FingerprintProfile): String {
        val preset = FingerprintPresets.presetFor(profile.osPreset)
        val languages = parseLanguages(profile.acceptLanguage)
        val noiseSeed = noiseSeedFor(profile.seed)
        val random = Random(profile.seed)
        val level = ((0.62 + random.nextDouble() * 0.35) * 100).toInt() / 100.0
        val charging = random.nextBoolean()
        val deviceFingerprint = java.lang.Long.toHexString(noiseSeed).padStart(8, '0')

        return buildJsonObject {
            put("scriptVersion", SCRIPT_VERSION)
            put("seed", profile.seed)
            put("noiseSeed", noiseSeed)

            // navigator / identity
            put("userAgent", profile.userAgent)
            put("appVersion", preset.appVersion)
            put("platform", profile.platform)
            put("vendor", if (preset == FingerprintPreset.IOS_SAFARI) "Apple Computer, Inc." else "Google Inc.")
            put("language", languages.firstOrNull() ?: "en-US")
            put("languages", JsonArray(languages.map(::JsonPrimitive)))
            put("hardwareConcurrency", profile.hardwareConcurrency)
            put("deviceMemory", profile.deviceMemory)
            put("doNotTrack", profile.doNotTrack)
            put("maxTouchPoints", preset.maxTouchPoints)

            // Client Hints
            put("mobile", preset.mobile)
            put("uaFullVersion", preset.uaFullVersion)
            put("uaPlatform", preset.uaPlatform)
            put("uaPlatformVersion", preset.uaPlatformVersion)
            put("uaArchitecture", preset.uaArchitecture)
            put("uaModel", preset.uaModel)
            put(
                "uaBrands",
                buildJsonArray {
                    preset.uaBrands.forEach { (brand, version) ->
                        add(
                            buildJsonArray {
                                add(JsonPrimitive(brand))
                                add(JsonPrimitive(version))
                            },
                        )
                    }
                },
            )

            // screen surface
            put(
                "screen",
                buildJsonObject {
                    put("width", profile.screenWidth)
                    put("height", profile.screenHeight)
                    put("availWidth", preset.availWidth)
                    put("availHeight", preset.availHeight)
                    put("colorDepth", 24)
                    put("pixelDepth", 24)
                },
            )
            put("dpr", profile.devicePixelRatio.toDouble())

            // spoof layers
            put("canvasMode", profile.canvasMode.trim().uppercase())
            put("webglMode", profile.webglMode.trim().uppercase())
            put("webglVendor", profile.webglVendor)
            put("webglRenderer", profile.webglRenderer)
            put("audioMode", profile.audioMode.trim().uppercase())
            put("webrtcMode", profile.webrtcMode.trim().uppercase())
            put("webrtcPublicIp", profile.webrtcPublicIp)

            // timezone
            put("timezone", profile.timezone)
            put("timezoneOffsetMinutes", timezoneOffsetMinutes(profile.timezone))

            // behavioural surface
            put("clientRectsNoise", profile.clientRectsNoise)
            put("fontsMasking", profile.fontsMasking)
            put("fontsAllow", JsonArray(preset.fonts.map(::JsonPrimitive)))
            put("batterySpoof", profile.batterySpoof)
            put(
                "battery",
                buildJsonObject {
                    put("level", level)
                    put("charging", charging)
                    put("chargingTime", 0.0)
                    put("dischargingTime", if (charging) INFINITE_DISCHARGE_SECONDS else 0.0)
                },
            )
            put("mediaDevicesSpoof", profile.mediaDevicesSpoof)
            put(
                "mediaDevices",
                buildJsonArray {
                    add(fakeDevice("mic-" + deviceFingerprint, "default", "audioinput", "Built-in Microphone"))
                    add(fakeDevice("cam-" + deviceFingerprint, "default", "videoinput", "camera2 0, facing back"))
                    add(fakeDevice("out-" + deviceFingerprint, "default", "audiooutput", "Default Audio Output"))
                },
            )
        }.toString()
    }

    private fun fakeDevice(deviceId: String, groupId: String, kind: String, label: String): JsonObject =
        buildJsonObject {
            put("deviceId", deviceId)
            put("groupId", groupId)
            put("kind", kind)
            put("label", label)
        }

    companion object {

        /** Bumped whenever the payload shape changes; surfaced in `CFG`. */
        const val SCRIPT_VERSION: Int = 3

        /** Stand-in for `Number.POSITIVE_INFINITY`, kept JSON-expressible. */
        private const val INFINITE_DISCHARGE_SECONDS: Double = 86400.0

        /**
         * `"zh-CN,zh;q=0.9,en;q=0.8"` -> `["zh-CN", "zh", "en"]`.
         *
         * Chromium always reports the plain language tag in `navigator.languages`,
         * never the q-values, so they are stripped here once.
         */
        fun parseLanguages(acceptLanguage: String): List<String> =
            acceptLanguage.split(',')
                .map { it.substringBefore(';').trim() }
                .filter { it.isNotEmpty() }
                .ifEmpty { listOf("en-US") }

        /**
         * Deterministic 32-bit noise seed derived from the profile seed.
         *
         * SplitMix64-style avalanche so neighbouring profile seeds do not
         * produce neighbouring noise. Returned in `[0, 2^32)` to survive the
         * JS `>>> 0` conversion unchanged.
         */
        fun noiseSeedFor(seed: Long): Long {
            var x = seed
            x = x xor (x ushr 33)
            x *= 0xFF51AFD7ED558CCDUL.toLong()
            x = x xor (x ushr 33)
            x *= 0xC4CEB9FE1A85EC53UL.toLong()
            x = x xor (x ushr 33)
            return x and 0xFFFFFFFFL
        }

        /**
         * `Date.prototype.getTimezoneOffset()`-style minutes (UTC minus local)
         * for the IANA zones the presets use.
         *
         * Offsets are the *standard* ones: DST is deliberately not modelled,
         * because a profile that flips its offset twice a year is a fingerprint
         * of its own. Unknown zones fall back to UTC.
         */
        fun timezoneOffsetMinutes(timezone: String): Int =
            TIMEZONE_OFFSETS[timezone.trim()] ?: 0

        private val TIMEZONE_OFFSETS: Map<String, Int> = mapOf(
            "UTC" to 0,
            "Etc/UTC" to 0,
            "Asia/Shanghai" to -480,
            "Asia/Chongqing" to -480,
            "Asia/Hong_Kong" to -480,
            "Asia/Taipei" to -480,
            "Asia/Singapore" to -480,
            "Asia/Tokyo" to -540,
            "Asia/Seoul" to -540,
            "Asia/Kolkata" to -330,
            "Asia/Dubai" to -240,
            "Europe/London" to 0,
            "Europe/Dublin" to 0,
            "Europe/Lisbon" to 0,
            "Europe/Berlin" to -60,
            "Europe/Paris" to -60,
            "Europe/Madrid" to -60,
            "Europe/Rome" to -60,
            "Europe/Amsterdam" to -60,
            "Europe/Warsaw" to -60,
            "Europe/Moscow" to -180,
            "Africa/Cairo" to -120,
            "Africa/Lagos" to -60,
            "Africa/Johannesburg" to -120,
            "America/New_York" to 300,
            "America/Toronto" to 300,
            "America/Chicago" to 360,
            "America/Denver" to 420,
            "America/Los_Angeles" to 480,
            "America/Vancouver" to 480,
            "America/Sao_Paulo" to 180,
            "America/Mexico_City" to 360,
            "Australia/Sydney" to -600,
            "Australia/Melbourne" to -600,
            "Pacific/Auckland" to -720,
        )
    }
}

// ======================================================================
// JavaScript payload blocks
//
// House rules for everything below:
//  * no Kotlin dollar interpolation and no JS template literals (the payload
//    is a raw string, so a stray dollar sign would be a compile error),
//  * `var` only, namespaced variables per block (all blocks share one scope),
//  * every block wrapped in try/catch,
//  * every replaced native goes through `mark()` so `toString()` still lies
//    convincingly.
// ======================================================================

/** PRNG, native-function registry and `defineProperty` helpers. */
private const val PRELUDE_JS = """
    if (window.__AEGIS_FP_ACTIVE__) { return; }
    try {
      Object.defineProperty(window, '__AEGIS_FP_ACTIVE__', { value: true, enumerable: false, configurable: false });
    } catch (e0) {}

    var SEED = (CFG.noiseSeed >>> 0) || 1;

    function mulberry32(a) {
      return function () {
        a |= 0;
        a = a + 0x6D2B79F5 | 0;
        var t = Math.imul(a ^ a >>> 15, 1 | a);
        t = t + Math.imul(t ^ t >>> 7, 61 | t) ^ t;
        return ((t ^ t >>> 14) >>> 0) / 4294967296;
      };
    }

    function hashString(str) {
      var h = 2166136261 >>> 0;
      for (var i = 0; i < str.length; i++) {
        h = h ^ str.charCodeAt(i);
        h = Math.imul(h, 16777619) >>> 0;
      }
      return h >>> 0;
    }

    function prng(key) {
      return mulberry32((hashString(String(key)) ^ SEED) >>> 0);
    }

    var ORIG_TO_STRING = Function.prototype.toString;
    var NATIVE_MARKED = (typeof WeakSet === 'function') ? new WeakSet() : null;

    function mark(fn, name) {
      try {
        if (NATIVE_MARKED) { NATIVE_MARKED.add(fn); }
        Object.defineProperty(fn, '__aegisNativeName', { value: name || '', enumerable: false, configurable: true });
      } catch (e) {}
      return fn;
    }

    Function.prototype.toString = mark(function toString() {
      if (NATIVE_MARKED && NATIVE_MARKED.has(this)) {
        var label = '';
        try { label = this.__aegisNativeName || ''; } catch (e) {}
        return 'function ' + label + '() { [native code] }';
      }
      return ORIG_TO_STRING.call(this);
    }, 'toString');

    function defProp(target, key, getter) {
      try {
        Object.defineProperty(target, key, { get: getter, configurable: true, enumerable: true });
        return true;
      } catch (e) { return false; }
    }

    function defValue(target, key, value) {
      try {
        Object.defineProperty(target, key, { value: value, configurable: true, writable: true, enumerable: false });
        return true;
      } catch (e) { return false; }
    }

    function protoOf(obj, fallback) {
      try {
        var proto = Object.getPrototypeOf(obj);
        if (proto) { return proto; }
      } catch (e) {}
      return fallback;
    }
"""

/** navigator identity + User-Agent Client Hints. */
private const val NAVIGATOR_JS = """
    try {
      var NAV = protoOf(navigator, Navigator.prototype);
      defProp(NAV, 'userAgent', function () { return CFG.userAgent; });
      defProp(NAV, 'appVersion', function () { return CFG.appVersion; });
      defProp(NAV, 'appName', function () { return 'Netscape'; });
      defProp(NAV, 'product', function () { return 'Gecko'; });
      defProp(NAV, 'platform', function () { return CFG.platform; });
      defProp(NAV, 'vendor', function () { return CFG.vendor; });
      defProp(NAV, 'vendorSub', function () { return ''; });
      defProp(NAV, 'language', function () { return CFG.language; });
      defProp(NAV, 'languages', function () { return CFG.languages.slice(); });
      defProp(NAV, 'hardwareConcurrency', function () { return CFG.hardwareConcurrency; });
      defProp(NAV, 'deviceMemory', function () { return CFG.deviceMemory; });
      defProp(NAV, 'doNotTrack', function () { return CFG.doNotTrack ? '1' : null; });
      defProp(NAV, 'webdriver', function () { return false; });
      defProp(NAV, 'maxTouchPoints', function () { return CFG.maxTouchPoints; });

      var BRANDS = CFG.uaBrands.map(function (pair) {
        return { brand: pair[0], version: pair[1] };
      });

      var UA_DATA = {
        brands: BRANDS,
        mobile: CFG.mobile,
        platform: CFG.uaPlatform,
        getHighEntropyValues: mark(function getHighEntropyValues(hints) {
          return Promise.resolve({
            architecture: CFG.uaArchitecture,
            bitness: '64',
            brands: BRANDS,
            fullVersionList: BRANDS.map(function (b) {
              return { brand: b.brand, version: CFG.uaFullVersion };
            }),
            mobile: CFG.mobile,
            model: CFG.uaModel,
            platform: CFG.uaPlatform,
            platformVersion: CFG.uaPlatformVersion,
            uaFullVersion: CFG.uaFullVersion,
            wow64: false
          });
        }, 'getHighEntropyValues'),
        toJSON: mark(function toJSON() {
          return { brands: BRANDS, mobile: CFG.mobile, platform: CFG.uaPlatform };
        }, 'toJSON')
      };

      defProp(NAV, 'userAgentData', function () { return UA_DATA; });
    } catch (e1) {}
"""

/** screen metrics + `window.devicePixelRatio`. */
private const val SCREEN_JS = """
    try {
      var SCR = protoOf(screen, Screen.prototype);
      defProp(SCR, 'width', function () { return CFG.screen.width; });
      defProp(SCR, 'height', function () { return CFG.screen.height; });
      defProp(SCR, 'availWidth', function () { return CFG.screen.availWidth; });
      defProp(SCR, 'availHeight', function () { return CFG.screen.availHeight; });
      defProp(SCR, 'colorDepth', function () { return CFG.screen.colorDepth; });
      defProp(SCR, 'pixelDepth', function () { return CFG.screen.pixelDepth; });
      defProp(window, 'devicePixelRatio', function () { return CFG.dpr; });
    } catch (e2) {}
"""

/**
 * Canvas NOISE: every read of a canvas image gains a deterministic per-seed
 * perturbation, so the `toDataURL` hash is stable for this profile and unique
 * across profiles. A canvas is only touched once, to keep drawing intact.
 */
private const val CANVAS_NOISE_JS = """
    try {
      var CNV = HTMLCanvasElement.prototype;
      var CTX = CanvasRenderingContext2D.prototype;
      var CNV_TO_DATA_URL = CNV.toDataURL;
      var CNV_TO_BLOB = CNV.toBlob;
      var CTX_GET_IMAGE_DATA = CTX.getImageData;
      var CNV_TOUCHED = (typeof WeakSet === 'function') ? new WeakSet() : null;

      function cnvPerturb(data, key) {
        if (!data || !data.data || !data.data.length) { return data; }
        var rand = prng(key);
        var pixels = (data.data.length / 4) | 0;
        var budget = Math.max(4, Math.min(64, (pixels / 8) | 0));
        for (var i = 0; i < budget; i++) {
          var offset = (((rand() * pixels) | 0) * 4) + ((rand() * 3) | 0);
          var value = data.data[offset];
          data.data[offset] = value >= 255 ? 254 : (value + 1);
        }
        return data;
      }

      function cnvTouch(canvas) {
        if (!canvas) { return; }
        if (CNV_TOUCHED) {
          if (CNV_TOUCHED.has(canvas)) { return; }
          CNV_TOUCHED.add(canvas);
        }
        var ctx = canvas.getContext ? canvas.getContext('2d') : null;
        if (!ctx) { return; }
        var w = canvas.width | 0;
        var h = canvas.height | 0;
        if (!w || !h) { return; }
        var image = CTX_GET_IMAGE_DATA.call(ctx, 0, 0, w, h);
        if (!image || !image.data) { return; }
        cnvPerturb(image, 'canvas:' + w + 'x' + h);
        ctx.putImageData(image, 0, 0);
      }

      defValue(CNV, 'toDataURL', mark(function toDataURL() {
        try { cnvTouch(this); } catch (e) {}
        return CNV_TO_DATA_URL.apply(this, arguments);
      }, 'toDataURL'));

      defValue(CNV, 'toBlob', mark(function toBlob() {
        try { cnvTouch(this); } catch (e) {}
        return CNV_TO_BLOB.apply(this, arguments);
      }, 'toBlob'));

      defValue(CTX, 'getImageData', mark(function getImageData(sx, sy, sw, sh) {
        var image = CTX_GET_IMAGE_DATA.apply(this, arguments);
        try {
          cnvPerturb(image, 'imagedata:' + (sw | 0) + 'x' + (sh | 0) + ':' + (sx | 0) + ',' + (sy | 0));
        } catch (e) {}
        return image;
      }, 'getImageData'));
    } catch (e3) {}
"""

/**
 * Canvas BLOCK: reads never reach the real pixels. `toDataURL`/`toBlob` return
 * a constant 1x1 transparent PNG and `getImageData` returns zeroed data, so no
 * rendered page content can be hashed.
 */
private const val CANVAS_BLOCK_JS = """
    try {
      var CNV = HTMLCanvasElement.prototype;
      var CTX = CanvasRenderingContext2D.prototype;
      var CTX_GET_IMAGE_DATA = CTX.getImageData;
      var BLANK_PNG = 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==';

      defValue(CNV, 'toDataURL', mark(function toDataURL() {
        return BLANK_PNG;
      }, 'toDataURL'));

      defValue(CNV, 'toBlob', mark(function toBlob(callback, type) {
        if (typeof callback !== 'function') { return; }
        var binary = null;
        try { binary = atob(BLANK_PNG.split(',')[1]); } catch (e) { binary = null; }
        if (binary === null) { callback(null); return; }
        var bytes = new Uint8Array(binary.length);
        for (var i = 0; i < binary.length; i++) { bytes[i] = binary.charCodeAt(i); }
        callback(new Blob([bytes], { type: type || 'image/png' }));
      }, 'toBlob'));

      defValue(CTX, 'getImageData', mark(function getImageData(sx, sy, sw, sh) {
        var image = CTX_GET_IMAGE_DATA.apply(this, arguments);
        try {
          if (image && image.data) {
            for (var i = 0; i < image.data.length; i++) { image.data[i] = 0; }
          }
        } catch (e) {}
        return image;
      }, 'getImageData'));
    } catch (e4) {}
"""

/** WebGL NOISE: vendor/renderer from the preset, deterministic readPixels jitter. */
private const val WEBGL_NOISE_JS = """
    try {
      function glPatchNoise(proto) {
        if (!proto || typeof proto.getParameter !== 'function') { return; }
        var GL_GET_PARAMETER = proto.getParameter;
        defValue(proto, 'getParameter', mark(function getParameter(pname) {
          if (pname === 37445) { return CFG.webglVendor; }
          if (pname === 37446) { return CFG.webglRenderer; }
          return GL_GET_PARAMETER.apply(this, arguments);
        }, 'getParameter'));

        var GL_READ_PIXELS = proto.readPixels;
        if (typeof GL_READ_PIXELS !== 'function') { return; }
        defValue(proto, 'readPixels', mark(function readPixels(x, y, w, h, format, type, pixels) {
          var result = GL_READ_PIXELS.apply(this, arguments);
          try {
            if (pixels && pixels.length) {
              var rand = prng('gl:' + (w | 0) + 'x' + (h | 0));
              var budget = Math.min(16, pixels.length);
              for (var i = 0; i < budget; i++) {
                var offset = (rand() * pixels.length) | 0;
                pixels[offset] = (pixels[offset] + 1) % 256;
              }
            }
          } catch (e) {}
          return result;
        }, 'readPixels'));
      }
      glPatchNoise(window.WebGLRenderingContext ? WebGLRenderingContext.prototype : null);
      glPatchNoise(window.WebGL2RenderingContext ? WebGL2RenderingContext.prototype : null);
    } catch (e5) {}
"""

/** WebGL BLOCK: vendor/renderer withheld, `readPixels` always zeroed. */
private const val WEBGL_BLOCK_JS = """
    try {
      function glPatchBlock(proto) {
        if (!proto || typeof proto.getParameter !== 'function') { return; }
        var GL_GET_PARAMETER = proto.getParameter;
        defValue(proto, 'getParameter', mark(function getParameter(pname) {
          if (pname === 37445 || pname === 37446) { return null; }
          return GL_GET_PARAMETER.apply(this, arguments);
        }, 'getParameter'));

        var GL_READ_PIXELS = proto.readPixels;
        if (typeof GL_READ_PIXELS !== 'function') { return; }
        defValue(proto, 'readPixels', mark(function readPixels(x, y, w, h, format, type, pixels) {
          var result = GL_READ_PIXELS.apply(this, arguments);
          try {
            if (pixels && pixels.length) {
              for (var i = 0; i < pixels.length; i++) { pixels[i] = 0; }
            }
          } catch (e) {}
          return result;
        }, 'readPixels'));
      }
      glPatchBlock(window.WebGLRenderingContext ? WebGLRenderingContext.prototype : null);
      glPatchBlock(window.WebGL2RenderingContext ? WebGL2RenderingContext.prototype : null);
    } catch (e6) {}
"""

/**
 * Audio NOISE: the classic `OfflineAudioContext` fingerprint reads samples back
 * through `AudioBuffer.getChannelData`. Samples are perturbed once per buffer by
 * about 1e-7 — far below audible, far above float-bitwise-identical.
 */
private const val AUDIO_JS = """
    try {
      var AUDIO_TOUCHED = (typeof WeakSet === 'function') ? new WeakSet() : null;

      var AB = window.AudioBuffer;
      if (AB && typeof AB.prototype.getChannelData === 'function') {
        var AB_GET_CHANNEL = AB.prototype.getChannelData;
        defValue(AB.prototype, 'getChannelData', mark(function getChannelData(channel) {
          var samples = AB_GET_CHANNEL.apply(this, arguments);
          try {
            var already = AUDIO_TOUCHED ? AUDIO_TOUCHED.has(samples) : false;
            if (samples && samples.length && !already) {
              if (AUDIO_TOUCHED) { AUDIO_TOUCHED.add(samples); }
              var rand = prng('audio:' + (channel | 0) + ':' + samples.length);
              var budget = Math.min(64, Math.max(8, (samples.length / 1000) | 0));
              for (var i = 0; i < budget; i++) {
                var offset = (rand() * samples.length) | 0;
                samples[offset] = samples[offset] + (rand() - 0.5) * 1e-7;
              }
            }
          } catch (e) {}
          return samples;
        }, 'getChannelData'));
      }

      var AN = window.AnalyserNode;
      if (AN && typeof AN.prototype.getFloatFrequencyData === 'function') {
        var AN_GET_FREQ = AN.prototype.getFloatFrequencyData;
        defValue(AN.prototype, 'getFloatFrequencyData', mark(function getFloatFrequencyData(array) {
          var result = AN_GET_FREQ.apply(this, arguments);
          try {
            if (array && array.length) {
              var freqRand = prng('analyser:' + array.length);
              var budget2 = Math.min(32, array.length);
              for (var j = 0; j < budget2; j++) {
                array[(freqRand() * array.length) | 0] += (freqRand() - 0.5) * 1e-4;
              }
            }
          } catch (e) {}
          return result;
        }, 'getFloatFrequencyData'));
      }
    } catch (e7) {}
"""

/**
 * WebRTC DISABLED: no ICE candidate ever escapes. A real `RTCPeerConnection` is
 * still constructed (data channels keep working) but every candidate event is
 * swallowed, so STUN cannot reveal the device's address.
 */
private const val WEBRTC_DISABLED_JS = """
    try {
      var NATIVE_RTC = window.RTCPeerConnection || window.webkitRTCPeerConnection;
      if (NATIVE_RTC) {
        var rtcDrop = function (listener) {
          if (typeof listener !== 'function') { return null; }
          return function (event) {
            if (event && event.candidate) { return; }
            return listener.call(this, event);
          };
        };

        var DisabledRTC = class extends NATIVE_RTC {
          constructor(config) {
            super({ iceServers: [], iceCandidatePoolSize: 0 });
            this.__aegisRtc = true;
          }
          addEventListener(type, listener, options) {
            if (type === 'icecandidate') { return super.addEventListener(type, rtcDrop(listener), options); }
            return super.addEventListener(type, listener, options);
          }
          removeEventListener(type, listener, options) {
            if (type === 'icecandidate') { return super.removeEventListener(type, rtcDrop(listener), options); }
            return super.removeEventListener(type, listener, options);
          }
          set onicecandidate(handler) { super.onicecandidate = rtcDrop(handler); }
          get onicecandidate() { return super.onicecandidate; }
        };

        try { Object.defineProperty(DisabledRTC, 'name', { value: 'RTCPeerConnection', configurable: true }); } catch (e) {}
        try { window.RTCPeerConnection = DisabledRTC; } catch (e) {
          try { defValue(window, 'RTCPeerConnection', DisabledRTC); } catch (e2) {}
        }
        try { if (window.webkitRTCPeerConnection) { window.webkitRTCPeerConnection = DisabledRTC; } } catch (e3) {}
      }
    } catch (e8) {}
"""

/**
 * WebRTC ALTERED: candidates and SDP keep flowing, but every IPv4 literal is
 * rewritten to `webrtcPublicIp` before the page can see it, so a STUN leak
 * reports the profile's public egress instead of the local interface.
 */
private const val WEBRTC_ALTERED_JS = """
    try {
      var NATIVE_RTC = window.RTCPeerConnection || window.webkitRTCPeerConnection;
      if (NATIVE_RTC) {
        var PUBLIC_IP = CFG.webrtcPublicIp || '';

        var isIpv4 = function (token) {
          var parts = String(token).split('.');
          if (parts.length !== 4) { return false; }
          for (var i = 0; i < 4; i++) {
            var value = parseInt(parts[i], 10);
            if (!(value >= 0 && value <= 255)) { return false; }
          }
          return true;
        };

        var rewriteIp = function (line) {
          if (!PUBLIC_IP || !line) { return line; }
          var tokens = String(line).split(' ');
          for (var i = 0; i < tokens.length; i++) {
            if (isIpv4(tokens[i])) {
              tokens[i] = PUBLIC_IP;
              break;
            }
          }
          return tokens.join(' ');
        };

        var scrubSdp = function (sdp) {
          if (!sdp || !PUBLIC_IP) { return sdp; }
          return String(sdp).split('\n').map(function (line) {
            if (line.indexOf('a=candidate:') === 0 || line.indexOf('c=') === 0) { return rewriteIp(line); }
            return line;
          }).join('\n');
        };

        var alterEvent = function (listener) {
          if (typeof listener !== 'function') { return null; }
          return function (event) {
            if (!event || !event.candidate) { return listener.call(this, event); }
            var candidate = event.candidate;
            var replacement = null;
            try {
              replacement = new RTCIceCandidate({
                candidate: rewriteIp(candidate.candidate),
                sdpMid: candidate.sdpMid,
                sdpMLineIndex: candidate.sdpMLineIndex,
                usernameFragment: candidate.usernameFragment
              });
            } catch (err) { replacement = null; }
            if (!replacement) { return; }
            try {
              return listener.call(this, {
                type: event.type,
                candidate: replacement,
                target: event.target,
                currentTarget: event.currentTarget
              });
            } catch (err2) { return; }
          };
        };

        var AlteredRTC = class extends NATIVE_RTC {
          constructor(config) {
            super(config);
            this.__aegisRtc = true;
          }
          addEventListener(type, listener, options) {
            if (type === 'icecandidate') { return super.addEventListener(type, alterEvent(listener), options); }
            return super.addEventListener(type, listener, options);
          }
          removeEventListener(type, listener, options) {
            if (type === 'icecandidate') { return super.removeEventListener(type, alterEvent(listener), options); }
            return super.removeEventListener(type, listener, options);
          }
          set onicecandidate(handler) { super.onicecandidate = alterEvent(handler); }
          get onicecandidate() { return super.onicecandidate; }
          setLocalDescription(description) {
            if (description && description.sdp) {
              var patched = Object.assign({}, description, { sdp: scrubSdp(description.sdp) });
              try { return super.setLocalDescription(new RTCSessionDescription(patched)); } catch (err) {}
              return super.setLocalDescription(patched);
            }
            return super.setLocalDescription(description);
          }
          createOffer() {
            var promise = super.createOffer.apply(this, arguments);
            return promise.then(function (offer) {
              if (offer && offer.sdp) { offer.sdp = scrubSdp(offer.sdp); }
              return offer;
            });
          }
          createAnswer() {
            var promise = super.createAnswer.apply(this, arguments);
            return promise.then(function (answer) {
              if (answer && answer.sdp) { answer.sdp = scrubSdp(answer.sdp); }
              return answer;
            });
          }
        };

        try { Object.defineProperty(AlteredRTC, 'name', { value: 'RTCPeerConnection', configurable: true }); } catch (e) {}
        try { window.RTCPeerConnection = AlteredRTC; } catch (e) {
          try { defValue(window, 'RTCPeerConnection', AlteredRTC); } catch (e2) {}
        }
        try { if (window.webkitRTCPeerConnection) { window.webkitRTCPeerConnection = AlteredRTC; } } catch (e3) {}
      }
    } catch (e9) {}
"""

/** timezone: `Intl.DateTimeFormat#resolvedOptions` + `Date#getTimezoneOffset`. */
private const val TIMEZONE_JS = """
    try {
      var TZ_NAME = CFG.timezone;
      var TZ_OFFSET = CFG.timezoneOffsetMinutes;

      if (typeof Date.prototype.getTimezoneOffset === 'function') {
        defValue(Date.prototype, 'getTimezoneOffset', mark(function getTimezoneOffset() {
          return TZ_OFFSET;
        }, 'getTimezoneOffset'));
      }

      if (window.Intl && Intl.DateTimeFormat) {
        var DTF = Intl.DateTimeFormat;
        var DTF_RESOLVED = DTF.prototype.resolvedOptions;
        defValue(DTF.prototype, 'resolvedOptions', mark(function resolvedOptions() {
          var options = DTF_RESOLVED.call(this);
          try { options.timeZone = TZ_NAME; } catch (e) {}
          return options;
        }, 'resolvedOptions'));

        var PatchedDTF = function DateTimeFormat(locales, options) {
          var copy = {};
          if (options) {
            for (var key in options) {
              if (Object.prototype.hasOwnProperty.call(options, key)) { copy[key] = options[key]; }
            }
          }
          if (!copy.timeZone) { copy.timeZone = TZ_NAME; }
          return new DTF(locales, copy);
        };
        PatchedDTF.prototype = DTF.prototype;
        if (DTF.supportedLocalesOf) { PatchedDTF.supportedLocalesOf = DTF.supportedLocalesOf; }
        mark(PatchedDTF, 'DateTimeFormat');
        Intl.DateTimeFormat = PatchedDTF;
      }
    } catch (e10) {}
"""

/**
 * ClientRects micro-noise.
 *
 * Font-metric fingerprinting measures element rects to sub-pixel precision, so
 * a stable offset of at most 5e-5px is enough to break the hash while staying
 * invisible to layout code.
 */
private const val CLIENT_RECTS_JS = """
    try {
      var RECT_COUNTER = 0;

      var rectNoise = function (rect, key) {
        RECT_COUNTER = (RECT_COUNTER + 1) % 8192;
        var rand = prng(key + ':' + RECT_COUNTER);
        var dx = (rand() - 0.5) * 0.0001;
        var dy = (rand() - 0.5) * 0.0001;
        try {
          if (window.DOMRect) { return new DOMRect(rect.x + dx, rect.y + dy, rect.width, rect.height); }
        } catch (e) {}
        return rect;
      };

      var ORIG_EL_RECT = Element.prototype.getBoundingClientRect;
      if (typeof ORIG_EL_RECT === 'function') {
        defValue(Element.prototype, 'getBoundingClientRect', mark(function getBoundingClientRect() {
          var rect = ORIG_EL_RECT.apply(this, arguments);
          try { return rectNoise(rect, 'rect'); } catch (e) { return rect; }
        }, 'getBoundingClientRect'));
      }

      if (window.Range) {
        var ORIG_RANGE_RECT = Range.prototype.getBoundingClientRect;
        if (typeof ORIG_RANGE_RECT === 'function') {
          defValue(Range.prototype, 'getBoundingClientRect', mark(function getBoundingClientRect() {
            var rect = ORIG_RANGE_RECT.apply(this, arguments);
            try { return rectNoise(rect, 'range'); } catch (e) { return rect; }
          }, 'getBoundingClientRect'));
        }

        var ORIG_RANGE_RECTS = Range.prototype.getClientRects;
        if (typeof ORIG_RANGE_RECTS === 'function') {
          defValue(Range.prototype, 'getClientRects', mark(function getClientRects() {
            var list = ORIG_RANGE_RECTS.apply(this, arguments);
            try {
              var copy = [];
              for (var i = 0; i < list.length; i++) { copy.push(list[i]); }
              if (copy.length) { copy[0] = rectNoise(copy[0], 'range-list'); }
              copy.item = function (index) { return this[index] || null; };
              return copy;
            } catch (e) { return list; }
          }, 'getClientRects'));
        }
      }
    } catch (e11) {}
"""

/**
 * Font enumeration protection.
 *
 * `FontFaceSet#check` and `CanvasRenderingContext2D#measureText` are the two
 * practical read-outs. Both are answered from the preset's allow-list, so a
 * page learns "this device has the fonts its UA implies" and nothing more.
 */
private const val FONTS_JS = """
    try {
      var FONT_ALLOW = CFG.fontsAllow || [];

      var fontAllowed = function (name) {
        var needle = String(name || '').toLowerCase();
        if (!needle) { return false; }
        for (var i = 0; i < FONT_ALLOW.length; i++) {
          if (needle.indexOf(FONT_ALLOW[i]) !== -1) { return true; }
        }
        return false;
      };

      var fontSet = document.fonts;
      if (fontSet && typeof fontSet.check === 'function') {
        var ORIG_FONT_CHECK = fontSet.check;
        defValue(fontSet, 'check', mark(function check(font, text) {
          if (!fontAllowed(font)) { return false; }
          return ORIG_FONT_CHECK.call(fontSet, font, text);
        }, 'check'));
      }
      if (fontSet && typeof fontSet.load === 'function') {
        var ORIG_FONT_LOAD = fontSet.load;
        defValue(fontSet, 'load', mark(function load(font) {
          if (!fontAllowed(font)) { return Promise.resolve([]); }
          return ORIG_FONT_LOAD.apply(fontSet, arguments);
        }, 'load'));
      }

      var ORIG_MEASURE_TEXT = CanvasRenderingContext2D.prototype.measureText;
      if (typeof ORIG_MEASURE_TEXT === 'function') {
        defValue(CanvasRenderingContext2D.prototype, 'measureText', mark(function measureText(text) {
          var metrics = ORIG_MEASURE_TEXT.apply(this, arguments);
          try {
            var spec = String(this.font || '');
            var family = spec.split(',')[0].replace(/"/g, '').trim().toLowerCase();
            if (family && family.indexOf('sans-serif') === -1 && !fontAllowed(family)) {
              var probe = document.createElement('canvas').getContext('2d');
              probe.font = '16px sans-serif';
              var reference = ORIG_MEASURE_TEXT.call(probe, String(text)).width;
              Object.defineProperty(metrics, 'width', { value: reference, configurable: true });
            }
          } catch (e) {}
          return metrics;
        }, 'measureText'));
      }
    } catch (e12) {}
"""

/** Battery API: a plausible, seed-stable power state. */
private const val BATTERY_JS = """
    try {
      var BATTERY_STATE = {
        charging: CFG.battery.charging,
        chargingTime: CFG.battery.chargingTime,
        dischargingTime: CFG.battery.dischargingTime,
        level: CFG.battery.level,
        onchargingchange: null,
        onchargingtimechange: null,
        ondischargingtimechange: null,
        onlevelchange: null,
        addEventListener: mark(function addEventListener() {}, 'addEventListener'),
        removeEventListener: mark(function removeEventListener() {}, 'removeEventListener'),
        dispatchEvent: mark(function dispatchEvent() { return true; }, 'dispatchEvent')
      };

      var NAV_BATTERY = protoOf(navigator, Navigator.prototype);
      defValue(NAV_BATTERY, 'getBattery', mark(function getBattery() {
        return Promise.resolve(BATTERY_STATE);
      }, 'getBattery'));
    } catch (e13) {}
"""

/** Media devices: a fixed, seed-stable device list instead of the host's. */
private const val MEDIA_DEVICES_JS = """
    try {
      var MD_LIST = CFG.mediaDevices || [];
      var mdApi = navigator.mediaDevices;
      if (mdApi && typeof mdApi.enumerateDevices === 'function') {
        defValue(mdApi, 'enumerateDevices', mark(function enumerateDevices() {
          return Promise.resolve(MD_LIST.map(function (device) {
            return {
              deviceId: device.deviceId,
              groupId: device.groupId,
              kind: device.kind,
              label: device.label,
              toJSON: function () { return this; }
            };
          }));
        }, 'enumerateDevices'));
      }
    } catch (e14) {}
"""
