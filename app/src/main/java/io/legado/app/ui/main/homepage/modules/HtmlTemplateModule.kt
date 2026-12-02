package io.legado.app.ui.main.homepage.modules

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.WebViewContainerCompose
import io.legado.app.ui.widget.components.text.AppText

private val DEFAULT_HTML_HEIGHT = 320.dp
private val MIN_HTML_HEIGHT = 80.dp
private val MAX_HTML_HEIGHT = 2000.dp
private const val HEIGHT_EPSILON_DP = 8

/**
 * 首页自定义 HTML 模板模块。
 *
 * 模板是用户提供的单文件 HTML（推荐遵循 Reeden 分享模板契约：meta 声明 + mock +
 * window.ReedenShareTemplate.render），由 WebView 渲染。宿主会在页面加载前注入
 * `window.__REEDEN_SHARE_PAYLOAD__`（来自本地阅读数据的真实 payload），并在页面
 * 完成后再次调用 render，确保只写 `render(mock)` 的模板也能切到真实数据。
 *
 * 页面高度由 JS 在有限个时间点采样后一次性上报，避免固定高度截断。WebView 的
 * JS 坐标单位是 CSS 像素，在 `width=device-width` 下 1 CSS px == 1 dp，因此
 * 上报值直接作为 dp 使用。不使用 ResizeObserver/MutationObserver 持续监听，
 * 以免高度上报与 Compose 重组互相触发形成反馈循环导致卡顿/闪退。
 */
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

    // JS 上报的是 CSS 像素，在 WebView 中等价于 dp，直接按 dp 使用
    val contentHeightDp = remember { mutableStateOf(0) }
    val alive = remember { mutableStateOf(true) }
    val bridge = remember {
        HtmlContentBridge(
            onHeight = { dp ->
                if (alive.value && dp > 0 &&
                    kotlin.math.abs(dp - contentHeightDp.value) >= HEIGHT_EPSILON_DP
                ) {
                    contentHeightDp.value = dp
                }
            },
        )
    }
    val loadedKey = remember { mutableStateOf<String?>(null) }
    val pageKey = html + "\n" + payloadJson

    val targetHeight = if (contentHeightDp.value > 0) {
        contentHeightDp.value.dp.coerceIn(MIN_HTML_HEIGHT, MAX_HTML_HEIGHT)
    } else {
        height.coerceIn(MIN_HTML_HEIGHT, MAX_HTML_HEIGHT)
    }

    WebViewContainerCompose(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = MIN_HTML_HEIGHT, max = MAX_HTML_HEIGHT)
            .height(targetHeight),
        createWebView = { context -> createHtmlTemplateWebView(context, bridge) },
        update = { webView ->
            if (loadedKey.value != pageKey) {
                loadedKey.value = pageKey
                contentHeightDp.value = 0
                webView.stopLoading()
                val safePayload = payloadJson.replace("<", "\\u003c")
                val page = buildPage(html, safePayload)
                webView.loadDataWithBaseURL(null, page, "text/html", "utf-8", null)
            }
        },
        onDestroyed = {
            alive.value = false
            loadedKey.value = null
        },
    )
}

/**
 * 注入 payload 与适配样式。Reeden 模板常把画布写死为 420px/375px 宽，
 * 在窄屏 WebView 里会横向溢出被裁掉；这里强制根容器宽度跟随视口。
 */
private fun buildPage(html: String, safePayload: String): String {
    val adapterStyle = """
        <style>
          html, body { width: 100% !important; max-width: 100% !important; margin: 0 !important; }
          img { max-width: 100% !important; }
        </style>
    """.trimIndent()
    val inject = if (safePayload.isBlank() || safePayload == "{}") {
        adapterStyle
    } else {
        "<script>window.__REEDEN_SHARE_PAYLOAD__ = $safePayload;</script>$adapterStyle"
    }
    return html.replaceFirst(
        "<head>",
        "<head>$inject",
        ignoreCase = true,
    ).let {
        if (it == html) "$inject$html" else it
    }
}

private class HtmlContentBridge(
    private val onHeight: (Int) -> Unit,
) {
    @JavascriptInterface
    fun reportHeight(dp: Int) {
        runCatching { onHeight(dp) }
    }
}

/** 实例级配置只在 WebView 创建时执行一次。 */
@SuppressLint("SetJavaScriptEnabled")
private fun createHtmlTemplateWebView(
    context: Context,
    bridge: HtmlContentBridge,
): WebView = WebView(context).apply {
    setBackgroundColor(Color.TRANSPARENT)
    settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        loadsImagesAutomatically = true
        // 自定义模板约定为单文件零外链，禁止其发起网络请求
        blockNetworkLoads = true
        builtInZoomControls = false
        displayZoomControls = false
        textZoom = 100
        layoutAlgorithm = WebSettings.LayoutAlgorithm.NORMAL
    }
    overScrollMode = View.OVER_SCROLL_NEVER
    isVerticalScrollBarEnabled = false
    addJavascriptInterface(bridge, "LegadoHtmlBridge")
    webViewClient = object : WebViewClient() {
        override fun onPageFinished(view: WebView?, url: String?) {
            view?.evaluateJavascript(HEIGHT_SAMPLER_JS, null)
        }
    }
}

/**
 * 在有限个时间点采样内容高度（覆盖 render 异步填充、图片解码、动画首帧），
 * 取最大值只上报一次。上报后 Compose 只重组一次，不会形成反馈循环。
 */
private val HEIGHT_SAMPLER_JS = """
(function () {
  var bridge = window.LegadoHtmlBridge;
  if (!bridge || !bridge.reportHeight) return;

  function applyPayload() {
    try {
      if (window.ReedenShareTemplate && typeof window.ReedenShareTemplate.render === 'function') {
        window.ReedenShareTemplate.render(
          window.__REEDEN_SHARE_PAYLOAD__ || window.ReedenShareTemplateMock
        );
      }
    } catch (e) {}
  }

  // 写死宽度的海报根节点收敛到视口，避免横向溢出被裁切
  function fitWidth() {
    try {
      var vw = document.documentElement.clientWidth || window.innerWidth;
      if (!vw || vw <= 0) return;
      var nodes = document.body ? document.body.children : [];
      for (var i = 0; i < nodes.length; i++) {
        var el = nodes[i];
        if (el.offsetWidth > vw + 1) {
          el.style.setProperty('width', '100%', 'important');
          el.style.setProperty('max-width', '100%', 'important');
        }
      }
    } catch (e) {}
  }

  function measure() {
    try {
      var root = document.documentElement;
      var body = document.body;
      var h = Math.max(root ? root.scrollHeight : 0, body ? body.scrollHeight : 0);
      if (body) {
        for (var i = 0; i < body.children.length; i++) {
          var el = body.children[i];
          var bottom = el.offsetTop + el.offsetHeight;
          if (bottom > h) h = bottom;
        }
      }
      return Math.ceil(h);
    } catch (e) { return 0; }
  }

  var maxHeight = 0;
  function sample() {
    fitWidth();
    var h = measure();
    if (h > maxHeight) maxHeight = h;
  }
  function finish() {
    sample();
    if (maxHeight > 0) {
      try { bridge.reportHeight(maxHeight); } catch (e) {}
    }
  }

  applyPayload();
  // rAF 只跑两帧，覆盖 render 后的首帧布局
  requestAnimationFrame(function () {
    applyPayload();
    sample();
    requestAnimationFrame(sample);
  });
  setTimeout(function () { applyPayload(); sample(); }, 60);
  setTimeout(sample, 200);
  setTimeout(sample, 500);
  setTimeout(finish, 900);
})();
""".trimIndent()
