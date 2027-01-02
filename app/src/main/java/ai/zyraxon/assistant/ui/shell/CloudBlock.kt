// Copyright (c) 2026 onelpawarai. All rights reserved.
package ai.zyraxon.assistant.ui.shell

import ai.zyraxon.assistant.ui.theme.Glass
import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import org.json.JSONObject

/**
 * The chat blocks (charts, maths, graphs, proofs, decisions …) the agent writes in a fence.
 * The cloud chat draws them with its own renderers; the phone shows the very same page for
 * one block in a WebView, so a block looks the same on every surface. Mermaid and plain code
 * keep the phone's own boxes, and so does a block when the cloud cannot be reached.
 */
object CloudBlocks {
    private const val ORIGIN = "https://zyraxon-pro-x.lovable.app"
    val origin: String get() = ORIGIN

    val fences: Set<String> = setOf(
        "chart", "datatable", "tabs", "diff", "patch", "tip", "note", "info", "important", "warning", "danger",
        "success", "callout", "fold", "details", "cards", "timeline", "compare", "math", "latex", "tex", "preview",
        "solution", "verify", "evidence", "plot", "geometry", "calc", "proof", "matrix", "exercise", "quiz", "decide",
        "walkthrough", "decisiontree", "whatif", "flashcards", "codewalk", "beforeafter", "radar", "concept", "chrono",
        "gantt", "orgchart", "source", "risk",
    )

    fun draws(lang: String): Boolean = lang.trim().substringBefore(':').trim().lowercase() in fences

    fun url(lang: String, text: String, light: Boolean): String {
        val payload = JSONObject()
            .put("id", "phone")
            .put("lang", lang.trim().substringBefore(':').trim().lowercase())
            .put("text", text)
            .put("mode", if (light) "light" else "dark")
            .toString()
        val encoded = Base64.encodeToString(payload.toByteArray(Charsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        return "$ORIGIN/embed/block#$encoded"
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun CloudBlock(lang: String, text: String, fallback: @Composable () -> Unit) {
    var heightDp by remember { mutableIntStateOf(120) }
    var ready by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val light = Glass.isLight
    val address = remember(lang, text, light) { CloudBlocks.url(lang, text, light) }

    // Offline, or the cloud did not answer: the plain code box instead of an empty gap.
    LaunchedEffect(address) {
        delay(15_000)
        if (!ready) failed = true
    }
    if (failed) {
        fallback()
        return
    }
    AndroidView(
        modifier = Modifier.fillMaxWidth().height(heightDp.dp),
        factory = { context ->
            val main = Handler(Looper.getMainLooper())
            WebView(context).apply {
                setBackgroundColor(AndroidColor.TRANSPARENT)
                isVerticalScrollBarEnabled = false
                isHorizontalScrollBarEnabled = false
                overScrollMode = android.view.View.OVER_SCROLL_NEVER
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                // This page only ever shows the cloud's own block renderer: no
                // local files, and no way to wander off to another site while the
                // height bridge below is attached.
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                addJavascriptInterface(object {
                    @JavascriptInterface
                    fun height(px: Int) {
                        main.post {
                            ready = true
                            heightDp = px.coerceIn(40, 4000)
                        }
                    }
                }, "ZyraxonBlock")
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                        !request.url.toString().startsWith(CloudBlocks.origin)

                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                        if (request.isForMainFrame) failed = true
                    }
                }
                loadUrl(address)
            }
        },
        update = { view ->
            if (view.url != address && view.tag != address) {
                view.tag = address
                view.loadUrl(address)
            }
        },
    )
}
