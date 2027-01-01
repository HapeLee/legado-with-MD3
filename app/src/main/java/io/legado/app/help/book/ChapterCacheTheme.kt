package io.legado.app.help.book

import io.legado.app.data.entities.BookSource
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ReadStyleResolver
import io.legado.app.help.config.ReadStyleResolver.ReadStyleMode
import io.legado.app.utils.GSON
import io.legado.app.utils.MD5Utils
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** 同一次章节解析中的所有页面共用一个配色快照。 */
internal class ChapterCacheTheme(
    private val config: ReadBookConfig.Config,
    mode: ReadStyleMode,
) : AbstractCoroutineContextElement(Key) {
    private val background = ReadStyleResolver.currentBackground(config, mode)
    private val textColor = when (mode) {
        ReadStyleMode.Day -> config.getTextColor()
        ReadStyleMode.Night -> config.getTextColorNight()
        ReadStyleMode.EInk -> config.getTextColorEInk()
    }

    val fingerprint = MD5Utils.md5Encode16(
        "${mode.name}:${background.type}:${textColor.length}:$textColor:${background.value}"
    )

    fun isCurrent(): Boolean = fingerprint == capture().fingerprint

    fun configJson(): String = GSON.toJson(GSON.toJsonTree(config).asJsonObject.apply {
        addProperty("bgStr", background.value)
        addProperty("bgType", background.type)
        addProperty("textColor", textColor)
    })

    fun configMap(): Map<String, Any> = config.toMap() + mapOf(
        "bgStr" to background.value,
        "bgType" to background.type,
        "textColor" to textColor,
    )

    companion object Key : CoroutineContext.Key<ChapterCacheTheme> {
        fun isHttpImage(src: String): Boolean =
            src.startsWith("https://", ignoreCase = true) || src.startsWith("http://", ignoreCase = true)

        fun forImage(source: BookSource?, src: String): ChapterCacheTheme? =
            if (isHttpImage(src)) current(source) else null

        fun current(source: BookSource?): ChapterCacheTheme? =
            if (source?.ruleContent?.themeAware == true) {
                capture()
            } else {
                null
            }

        internal fun capture() = ChapterCacheTheme(ReadBookConfig.durConfig, ReadStyleResolver.currentMode())
    }
}
