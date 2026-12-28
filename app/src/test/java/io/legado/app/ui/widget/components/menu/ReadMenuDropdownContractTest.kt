package io.legado.app.ui.widget.components.menu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Source menus keep one controlled anchor and never expose whole-book source management. */
class ReadMenuDropdownContractTest {

    @Test
    fun sourceMenuKeepsConditionalItemsAndAddsChapterRestore() {
        val source = codeOf(TITLE_BAR)
        assertTrue("登录项丢了条件", source.contains("!bookSource?.loginUrl.isNullOrBlank()"))
        assertTrue("付费项丢了条件", source.contains("if (payVisible)"))
        listOf(
            "onLogin()",
            "onPay()",
            "onRestore()",
            "R.string.reader_source_restore",
            "R.string.reader_source_whole_book_default",
            "R.string.reader_source_this_chapter",
            "name = chapterSource.originName",
            "name = bookSource?.bookSourceName.orEmpty()",
            "enabled = !restoring",
            "if (!content.hasContent) return",
        ).forEach { contract ->
            assertTrue("缺少书源菜单契约：$contract", source.contains(contract))
        }
        listOf(
            "ReadMenuSourceEditAction",
            "ReadMenuSourceDisableAction",
            "read_menu_source_edit",
            "read_menu_source_disable",
            "onEdit",
            "onDisable",
            "R.string.edit_source",
            "R.string.disable_source",
            "管理整书书源",
        ).forEach { removed ->
            assertFalse("仍有已移除的书源操作：$removed", source.contains(removed))
        }
    }

    /** 长按二级菜单：两个变体、四个 intent 都必须保留。 */
    @Test
    fun longPressMenuKeepsBothVariants() {
        val source = codeOf(TITLE_BAR)
        assertTrue(
            "换源变体丢失",
            source.contains("ReadMenuLongPressMenu.ChangeSource -> persistentListOf("),
        )
        assertTrue(
            "刷新变体丢失",
            source.contains("ReadMenuLongPressMenu.Refresh -> persistentListOf("),
        )
        listOf(
            "ReadMenuLongPressChangeBook -> onIntent(ReadBookIntent.MenuBookChangeSource)",
            "ReadMenuLongPressChangeChapter -> onIntent(ReadBookIntent.MenuChapterChangeSource)",
            "ReadMenuLongPressRefreshDur -> onIntent(ReadBookIntent.MenuRefreshDur)",
            "ReadMenuLongPressRefreshAfter -> onIntent(ReadBookIntent.MenuRefreshAfter)",
        ).forEach { branch ->
            assertTrue("缺少分派：$branch", source.contains(branch))
        }
        assertTrue("空菜单未短路", source.contains("if (menu == null) return"))
    }

    @Test
    fun sourceMenuUsesControlledRichPopupAndLongPressMenuKeepsAppActionMenu() {
        val source = codeOf(TITLE_BAR)
        assertTrue(source.contains("Box(modifier = modifier)"))
        assertTrue(source.contains("RoundDropdownMenu(\n            expanded = expanded,"))
        assertTrue(source.contains("modifier = Modifier.width(popupWidth)"))
        assertTrue(source.contains(".coerceAtMost(280.dp)"))
        assertTrue(source.contains("Icons.Default.Check"))
        val popup = source.substringAfter("internal fun ReadMenuSourceDropdown(")
            .substringBefore("private fun ReadMenuSourceSummary(")
        assertEquals(3, Regex.escape(".heightIn(min = 48.dp)").toRegex().findAll(popup).count())
        assertEquals(
            "长按菜单仍由调用方 expanded 驱动",
            1,
            Regex("embeddedExpanded = expanded").findAll(source).count(),
        )
        assertEquals(
            "长按菜单不应渲染 trigger",
            1,
            Regex("trigger = \\{\\}").findAll(source).count(),
        )
        assertFalse("仍残留只服务旧菜单的子组件", source.contains("ChangeSourceMenuItems"))
        assertFalse("仍残留只服务旧菜单的子组件", source.contains("RefreshMenuItems"))
        assertFalse("仍引用旧菜单项图标壳", source.contains("MenuItemIcon"))
    }

