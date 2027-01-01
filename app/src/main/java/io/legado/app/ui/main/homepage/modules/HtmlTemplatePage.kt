package io.legado.app.ui.main.homepage.modules

/**
 * 自定义 HTML 模板页面的组装与注入规则。
 *
 * 这里只放纯 Kotlin 逻辑，方便单测覆盖「payload 注入位置 / 内联脚本转义 / 宽度收敛」这些
 * 出错后很难在 WebView 里复现的细节。渲染与测量仍在 [HtmlTemplateModule]。
 */
internal object HtmlTemplatePage {

    /** 内容自适应后的高度下限（dp）。 */
    const val MIN_HEIGHT_DP = 80

    /** 内容自适应后的高度上限（dp）。 */
    const val MAX_HEIGHT_DP = 2000

    /** `layoutConfig.height` 允许配置的初始高度上限（dp）。 */
    const val MAX_CONFIGURED_HEIGHT_DP = 1200

    /** 未配置 `layoutConfig.height` 时的初始高度（dp）。 */
    const val DEFAULT_HEIGHT_DP = 320

    /**
     * 适配层：CSP 收窄到「无网络、只有内联脚本与 data/blob 资源」，并把写死宽度的
     * Reeden 海报根节点收敛到视口，避免横向溢出被裁。
     */
    private val ADAPTER = """
        <meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline' 'unsafe-eval' blob:; style-src 'unsafe-inline'; img-src data: blob:; media-src data: blob:; font-src data: blob:; form-action 'none'; base-uri 'none'">
        <style>
          html, body { width: 100% !important; max-width: 100% !important; margin: 0 !important; }
          img { max-width: 100% !important; }
        </style>
    """.trimIndent()

    /** 匹配文档开头的 BOM 之外的前导空白/注释 + doctype，用于把注入内容放到 doctype 之后。 */
    private val LEADING_DOCTYPE =
        Regex("""\A(?:\s|<!--[\s\S]*?-->)*<!doctype[^>]*>""", RegexOption.IGNORE_CASE)

    /**
     * 把 payload 与适配层注入模板。
     *
     * payload 为空（`{}`）时不注入任何脚本，模板会回退到 `window.ReedenShareTemplateMock`。
     */
    fun build(html: String, payloadJson: String): String {
        val payload = if (payloadJson.isBlank() || payloadJson == "{}") {
            ""
        } else {
            "<script>window.__REEDEN_SHARE_PAYLOAD__ = ${escapeInlineScript(payloadJson)};</script>"
        }
        val document = html.removePrefix("\uFEFF")
        val insertAt = LEADING_DOCTYPE.find(document)?.range?.last?.plus(1) ?: 0
        return buildString(document.length + ADAPTER.length + payload.length) {
            append(document, 0, insertAt)
            append(ADAPTER)
            append(payload)
            append(document, insertAt, document.length)
        }
    }

    /**
     * 转义要内联进 `<script>` 的 JSON。
     *
     * `</script>` 只要出现任意 `<` 就能闭合脚本块；U+2028/U+2029 在老 JS 引擎的字符串字面量里
     * 是非法换行。两者都必须转成 `\uXXXX` 形式（在 JS 字符串/对象字面量里等价）。
     */
    fun escapeInlineScript(json: String): String = buildString(json.length) {
        for (ch in json) {
            when (ch) {
                '<' -> append("\\u003c")
                '\u2028' -> append("\\u2028")
                '\u2029' -> append("\\u2029")
                else -> append(ch)
            }
        }
    }

    /**
     * 测量内容盒子在文档坐标系里的底边，不使用视口 scrollHeight。
     *
     * 同时对仍然超出视口宽度的直接子节点强制收敛宽度，防止写死 420px/375px 的海报被裁。
     */
    val MEASURE_CONTENT_JS = """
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

    /** 页面加载完成后调用模板的渲染入口；无 payload 时回退到模板自带的预览数据。 */
    val RENDER_PAYLOAD_JS = """
        (function () {
          var template = window.ReedenShareTemplate;
          var payload = window.__REEDEN_SHARE_PAYLOAD__ || window.ReedenShareTemplateMock;
          if (template && typeof template.render === 'function' && payload) template.render(payload);
        })();
    """.trimIndent()
}
