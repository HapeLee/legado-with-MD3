package io.legado.app.ui.main.homepage.modules

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.view.View
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.help.http.handleRenderProcessGone
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.WebViewContainerCompose
import io.legado.app.ui.widget.components.button.SecondaryButton
import io.legado.app.ui.widget.components.text.AppText
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

private val DEFAULT_HTML_HEIGHT = 320.dp
private val MIN_HTML_HEIGHT = 80.dp
private val MAX_HTML_HEIGHT = 2000.dp
private val sampleTimesMillis = listOf(60L, 200L, 500L, 900L)

@Composable
fun HtmlTemplateModule(
    html: String,
    payloadJson: String = "{}",
    modifier: Modifier = Modifier,
    height: Dp = DEFAULT_HTML_HEIGHT,
) {
    if (html.isBlank()) {
        AppText(
            text = stringResource(R.string.homepage_html_template_empty),
            style = LegadoTheme.typography.bodyMedium,
            color = LegadoTheme.colorScheme.onSurfaceVariant,
            modifier = modifier.fillMaxWidth(),
        )
        return
    }

    var attempt by remember(html, payloadJson) { mutableIntStateOf(0) }
    key(html, payloadJson, attempt) {
        var readyWebView by remember { mutableStateOf<WebView?>(null) }
        var renderFailed by remember { mutableStateOf(false) }
        var contentHeight by remember { mutableIntStateOf(0) }
        if (renderFailed) {
            SecondaryButton(
                text = stringResource(R.string.load_error_retry),
                onClick = { attempt++ },
                modifier = modifier.fillMaxWidth(),
            )
        } else {
            val targetHeight = if (contentHeight > 0) contentHeight.dp else height
            WebViewContainerCompose(
                modifier = modifier.fillMaxWidth().height(targetHeight.coerceIn(MIN_HTML_HEIGHT, MAX_HTML_HEIGHT)),
                createWebView = { context ->
                    createHtmlTemplateWebView(
                        context = context,
                        onReady = { view ->
                            if (!renderFailed && readyWebView == null) {
                                view.evaluateJavascript(RENDER_PAYLOAD_JS, null)
                                readyWebView = view
                            }
                        },
                        onRenderFailed = { renderFailed = true },
                    ).apply {
                        loadDataWithBaseURL(null, buildPage(html, payloadJson), "text/html", "utf-8", null)
                    }
                },
            )

            LaunchedEffect(readyWebView) {
                val view = readyWebView ?: return@LaunchedEffect
                var maxHeight = 0
                var previousTime = 0L
                for (sampleTime in sampleTimesMillis) {
                    delay(sampleTime - previousTime)
                    if (renderFailed) return@LaunchedEffect
                    val sample = suspendCancellableCoroutine<Int> { continuation ->
                        view.evaluateJavascript(MEASURE_CONTENT_JS) {
                            continuation.resume(it?.toIntOrNull() ?: 0)
                        }
                    }
                    maxHeight = maxOf(sample, maxHeight)
                    previousTime = sampleTime
                }
                contentHeight = maxHeight
            }
        }
    }
}

private val leadingDoctype = Regex("""\A(?:\s|<!--[\s\S]*?-->)*<!doctype[^>]*>""", RegexOption.IGNORE_CASE)

private fun buildPage(html: String, payloadJson: String): String {
    val adapter = """
        <meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline' 'unsafe-eval' blob:; style-src 'unsafe-inline'; img-src data: blob:; media-src data: blob:; font-src data: blob:; form-action 'none'; base-uri 'none'">
        <style>
          html, body { width: 100% !important; max-width: 100% !important; margin: 0 !important; }
          img { max-width: 100% !important; }
        </style>
    """.trimIndent()
    val payload = if (payloadJson == "{}") "" else {
        val safePayload = payloadJson.replace("<", "\\u003c")
        "<script>window.__REEDEN_SHARE_PAYLOAD__ = $safePayload;</script>"
    }
    val document = html.removePrefix("\uFEFF")
    val insertAt = leadingDoctype.find(document)?.range?.last?.plus(1) ?: 0
    return buildString(document.length + adapter.length + payload.length) {
        append(document, 0, insertAt)
        append(adapter)
        append(payload)
        append(document, insertAt, document.length)
    }
}

/** 实例级配置只在 WebView 创建时执行一次。 */
@SuppressLint("SetJavaScriptEnabled", "MissingOnRenderProcessGone")
private fun createHtmlTemplateWebView(
    context: Context,
    onReady: (WebView) -> Unit,
    onRenderFailed: () -> Unit,
): WebView = WebView(context).apply {
    setBackgroundColor(Color.TRANSPARENT)
    settings.apply {
        javaScriptEnabled = true
        allowContentAccess = false
        allowFileAccess = false
        blockNetworkLoads = true
        textZoom = 100
        layoutAlgorithm = WebSettings.LayoutAlgorithm.NORMAL
    }
    overScrollMode = View.OVER_SCROLL_NEVER
    isVerticalScrollBarEnabled = false
    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true

        override fun onPageFinished(view: WebView, url: String) {
            onReady(view)
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            onRenderFailed()
            return view.handleRenderProcessGone()
        }
    }
}

private val RENDER_PAYLOAD_JS = """
    (function () {
      var template = window.ReedenShareTemplate;
      var payload = window.__REEDEN_SHARE_PAYLOAD__ || window.ReedenShareTemplateMock;
      if (template && typeof template.render === 'function' && payload) template.render(payload);
    })();
""".trimIndent()

/** Measure content boxes in document coordinates without using the viewport's scroll height. */
private val MEASURE_CONTENT_JS = """
    (function () {
      var body = document.body;
      if (!body) return 0;
      var viewportWidth = document.documentElement.clientWidth || window.innerWidth;
      var nodes = body.children;
      for (var i = 0; i < nodes.length; i++) {
        var node = nodes[i];
        if (node.offsetWidth > viewportWidth + 1) {
          node.style.setProperty('width', '100%', 'important');
          node.style.setProperty('max-width', '100%', 'important');
        }
      }

      var bottom = body.getBoundingClientRect().bottom;
      for (var i = 0; i < nodes.length; i++) {
        var node = nodes[i];
        var style = getComputedStyle(node);
        if (!node.getClientRects().length || style.position === 'fixed') continue;
        var margin = Math.max(parseFloat(style.marginBottom) || 0, 0);
        bottom = Math.max(bottom, node.getBoundingClientRect().bottom + margin);
      }
      return Math.ceil(bottom + window.scrollY);
    })();
""".trimIndent()