    @Test
    fun sourceAndChapterUseTheSameSingleLineStyleInBothStates() {
        val source = codeOf(TITLE_BAR)
        val bar = source.substringAfter("internal fun MenuTitleBar(")
            .substringBefore("internal fun ReadMenuSingleChapterBadge(")
        val override = source.substringAfter("private fun ReadMenuChapterSourceLabel(")
            .substringBefore("private fun MenuTitleGlassButton(")
        assertTrue(bar.contains("labelStyle = LegadoTheme.typography.labelSmallEmphasized.copy("))
        assertTrue(bar.contains("labelStyle = labelStyle,"))
        listOf(
            bar.substringAfter("text = state.chapterName,").substringBefore("if (!state.isLocalBook &&"),
            bar.substringAfter("text = state.bookSource.bookSourceName,").substringBefore("} else {"),
            override.substringAfter("text = chapterSourceName,").substringBefore("ReadMenuSingleChapterBadge("),
        ).forEach { label ->
            assertTrue(label.contains("style = labelStyle,"))
            assertTrue(label.contains("maxLines = 1,"))
            assertTrue(label.contains("overflow = TextOverflow.Ellipsis,"))
        }
        assertTrue(override.contains("measure(chapterSourceName, labelStyle, maxLines = 1)"))
        assertFalse("禁止给覆盖态或前缀另设固定字号", Regex("\\d\\.sp\\b").containsMatchIn(override))
    }

    @Test
    fun compactRowMeasuresOnlyItsContentsAndKeepsOneIndependentTouchTarget() {
        val source = codeOf(TITLE_BAR)
        val label = source.substringAfter("private fun ReadMenuChapterSourceLabel(")
            .substringBefore("private fun MenuTitleGlassButton(")
        val visual = label.substringBefore("Modifier.matchParentSize()")
        assertFalse(visual.contains(".heightIn("))
        assertFalse(visual.contains("48.dp"))
        assertTrue(visual.contains("ReadMenuSingleChapterBadge(compactStyle = badgeStyle)"))
        assertTrue(source.contains("if (compact) Modifier.padding(horizontal = 4.dp)"))
        assertTrue(visual.contains("nameSize.height.toDp().coerceAtMost("))
        assertTrue(visual.contains("clearAndSetSemantics"))
        assertEquals(1, Regex("\\.clickable\\(").findAll(label).count())
        val target = label.substringAfter("Modifier.matchParentSize()", "")
        assertTrue(target.contains(".requiredHeightIn(min = 48.dp)"))
        assertTrue(target.contains(".clickable(role = Role.Button"))
        assertTrue(target.contains("contentDescription = description"))
        assertTrue(target.contains("stateDescription = expansion"))
    }

    @Test
    fun summariesKeepFullWrappingNamesAndAreNotActions() {
        val source = codeOf(TITLE_BAR)
            .substringAfter("private fun ReadMenuSourceSummary(")
            .substringBefore("private fun MergedGlassIconButton(")
        assertTrue(source.contains("text = name"))
        assertTrue(source.contains("selected = current"))
        assertFalse(source.contains("maxLines"))
        assertFalse(source.contains("TextOverflow.Ellipsis"))
        assertFalse(source.contains("clickable"))
        assertFalse(source.contains("onClick"))
    }

    @Test
    fun sourceRestoreAndSummaryResourcesMatchImplementation() {
        val root = generateSequence(sourceFile(TITLE_BAR).parentFile) { it.parentFile }
            .first { File(it, "app/src/main/res").isDirectory }
        val resources = File(root, "app/src/main/res")
        listOf("values", "values-zh-rCN", "values-zh-rTW", "values-zh-rHK").forEach { locale ->
            val strings = File(resources, "$locale/strings.xml").readText()
            listOf(
                "reader_source_restore",
                "reader_source_whole_book_default",
                "reader_source_this_chapter",
                "reader_source_single_chapter",
                "reader_source_description",
                "reader_source_open_menu",
            ).forEach { key ->
                assertTrue("$locale 缺少 $key", strings.contains("name=\"$key\""))
            }
        }
        val chinese = File(resources, "values-zh-rCN/strings.xml").readText()
        assertTrue(chinese.contains(">本章恢复默认书源</string>"))
        assertTrue(chinese.contains(">整书默认</string>"))
        assertTrue(chinese.contains(">仅本章</string>"))
    }

