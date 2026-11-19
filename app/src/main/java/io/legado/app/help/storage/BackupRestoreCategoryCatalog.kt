package io.legado.app.help.storage

import io.legado.app.help.DirectLinkUpload
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ThemeConfigStore
import io.legado.app.model.BookCover

/**
 * 普通应用备份的文件—用户类别目录。
 *
 * 这里只描述 main 现有载荷，不负责扫描、统计或恢复策略；清单和恢复流程都应复用这份目录，
 * 避免各处再次按文件名猜类别。
 */
internal object BackupRestoreCategoryCatalog {

    val filesByCategory: Map<String, List<String>> = linkedMapOf(
        "bookshelf" to listOf("bookshelf.json"),
        "bookmark" to listOf("bookmark.json", "bookMarking.json"),
        "bookGroup" to listOf("bookGroup.json"),
        "bookSource" to listOf("bookSource.json"),
        "rssSource" to listOf("rssSources.json"),
        "rssStar" to listOf("rssStar.json"),
        "replaceRule" to listOf("replaceRule.json"),
        "readRecord" to listOf("readRecord.json", "readRecordDetail.json", "readRecordSession.json"),
        "searchHistory" to listOf("searchHistory.json"),
        "sourceSub" to listOf("sourceSub.json"),
        "txtTocRule" to listOf("txtTocRule.json"),
        "httpTTS" to listOf("httpTTS.json", "httpTtsVoices.json"),
        "keyboardAssists" to listOf("keyboardAssists.json"),
        "dictRule" to listOf("dictRule.json"),
        "homepageModules" to listOf("homepageModules.json"),
        "homepageCustomSets" to listOf("homepageCustomSets.json"),
        "highlightRule" to listOf("highlightRule.json"),
        "highlightTagRule" to listOf("highlightTagRule.json"),
        "tagGroupRule" to listOf("tagGroupRule.json"),
        "server" to listOf("servers.json"),
        "directLinkUploadRule" to listOf(DirectLinkUpload.ruleFileName),
        "readConfig" to listOf(ReadBookConfig.configFileName, ReadBookConfig.shareConfigFileName),
        "themeConfig" to listOf(ThemeConfigStore.configFileName),
        "coverConfig" to listOf(BookCover.configFileName),
        "settings" to listOf("config.xml"),
    )

    val allPayloadFileNames: List<String> = filesByCategory.values.flatten().distinct()

    private val categoryByFileName: Map<String, String> = buildMap {
        filesByCategory.forEach { (category, files) ->
            files.forEach { fileName -> put(fileName, category) }
        }
    }

    fun categoryForFile(fileName: String): String? = categoryByFileName[fileName]
}
