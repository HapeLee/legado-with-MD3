package io.legado.app.help.storage

import androidx.annotation.StringRes
import io.legado.app.R
import io.legado.app.help.DirectLinkUpload
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.help.config.ThemeConfigStore
import io.legado.app.model.BookCover
import java.io.File

/**
 * 普通应用备份的文件—用户类别目录。
 *
 * 这里描述当前普通备份的物理载荷，不负责扫描、统计或恢复策略；
 * 清单和恢复流程都应复用这份目录，避免各处再次按文件名猜类别。
 */
internal object BackupRestoreCategoryCatalog {

    enum class CategoryGroup {
        DATA,
        CONFIG,
        RESOURCE,
    }

    data class CategoryMeta(
        val id: String,
        val group: CategoryGroup,
        val displayName: String,
        @param:StringRes @get:StringRes val titleRes: Int,
        val payloadFiles: List<String> = emptyList(),
        val legacyPayloadFiles: List<String> = emptyList(),
        val resourceDirName: String? = null,
        val isAssociatedResource: Boolean = false,
        val resourceDependencies: Set<String> = emptySet(),
        val isDbIgnorable: Boolean = false,
    )

    const val readSettingsFileName = "readerSettings.json"
    const val legacyReadConfigFileName = ReadBookConfig.configFileName
    const val legacyShareReadConfigFileName = ReadBookConfig.shareConfigFileName