    /** 六处调用点各自把所在 Box 交给弹层做锚点。 */
    @Test
    fun everyCallSiteProvidesAnchorContainer() {
        val title = codeOf(TITLE_BAR)
        assertEquals(
            "书源菜单两处调用都应传锚点",
            2,
            Regex(
                "ReadMenuSourceDropdown\\(\\s*expanded = sourceMenuExpanded,\\s*" +
                    "modifier = Modifier\\.matchParentSize\\(\\)"
            ).findAll(title).count(),
        )
        assertTrue(
            "顶栏图标长按入口未传锚点",
            Regex(
                "ReadMenuLongPressDropdown\\(\\s*menu = longPressMenu,\\s*" +
                    "expanded = expandedMenuId == def\\.id,\\s*" +
                    "modifier = Modifier\\.matchParentSize\\(\\)"
            ).findAll(title).count() == 1,
        )
        assertTrue(
            "书籍抽屉入口未传锚点",
            Regex(
                "ReadMenuSourceDropdown\\(\\s*expanded = sourceMenuExpanded,\\s*" +
                    "modifier = Modifier\\.matchParentSize\\(\\)"
            ).findAll(codeOf(BOOK_SHEET)).count() == 1,
        )
        assertTrue(
            "底栏工具按钮入口未传锚点",
            Regex(
                "ReadMenuLongPressDropdown\\(\\s*menu = button\\.longPressMenu,\\s*" +
                    "expanded = expandedMenu,\\s*" +
                    "modifier = Modifier\\.matchParentSize\\(\\)"
            ).findAll(codeOf(TOOL_BAR)).count() == 1,
        )
        assertTrue(
            "浮动图标入口未传锚点",
            Regex(
                "ReadMenuLongPressDropdown\\(\\s*menu = iconDef\\.longPressMenu,\\s*" +
                    "expanded = expandedMenu,\\s*" +
                    "modifier = Modifier\\.matchParentSize\\(\\)"
            ).findAll(codeOf(FLOATING_BAR)).count() == 1,
        )
    }

    /**
     * `ReadBookMenuBarFloating` 的 overflow 菜单没有调用方，本轮连函数一起删除；这条断言防它
     * 被重新长出来（它内含「点击不关菜单」的开关项，一旦复活就会撞上入口「先关再回调」的语义）。
     */
    @Test
    fun deadFloatingOverflowMenuStaysDeleted() {
        val source = codeOf(FLOATING_BAR)
        assertEquals("仍保留旧菜单", 0, Regex("RoundDropdownMenu").findAll(source).count())
        assertFalse("仍保留无调用方的私有菜单函数", source.contains("OverflowDropdownMenu"))
        assertFalse("仍引用旧菜单项图标壳", source.contains("MenuItemIcon"))
        assertTrue("已迁移的长按入口丢失", source.contains("ReadMenuLongPressDropdown("))
    }

    private fun codeOf(path: String): String = sourceOf(path)
        .lineSequence()
        .filterNot { line ->
            val trimmed = line.trimStart()
            trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")
        }
        .joinToString("\n")

    private fun sourceOf(path: String): String = sourceFile(path).readText()

    private fun sourceFile(path: String): File {
        var directory: File? = File("").absoluteFile
        while (directory != null) {
            val candidate = File(directory, "app/src/main/java/$path")
            if (candidate.isFile) return candidate
            directory = directory.parentFile
        }
        error("从 ${File("").absolutePath} 向上找不到 $path")
    }

    private companion object {
        const val TITLE_BAR = "io/legado/app/ui/book/read/ReadBookMenuBarTitle.kt"
        const val BOOK_SHEET = "io/legado/app/ui/book/read/sheet/ReaderBookSheet.kt"
        const val TOOL_BAR = "io/legado/app/ui/book/read/ReadBookMenuBarTool.kt"
        const val FLOATING_BAR = "io/legado/app/ui/book/read/ReadBookMenuBarFloating.kt"
    }
}
