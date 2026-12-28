package io.legado.app.ui.dict

import android.content.Context
import android.content.Intent
import android.content.pm.ResolveInfo
import android.graphics.drawable.Drawable

/** 一个声明支持 ColorDict/GoldenDict 查词协议的设备内辞典应用。 */
data class ColorDictApp(
    val label: String,
    val packageName: String,
    val className: String,
    val action: String,
    val icon: Drawable?,
) {
    /** 设置里持久化的默认应用标识（包名/类名）。 */
    val componentKey: String get() = "$packageName/$className"
}

/**
 * ColorDict 协议并不传选区原始坐标，而是由阅读器把选区位置换算成弹窗几何：
 * [gravity] 指定窗口贴屏幕哪半边，[height] 是选区到该侧屏幕边缘的可用高度，
 * [width] 是建议窗口宽度。见
 * https://blog.socialnmobile.com/2011/01/colordict-api-for-3rd-party-developers.html
 */
data class ColorDictGeometry(
    val gravity: Int,
    val height: Int,
    val width: Int,
)

object ColorDictProtocol {
    const val ACTION_SEARCH = "colordict.intent.action.SEARCH"
    const val ACTION_GOLDENDICT_SEARCH = "goldendict.intent.action.SEARCH"

    private const val EXTRA_QUERY = "EXTRA_QUERY"
    private const val EXTRA_FULLSCREEN = "EXTRA_FULLSCREEN"
    private const val EXTRA_HEIGHT = "EXTRA_HEIGHT"
    private const val EXTRA_WIDTH = "EXTRA_WIDTH"
    private const val EXTRA_GRAVITY = "EXTRA_GRAVITY"
    private const val EXTRA_MARGIN_LEFT = "EXTRA_MARGIN_LEFT"
    private const val EXTRA_MARGIN_TOP = "EXTRA_MARGIN_TOP"
    private const val EXTRA_MARGIN_BOTTOM = "EXTRA_MARGIN_BOTTOM"
    private const val EXTRA_MARGIN_RIGHT = "EXTRA_MARGIN_RIGHT"

    /** 与 Moon+ Reader 一致，四个方向都报 4px；部分辞典也靠它判断是否携带了几何信息。 */
    private const val PROTOCOL_MARGIN = 4

    /** 同一应用可能同时注册多个 action；按此顺序去重，优先 ColorDict，其次 GoldenDict。 */
    private val SEARCH_ACTIONS = listOf(ACTION_SEARCH, ACTION_GOLDENDICT_SEARCH)

    fun queryApps(
        context: Context,
        loadIcons: Boolean = true,
    ): List<ColorDictApp> {
        val pm = context.packageManager
        val seen = HashSet<String>()
        val result = mutableListOf<ColorDictApp>()
        for (action in SEARCH_ACTIONS) {
            val resolveInfos: List<ResolveInfo> = try {
                pm.queryIntentActivities(Intent(action), 0)
            } catch (_: Throwable) {
                emptyList()
            }
            for (resolveInfo in resolveInfos) {
                val activityInfo = resolveInfo.activityInfo ?: continue
                val component = "${activityInfo.packageName}/${activityInfo.name}"
                if (!seen.add(component)) continue
                result.add(
                    ColorDictApp(
                        label = runCatching { resolveInfo.loadLabel(pm).toString() }
                            .getOrDefault(activityInfo.packageName),
                        packageName = activityInfo.packageName,
                        className = activityInfo.name,
                        action = action,
                        icon = if (loadIcons) {
                            runCatching { resolveInfo.loadIcon(pm) }.getOrNull()
                        } else {
                            null
                        },
                    )
                )
            }
        }
        return result
    }

    /**
     * 由选区在可用区域内的位置算弹窗几何：选区中心在下半则窗口贴顶部
     * （高度取选区顶到可用区顶），否则贴底部（高度取选区底到可用区底）。
     * 纯计算，便于单测；坐标以可用区域为基准。
     */
    fun computeGeometry(
        usableWidth: Int,
        usableHeight: Int,
        wordTop: Int,
        wordBottom: Int,
        topGravity: Int,
        bottomGravity: Int,
    ): ColorDictGeometry? {
        if (usableWidth <= 0 || usableHeight <= 0) return null
        val top = wordTop.coerceIn(0, usableHeight)
        val bottom = wordBottom.coerceIn(top, usableHeight)
        val centerY = (top + bottom) / 2
        return if (centerY >= usableHeight / 2) {
            ColorDictGeometry(
                gravity = topGravity,
                height = top.coerceAtLeast(1),
                width = usableWidth,
            )
        } else {
            ColorDictGeometry(
                gravity = bottomGravity,
                height = (usableHeight - bottom).coerceAtLeast(1),
                width = usableWidth,
            )
        }
    }

    fun buildSearchIntent(
        app: ColorDictApp,
        word: String,
        geometry: ColorDictGeometry?,
    ): Intent = Intent(app.action).apply {
        setClassName(app.packageName, app.className)
        putExtra(EXTRA_QUERY, word)
        putExtra(EXTRA_FULLSCREEN, false)
        if (geometry != null) {
            putExtra(EXTRA_GRAVITY, geometry.gravity)
            putExtra(EXTRA_HEIGHT, geometry.height)
            putExtra(EXTRA_WIDTH, geometry.width)
            putExtra(EXTRA_MARGIN_LEFT, PROTOCOL_MARGIN)
            putExtra(EXTRA_MARGIN_TOP, PROTOCOL_MARGIN)
            putExtra(EXTRA_MARGIN_BOTTOM, PROTOCOL_MARGIN)
            putExtra(EXTRA_MARGIN_RIGHT, PROTOCOL_MARGIN)
        }
    }
}
