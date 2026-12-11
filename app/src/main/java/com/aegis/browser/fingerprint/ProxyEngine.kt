package com.aegis.browser.fingerprint

import android.os.Handler
import android.os.Looper
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.aegis.browser.data.model.FingerprintProfile
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Applies a profile's proxy to WebView and probes that proxy's reachability.
 *
 * ## Two transports, on purpose
 * - **Applying** goes through `androidx.webkit.ProxyController`, the only
 *   supported way to redirect a `WebView` without an app-level proxy selector.
 *   It is gated on [WebViewFeature.PROXY_OVERRIDE]; on WebView builds that
 *   predate it the callback reports the failure instead of silently leaking the
 *   device's real address.
 * - **Testing** goes through OkHttp, because `ProxyController` cannot probe: it
 *   hands back no response and no latency. OkHttp also supports proxy
 *   credentials, which `ProxyConfig` deliberately does not.
 *
 * ## Scheme support
 * `ProxyConfig` accepts `[scheme://]host[:port]` where the scheme is one of
 * `http`, `https` or `socks`. Those map one-to-one onto the four types the app
 * exposes: `DIRECT`, `HTTP`, `HTTPS`, `SOCKS5`.
 */
class ProxyEngine(
    private val clientFactory: () -> OkHttpClient = { defaultClient() },
) {

    /** Outcome of a proxy reachability probe. */
    data class ProxyTestResult(
        val ok: Boolean,
        val latencyMs: Long,
        val message: String,
    )

    /** Whether this WebView build can honour `PROXY_OVERRIDE` at all. */
    fun isProxyOverrideSupported(): Boolean = runCatching {
        WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)
    }.getOrDefault(false)

    /**
     * Install [profile]'s proxy for every WebView in the process.
     *
     * [onApplied] always fires exactly once, on the main thread, with the
     * reason on failure — callers never have to guess whether it took.
     */
    fun applyProfileProxy(profile: FingerprintProfile, onApplied: (Boolean, String) -> Unit) {
        val type = normaliseType(profile.proxyType)

        if (!isProxyOverrideSupported()) {
            onApplied(false, "This WebView does not support PROXY_OVERRIDE; proxy left unchanged.")
            return
        }

        val builder = ProxyConfig.Builder()

        val label: String = try {
            if (type == TYPE_DIRECT) {
                builder.addDirect()
                "DIRECT"
            } else {
                val host = profile.proxyHost.trim()
                val port = profile.proxyPort
                if (host.isEmpty()) {
                    onApplied(false, "Proxy host is empty; proxy left unchanged.")
                    return
                }
                if (port !in VALID_PORT_RANGE) {
                    onApplied(false, "Proxy port " + port + " is out of range; proxy left unchanged.")
                    return
                }
                val rule = schemeFor(type) + "://" + host + ":" + port
                builder.addProxyRule(rule)
                // Loopback stays direct unless a caller opts out: local dev
                // servers must keep working.
                builder.addBypassRule(BYPASS_LOCALHOST)
                rule
            }
        } catch (t: Throwable) {
            onApplied(false, "Could not build proxy config: " + describe(t))
            return
        }

        try {
            val config = builder.build()
            ProxyController.getInstance().setProxyOverride(config, mainExecutor()) {
                onApplied(true, "Proxy override applied: " + label + authNote(profile, type))
            }
        } catch (t: Throwable) {
            onApplied(false, "Failed to apply proxy: " + describe(t))
        }
    }

    /** Drop any override and return to direct connections. */
    fun clearProxy(onCleared: (Boolean, String) -> Unit) {
        if (!isProxyOverrideSupported()) {
            onCleared(false, "PROXY_OVERRIDE unsupported; nothing to clear.")
            return
        }
        try {
            ProxyController.getInstance().clearProxyOverride(mainExecutor()) {
                onCleared(true, "Proxy override cleared (DIRECT).")
            }
        } catch (t: Throwable) {
            onCleared(false, "Failed to clear proxy: " + describe(t))
        }
    }

    /**
     * Probe [profile]'s egress with a real request.
     *
     * Runs on [Dispatchers.IO] and never throws — every failure becomes a
     * [ProxyTestResult] with `ok = false`.
     */
    suspend fun testProxyConnection(
        profile: FingerprintProfile,
        probeUrl: String = PROBE_URL,
    ): ProxyTestResult = withContext(Dispatchers.IO) {
        val type = normaliseType(profile.proxyType)
        val startedAt = System.nanoTime()

        fun elapsed(): Long = (System.nanoTime() - startedAt) / 1_000_000L

        try {
            val builder = clientFactory().newBuilder()
                .connectTimeout(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .callTimeout(PROBE_TIMEOUT_SECONDS + 2L, TimeUnit.SECONDS)

            val label = if (type == TYPE_DIRECT) {
                "DIRECT"
            } else {
                val host = profile.proxyHost.trim()
                val port = profile.proxyPort
                if (host.isEmpty() || port !in VALID_PORT_RANGE) {
                    return@withContext ProxyTestResult(
                        ok = false,
                        latencyMs = elapsed(),
                        message = "Invalid proxy endpoint " + host + ":" + port,
                    )
                }
                val javaProxyType = if (type == TYPE_SOCKS5) Proxy.Type.SOCKS else Proxy.Type.HTTP
                builder.proxy(Proxy(javaProxyType, InetSocketAddress(host, port)))

                if (profile.proxyUsername.isNotBlank()) {
                    val credentials: String = Credentials.basic(profile.proxyUsername, profile.proxyPassword)
                    builder.proxyAuthenticator { _, response ->
                        if (response.request.header("Proxy-Authorization") != null) {
                            null
                        } else {
                            response.request.newBuilder()
                                .header("Proxy-Authorization", credentials)
                                .build()
                        }
                    }
                }
                type + "://" + host + ":" + port
            }

            val request = Request.Builder()
                .url(probeUrl)
                .get()
                .header("User-Agent", profile.userAgent)
                .build()

            builder.build().newCall(request).execute().use { response ->
                val latency = elapsed()
                when {
                    response.isSuccessful || response.code in 300..399 -> ProxyTestResult(
                        ok = true,
                        latencyMs = latency,
                        message = "Reachable via " + label + " (HTTP " + response.code + ", " + latency + "ms)",
                    )

                    else -> ProxyTestResult(
                        ok = false,
                        latencyMs = latency,
                        message = "Proxy answered HTTP " + response.code + " via " + label,
                    )
                }
            }
        } catch (io: IOException) {
            ProxyTestResult(false, elapsed(), "Connection failed: " + describe(io))
        } catch (t: Throwable) {
            ProxyTestResult(false, elapsed(), "Probe failed: " + describe(t))
        }
    }

    private fun authNote(profile: FingerprintProfile, type: String): String =
        if (type != TYPE_DIRECT && profile.proxyUsername.isNotBlank()) {
            " (credentials stored; WebView's PROXY_OVERRIDE has no auth channel - front the proxy with an IP allow-list)"
        } else {
            ""
        }

    private fun describe(t: Throwable): String =
        t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName

    private fun mainExecutor(): Executor {
        val handler = Handler(Looper.getMainLooper())
        return Executor { command -> handler.post(command) }
    }

    companion object {

        const val TYPE_DIRECT: String = "DIRECT"
        const val TYPE_HTTP: String = "HTTP"
        const val TYPE_HTTPS: String = "HTTPS"
        const val TYPE_SOCKS5: String = "SOCKS5"

        /** Neutral 204 endpoint: tiny body, no cache, works behind most proxies. */
        const val PROBE_URL: String = "https://www.gstatic.com/generate_204"

        private const val PROBE_TIMEOUT_SECONDS: Long = 10L
        private val VALID_PORT_RANGE = 1..65535
        private const val BYPASS_LOCALHOST = "<local>"

        /** Coerce any persisted/typed value onto one of the four supported types. */
        fun normaliseType(raw: String?): String = when (raw?.trim()?.uppercase()) {
            TYPE_HTTP, "HTTP_PROXY" -> TYPE_HTTP
            TYPE_HTTPS, "HTTPS_PROXY" -> TYPE_HTTPS
            TYPE_SOCKS5, "SOCKS", "SOCKS5H", "SOCKS4", "SOCKS_PROXY" -> TYPE_SOCKS5
            else -> TYPE_DIRECT
        }

        /** Scheme token accepted by `ProxyConfig#addProxyRule`. */
        fun schemeFor(type: String): String = when (normaliseType(type)) {
            TYPE_HTTPS -> "https"
            TYPE_SOCKS5 -> "socks5"
            else -> "http"
        }

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .connectTimeout(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }
}