    /** 全部 33 个用户备份/恢复类别的单一权威目录，清单、目录扫描、依赖与统计均由此推导。 */
    val categories: List<CategoryMeta> = listOf(
        CategoryMeta("bookshelf", CategoryGroup.DATA, "书架", R.string.bookshelf, listOf("bookshelf.json")),
        CategoryMeta("bookmark", CategoryGroup.DATA, "书签与划线", R.string.backup_bookmark, listOf("bookmark.json", "bookMarking.json"), isDbIgnorable = true),
        CategoryMeta("bookGroup", CategoryGroup.DATA, "书架分组", R.string.book_group, listOf("bookGroup.json"), isDbIgnorable = true),
        CategoryMeta("bookSeries", CategoryGroup.DATA, "书架系列", R.string.bookshelf_series, listOf("bookSeries.json"), isDbIgnorable = true),
        CategoryMeta("bookSource", CategoryGroup.DATA, "书源", R.string.book_source, listOf("bookSource.json"), isDbIgnorable = true),
        CategoryMeta("rssSource", CategoryGroup.DATA, "订阅源", R.string.rss_source, listOf("rssSources.json"), isDbIgnorable = true),
        CategoryMeta("rssStar", CategoryGroup.DATA, "RSS 收藏", R.string.rss_star, listOf("rssStar.json"), isDbIgnorable = true),
        CategoryMeta("replaceRule", CategoryGroup.DATA, "替换规则", R.string.replace_rule, listOf("replaceRule.json"), isDbIgnorable = true),
        CategoryMeta(
            "readRecord",
            CategoryGroup.DATA,
            "阅读记录",
            R.string.read_record,
            listOf("readRecord.json", "readRecordDetail.json", "readRecordSession.json"),
            isDbIgnorable = true,
        ),
        CategoryMeta("searchHistory", CategoryGroup.DATA, "搜索历史", R.string.search_history, listOf("searchHistory.json"), isDbIgnorable = true),
        CategoryMeta("sourceSub", CategoryGroup.DATA, "书源订阅", R.string.source_sub, listOf("sourceSub.json"), isDbIgnorable = true),
        CategoryMeta("txtTocRule", CategoryGroup.DATA, "TXT 目录规则", R.string.txt_toc_rule, listOf("txtTocRule.json"), isDbIgnorable = true),
        CategoryMeta("httpTTS", CategoryGroup.DATA, "HTTP 朗读源与音色", R.string.http_tts, listOf("httpTTS.json", "httpTtsVoices.json"), isDbIgnorable = true),
        CategoryMeta("keyboardAssists", CategoryGroup.DATA, "键盘辅助", R.string.keyboard_assists, listOf("keyboardAssists.json"), isDbIgnorable = true),
        CategoryMeta("dictRule", CategoryGroup.DATA, "网络辞典规则", R.string.dict_rule, listOf("dictRule.json"), isDbIgnorable = true),
        CategoryMeta("homepageModules", CategoryGroup.DATA, "首页书源模块", R.string.backup_homepage_modules, listOf("homepageModules.json"), isDbIgnorable = true),
        CategoryMeta("homepageCustomSets", CategoryGroup.DATA, "首页自定义合集", R.string.backup_homepage_custom_sets, listOf("homepageCustomSets.json"), isDbIgnorable = true),
        CategoryMeta(
            "highlightRule",
            CategoryGroup.DATA,
            "高亮规则",
            R.string.highlight_rule_config,
            listOf("highlightRule.json"),
            resourceDependencies = setOf("configResources"),
            isDbIgnorable = true,
        ),
        CategoryMeta("highlightTagRule", CategoryGroup.DATA, "标签规则", R.string.highlight_tag_config, listOf("highlightTagRule.json"), isDbIgnorable = true),
        CategoryMeta("tagGroupRule", CategoryGroup.DATA, "标签分组规则", R.string.tag_group_rules, listOf("tagGroupRule.json"), isDbIgnorable = true),
        CategoryMeta("server", CategoryGroup.DATA, "服务器配置", R.string.server_config, listOf("servers.json"), isDbIgnorable = true),
        CategoryMeta("directLinkUploadRule", CategoryGroup.CONFIG, "直链上传配置", R.string.direct_link_upload_config, listOf(DirectLinkUpload.ruleFileName)),
        CategoryMeta(
            "readSettings",
            CategoryGroup.CONFIG,
            "阅读界面、菜单与操作设置",
            R.string.restore_read_settings,
            listOf(readSettingsFileName),
            legacyPayloadFiles = listOf(legacyReadConfigFileName, legacyShareReadConfigFileName),
            resourceDependencies = setOf("backgroundResources", "configResources"),
        ),
        CategoryMeta(
            "themeConfig",
            CategoryGroup.CONFIG,
            "主题与外观设置",
            R.string.backup_theme_settings,
            listOf(BackupConfigPayloadCodec.themeConfigPayloadFileName),
            legacyPayloadFiles = listOf(ThemeConfigStore.configFileName),
            resourceDependencies = setOf("configResources"),
        ),
        CategoryMeta(
            "coverConfig",
            CategoryGroup.CONFIG,
            "封面生成与显示设置",
            R.string.backup_cover_settings,
            listOf(BackupConfigPayloadCodec.coverConfigPayloadFileName),
            legacyPayloadFiles = listOf(BookCover.configFileName),
            resourceDependencies = setOf("configResources"),
        ),
        CategoryMeta(
            "mainNavigation",
            CategoryGroup.CONFIG,
            "主界面导航与底栏设置",
            R.string.backup_main_navigation_settings,
            listOf(BackupConfigPayloadCodec.mainNavigationSettingsFileName),
            resourceDependencies = setOf("configResources"),
        ),
        CategoryMeta(
            "homepageSettings",
            CategoryGroup.CONFIG,
            "首页仪表盘与显示设置",
            R.string.backup_homepage_settings,
            listOf(BackupConfigPayloadCodec.homepageSettingsFileName),
        ),
        CategoryMeta(
            "bookshelfSettings",
            CategoryGroup.CONFIG,
            "书架布局与显示设置",
            R.string.backup_bookshelf_settings,
            listOf(BackupConfigPayloadCodec.bookshelfSettingsFileName),
        ),
        CategoryMeta(
            "mangaSettings",
            CategoryGroup.CONFIG,
            "漫画阅读与显示设置",
            R.string.backup_manga_settings,
            listOf(BackupConfigPayloadCodec.mangaSettingsFileName),
        ),
        CategoryMeta(
            "settings",
            CategoryGroup.CONFIG,
            "应用通用设置",
            R.string.backup_app_settings,
            listOf("config.xml"),
            resourceDependencies = setOf("configResources"),
        ),
        CategoryMeta(
            "bubblePackages",
            CategoryGroup.RESOURCE,
            "段评气泡包",
            R.string.backup_bubble_packages,
            resourceDirName = Backup.bubblePackagesDirName,
        ),
        CategoryMeta(
            "backgroundResources",
            CategoryGroup.RESOURCE,
            "阅读背景图",
            R.string.restore_background_resources,
            resourceDirName = Backup.backgroundDirName,
            isAssociatedResource = true,
        ),
        CategoryMeta(
            "configResources",
            CategoryGroup.RESOURCE,
            "主题与界面资源",
            R.string.restore_config_resources,
            resourceDirName = Backup.configResourceDirName,
            isAssociatedResource = true,
        ),
    )

