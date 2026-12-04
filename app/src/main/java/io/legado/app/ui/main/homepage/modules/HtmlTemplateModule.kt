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
import androidx.compose.runtime.saveable.rememberSaveable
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

private val MIN_HTML_HEIGHT = HtmlTemplatePage.MIN_HEIGHT_DP.dp
private val MAX_HTML_HEIGHT = HtmlTemplatePage.MAX_HEIGHT_DP.dp

/** 采样间隔：足够密以捕捉字体/图片导致的回流，又不至于让 evaluateJavascript 成为负担。 */
private const val SAMPLE_INTERVAL_MS = 150L

/** 最短采样窗口：模板里的延迟图片通常在这段时间内完成布局。 */
private const val MIN_SAMPLE_WINDOW_MS = 900L

/** 最长采样窗口：动态内容一直不收敛时也要给出一个高度，避免卡片永久空白。 */
private const val MAX_SAMPLE_WINDOW_MS = 3_000L

/** 连续多少次高度不变视为收敛。 */
private const val STABLE_SAMPLE_COUNT = 3

@Composable
fun HtmlTemplateModule(
    html: String,
    payloadJson: String = "{}",
    modifier: Modifier = Modifier,
    height: Dp = HtmlTemplatePage.DEFAULT_HEIGHT_DP.dp,
    autoHeight: Boolean = true,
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

    // 放在 key 之外：payload 刷新会重建 WebView，但高度沿用上一轮测量结果，避免卡片跳变。
    var lastContentHeight by rememberSaveable(html) { mutableIntStateOf(0) }
    var attempt by remember(html, payloadJson) { mutableIntStateOf(0) }
    key(html, payloadJson, attempt) {
        var readyWebView by remember { mutableStateOf<WebView?>(null) }
        var renderFailed by remember { mutableStateOf(false) }
        var contentHeight by remember { mutableIntStateOf(lastContentHeight) }
        if (renderFailed) {
            SecondaryButton(
                text = stringResource(R.string.load_error_retry),
                onClick = { attempt++ },
                modifier = modifier.fillMaxWidth(),
            )
        } else {
            val measured = contentHeight.coerceIn(HtmlTemplatePage.MIN_HEIGHT_DP, HtmlTemplatePage.MAX_HEIGHT_DP)
            val targetHeight = if (autoHeight && measured > 0) {
                measured.dp
            } else {
                height.coerceIn(MIN_HTML_HEIGHT, MAX_HTML_HEIGHT)
            }
            WebViewContainerCompose(
                modifier = modifier.fillMaxWidth().height(targetHeight),
                createWebView = { context ->
                    createHtmlTemplateWebView(
                        context = context,
                        onReady = { view ->
                            if (!renderFailed && readyWebView == null) {
                                view.evaluateJavascript(HtmlTemplatePage.RENDER_PAYLOAD_JS, null)
                                readyWebView = view
                            }
                        },
                        onRenderFailed = { renderFailed = true },
                    ).apply {
                        loadDataWithBaseURL(
                            null,
                            HtmlTemplatePage.build(html, payloadJson),
                            "text/html",
                            "utf-8",
                            null,
                        )
                    }
                },
            )

            LaunchedEffect(readyWebView, autoHeight) {
                val view = readyWebView ?: return@LaunchedEffect
                if (!autoHeight) return@LaunchedEffect
                var elapsed = 0L
                var maxHeight = 0
                var stableCount = 0
                while (elapsed < MAX_SAMPLE_WINDOW_MS) {
                    delay(SAMPLE_INTERVAL_MS)
                    elapsed += SAMPLE_INTERVAL_MS
                    if (renderFailed) return@LaunchedEffect
                    val sample = measureContentHeight(view)
                    if (sample > maxHeight + 1) {
                        maxHeight = sample
                        stableCount = 0
                    } else {
                        stableCount++
                    }
                    if (elapsed >= MIN_SAMPLE_WINDOW_MS && stableCount >= STABLE_SAMPLE_COUNT) break
                }
                if (maxHeight > 0) {
                    lastContentHeight = maxHeight
                    contentHeight = maxHeight
                }
            }
        }
    }
}

private suspend fun measureContentHeight(view: WebView): Int =
    suspendCancellableCoroutine { continuation ->
        view.evaluateJavascript(HtmlTemplatePage.MEASURE_CONTENT_JS) {
            continuation.resume(it?.toIntOrNull() ?: 0)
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
