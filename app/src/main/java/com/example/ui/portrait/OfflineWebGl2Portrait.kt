package com.example.ui.portrait

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Offline-only WebGL2 procedural companion portrait controller and strict
 * zero-network WebView sandbox.
 *
 * Clean-room Kotlin adaptation inspired by `xisnn/Rurea`'s offline WebGL2
 * call-portrait stage (MIT, pinned at `4b4c5f298baab9ab82a5c1df35f17967264c5302`;
 * see `THIRD_PARTY_NOTICES.md`). Uses 100% original procedural GLSL geometry in
 * `assets/portrait/webgl2_portrait.html` (zero third-party character artwork or
 * proprietary Live2D SDKs copied) and blocks all network/file/content loads.
 */
interface PortraitStageSink {
    fun dispatchFrameState(jsCall: String)
}

object OfflineWebGl2Portrait {

    const val ASSET_URL = "file:///android_asset/portrait/webgl2_portrait.html"

    const val OFFLINE_CSP =
        "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:; connect-src 'none'"

    enum class Mood(val wireName: String) {
        IDLE("idle"),
        LISTENING("listening"),
        THINKING("thinking"),
        SPEAKING("speaking"),
        GUARD_HOLD("guard_hold")
    }

    enum class Viseme(val wireName: String) {
        SILENT("silent"),
        A("a"),
        I("i"),
        OU("ou")
    }

    data class PortraitFrameState(
        val mood: Mood = Mood.IDLE,
        val viseme: Viseme = Viseme.SILENT,
        val speechEnergy: Float = 0f,
        val blink: Float = 0f,
        val gazeX: Float = 0f,
        val gazeY: Float = 0f,
        val reduceMotion: Boolean = false
    ) {
        fun clamped(): PortraitFrameState = copy(
            speechEnergy = speechEnergy.coerceIn(0f, 1f),
            blink = blink.coerceIn(0f, 1f),
            gazeX = gazeX.coerceIn(-1f, 1f),
            gazeY = gazeY.coerceIn(-1f, 1f)
        )
    }

    /** Maps normalized speech energy + vowel hint into a clean-room viseme frame. */
    fun deriveViseme(energy: Float, phaseIndex: Int = 0): Viseme {
        val clamped = energy.coerceIn(0f, 1f)
        if (clamped < 0.08f) return Viseme.SILENT
        return when (phaseIndex.mod(3)) {
            0 -> if (clamped > 0.45f) Viseme.A else Viseme.I
            1 -> Viseme.OU
            else -> Viseme.I
        }
    }

    /** Serializes [state] into a fixed-schema JSON call for `window.alteregoSetPortraitState(...)`. */
    fun toJsDispatchCall(state: PortraitFrameState): String {
        val c = state.clamped()
        val json = String.format(
            Locale.US,
            "{\"mood\":\"%s\",\"viseme\":\"%s\",\"energy\":%.3f,\"blink\":%.3f,\"gazeX\":%.3f,\"gazeY\":%.3f,\"reduceMotion\":%s}",
            c.mood.wireName,
            c.viseme.wireName,
            c.speechEnergy,
            c.blink,
            c.gazeX,
            c.gazeY,
            if (c.reduceMotion) "true" else "false"
        )
        return "window.alteregoSetPortraitState&&window.alteregoSetPortraitState($json);"
    }

    /**
     * Strict offline URL allow-list: only the bundled `android_asset/portrait/`
     * HTML stage or `about:blank` may load. Every `http://`, `https://`, `ws://`,
     * `wss://`, `content://`, or arbitrary `file://` path is refused.
     */
    fun isAllowedLocalAssetUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val normalized = url.trim()
        if (normalized == "about:blank") return true
        if (!normalized.startsWith("file:///android_asset/portrait/")) return false
        return !normalized.contains("..") && !normalized.contains('\\')
    }

    /**
     * Hardens an Android [WebView] so the WebGL2 portrait stage runs strictly
     * offline inside `android_asset/portrait/` with network loads disabled.
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun configureIsolatedWebView(webView: WebView): PortraitStageSink {
        webView.settings.apply {
            javaScriptEnabled = true // required for local WebGL2 shader loop only
            blockNetworkLoads = true
            blockNetworkImage = true
            allowFileAccess = true // needed solely for file:///android_asset/portrait/; guarded by WebViewClient below
            allowContentAccess = false
            cacheMode = WebSettings.LOAD_NO_CACHE
            domStorageEnabled = false
            databaseEnabled = false
            setSupportMultipleWindows(false)
            mediaPlaybackRequiresUserGesture = true
        }
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val target = request?.url?.toString()
                return !isAllowedLocalAssetUrl(target)
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val target = request?.url?.toString()
                if (isAllowedLocalAssetUrl(target)) return null
                return WebResourceResponse(
                    "text/plain",
                    "UTF-8",
                    403,
                    "OfflineOnly",
                    mapOf("Content-Security-Policy" to OFFLINE_CSP),
                    ByteArrayInputStream("".toByteArray(StandardCharsets.UTF_8))
                )
            }
        }
        return object : PortraitStageSink {
            override fun dispatchFrameState(jsCall: String) {
                webView.evaluateJavascript(jsCall, null)
            }
        }
    }
}