    val allCategoryIds: List<String> = categories.map { it.id }

    val dbIgnorableCategoryIds: List<String> = categories
        .filter { it.isDbIgnorable }
        .map { it.id }

    val configGroupCategoryIds: Set<String> = categories
        .filterTo(linkedSetOf()) { it.group == CategoryGroup.CONFIG }
        .mapTo(linkedSetOf()) { it.id }

    val standaloneResourceCategoryIds: Set<String> = categories
        .filter { it.group == CategoryGroup.RESOURCE && !it.isAssociatedResource }
        .mapTo(linkedSetOf()) { it.id }

    val associatedResourceCategoryIds: Set<String> = categories
        .filter { it.group == CategoryGroup.RESOURCE && it.isAssociatedResource }
        .mapTo(linkedSetOf()) { it.id }

    val resourceGroupCategoryIds: Set<String> = categories
        .filter { it.group == CategoryGroup.RESOURCE }
        .mapTo(linkedSetOf()) { it.id }

    val resourceDependenciesByCategory: Map<String, Set<String>> = categories
        .filter { it.resourceDependencies.isNotEmpty() }
        .associateTo(linkedMapOf()) { it.id to it.resourceDependencies }

    val displayNameById: Map<String, String> = categories
        .associateTo(linkedMapOf()) { it.id to it.displayName }

    private val categoriesById: Map<String, CategoryMeta> = categories.associateBy { it.id }

    @StringRes
    fun titleResFor(categoryId: String): Int? = categoriesById[categoryId]?.titleRes

    val titleResById: Map<String, Int> = categories
        .associateTo(linkedMapOf()) { it.id to it.titleRes }

    val resourceDirByCategoryId: Map<String, String> = categories
        .mapNotNull { meta -> meta.resourceDirName?.let { meta.id to it } }
        .toMap(linkedMapOf())

    val filesByCategory: Map<String, List<String>> = categories
        .filter { it.payloadFiles.isNotEmpty() }
        .associateTo(linkedMapOf()) { it.id to it.payloadFiles }

    val allPayloadFileNames: List<String> = filesByCategory.values.flatten().distinct()

    /** main 旧备份的兼容载荷。只用于读取兼容，新备份仍只写单文件新格式。 */
    val legacyFilesByCategory: Map<String, List<String>> = categories
        .filter { it.legacyPayloadFiles.isNotEmpty() }
        .associateTo(linkedMapOf()) { it.id to it.legacyPayloadFiles }

    fun payloadFiles(root: File, category: String): List<String> {
        val canonical = filesByCategory[category].orEmpty()
        if (canonical.any { File(root, it).isFile }) return canonical
        return legacyFilesByCategory[category].orEmpty()
    }

    private val categoryByFileName: Map<String, String> = buildMap {
        filesByCategory.forEach { (category, files) ->
            files.forEach { fileName -> put(fileName, category) }
        }
        legacyFilesByCategory.forEach { (category, files) ->
            files.forEach { fileName -> put(fileName, category) }
        }
    }

    fun categoryForFile(fileName: String): String? = categoryByFileName[fileName]
}
