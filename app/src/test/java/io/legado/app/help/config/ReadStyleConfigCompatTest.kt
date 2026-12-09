package io.legado.app.help.config

import com.google.gson.Gson
import io.legado.app.utils.INITIAL_GSON
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 验证原版 Legado（`gedoor/legado`）及旧版/外部异常排版 JSON 经兼容反序列化后的完整性、
 * `tipColor` 迁移、零值/空值修复与合法边界保留。
 */
class ReadStyleConfigCompatTest {

    private val bareGson = Gson()

    @Test
    fun `原版 Legado shareReadConfig 缺失 MD3 字段时补齐安全默认值并保留原有值`() {
        val originalLegadoShareJson = """
            {
              "bgAlpha": 100,
              "bgStr": "#EEEEEE",
              "bgStrEInk": "#FFFFFF",
              "bgStrNight": "#000000",
              "bgType": 0,
              "bgTypeEInk": 0,
              "bgTypeNight": 0,
              "darkStatusIcon": true,
              "darkStatusIconEInk": true,
              "darkStatusIconNight": false,
              "footerMode": 0,
              "footerPaddingBottom": 6,
              "footerPaddingLeft": 16,
              "footerPaddingRight": 16,
              "footerPaddingTop": 6,
              "headerMode": 1,
              "headerPaddingBottom": 0,
              "headerPaddingLeft": 16,
              "headerPaddingRight": 16,
              "headerPaddingTop": 0,
              "letterSpacing": 0.1,
              "lineSpacingExtra": 11,
              "name": "预设5",
              "paddingBottom": 6,
              "paddingLeft": 16,
              "paddingRight": 16,
              "paddingTop": 6,
              "pageAnim": 0,
              "pageAnimEInk": 4,
              "paragraphIndent": "　　",
              "paragraphSpacing": 4,
              "showFooterLine": true,
              "showHeaderLine": false,
              "textBold": 0,
              "textColor": "#3E3D3B",
              "textColorEInk": "#000000",
              "textColorNight": "#ADADAD",
              "textFont": "",
              "textSize": 28,
              "tipColor": 0,
              "tipDividerColor": -1,
              "tipFooterLeft": 1,
              "tipFooterMiddle": 0,
              "tipFooterRight": 4,
              "tipHeaderLeft": 6,
              "tipHeaderMiddle": 0,
              "tipHeaderRight": 5,
              "titleBottomSpacing": 0,
              "titleMode": 0,
              "titleSize": 0,
              "titleTopSpacing": 0,
              "underline": false
            }
        """.trimIndent()

        listOf(bareGson, INITIAL_GSON).forEach { gson ->
            val parsed = parseReadStyleConfig(gson, originalLegadoShareJson).getOrThrow()

            // 原版已有配置原样保留
            assertEquals("预设5", parsed.name)
            assertEquals(28, parsed.textSize)
            assertEquals(11, parsed.lineSpacingExtra)
            assertEquals(4, parsed.paragraphSpacing)
            assertEquals(0, parsed.textBold)
            assertEquals(0, parsed.titleSize)
            assertNull(parsed.titleSizeRelative)
            assertTrue(parsed.isTitleSizeRelative())
            assertEquals(28, parsed.resolvedTitleSizeSp())
            assertEquals(1, parsed.headerMode)
            assertEquals(100, parsed.bgAlpha)
            assertEquals(0, parsed.tipHeaderColor)
            assertEquals(0, parsed.tipFooterColor)

            // MD3 新增字段必须补齐默认安全值（尤其是 titleLineSpacingExtra 不能落成 0）
            assertEquals(12, parsed.titleLineSpacingExtra)
            assertEquals(12, parsed.titleLineSpacingSub)
            assertEquals(12, parsed.headerFontSize)
            assertEquals(12, parsed.footerFontSize)
            assertTrue(parsed.applyHeaderStyle)
            assertEquals(500, parsed.titleBold)
            assertEquals(1f, parsed.titleSegScaling, 0f)
            assertEquals(4, parsed.titleSegDistance)
            assertEquals("", parsed.titleSegFlag)
            assertEquals("", parsed.titleFont)
            assertEquals("", parsed.headerFont)
            assertEquals("", parsed.footerFont)
            assertEquals(2, parsed.getPageAnimSpeed())
            assertTrue(parsed.id.isNotBlank())
            assertNotNull(parsed.highlightRules)
            assertTrue(parsed.highlightRules.isEmpty())
        }
    }

    @Test
    fun `原版 readConfig 数组中的非零 tipColor 自动迁移到页眉和页脚颜色且不覆盖显式配置`() {
        val legacyArrayJson = """
            [
              {
                "name": "微信读书",
                "bgStr": "#F4ECE0",
                "textColor": "#333333",
                "textSize": 22,
                "lineSpacingExtra": 14,
                "tipColor": -10461088
              },
              {
                "name": "已单独配置页眉页脚",
                "textSize": 20,
                "tipColor": -10461088,
                "tipHeaderColor": 0,
                "tipFooterColor": -65536
              },
              {
                "name": "仅显式配置页眉",
                "tipColor": -10461088,
                "tipHeaderColor": -16776961
              }
            ]
        """.trimIndent()

        val list = parseReadStyleConfigList(INITIAL_GSON, legacyArrayJson).getOrThrow()
        assertEquals(3, list.size)

        val weRead = list[0]
        assertEquals("微信读书", weRead.name)
        assertEquals(-10461088, weRead.tipHeaderColor)
        assertEquals(-10461088, weRead.tipFooterColor)
        assertEquals(12, weRead.titleLineSpacingExtra)

        val explicitBoth = list[1]
        assertEquals(0, explicitBoth.tipHeaderColor)
        assertEquals(-65536, explicitBoth.tipFooterColor)

        val explicitHeaderOnly = list[2]
        assertEquals(-16776961, explicitHeaderOnly.tipHeaderColor)
        assertEquals(-10461088, explicitHeaderOnly.tipFooterColor)
    }

    @Test
    fun `已损坏落盘的零值负值与显式 null 字段能被安全修复且不抛 NPE`() {
        val corruptedJson = """
            {
              "name": null,
              "bgStr": null,
              "bgAlpha": 150,
              "textColor": null,
              "textFont": null,
              "titleFont": null,
              "headerFont": null,
              "footerFont": null,
              "paragraphIndent": null,
              "titleSegFlag": null,
              "customTipHeaderLeft": null,
              "highlightRules": null,
              "textSize": 0,
              "headerFontSize": 0,
              "footerFontSize": -4,
              "lineSpacingExtra": 0,
              "titleLineSpacingExtra": 0,
              "titleSegScaling": -2.5
            }
        """.trimIndent()

        val parsed = parseReadStyleConfig(INITIAL_GSON, corruptedJson).getOrThrow()

        assertEquals("", parsed.name)
        assertEquals("#EEEEEE", parsed.bgStr)
        assertEquals(100, parsed.bgAlpha)
        assertEquals("#3E3D3B", parsed.getTextColor())
        assertEquals("", parsed.textFont)
        assertEquals("", parsed.titleFont)
        assertEquals("", parsed.headerFont)
        assertEquals("", parsed.footerFont)
        assertEquals("　　", parsed.paragraphIndent)
        assertEquals("", parsed.titleSegFlag)
        assertEquals("", parsed.customTipHeaderLeft)
        assertTrue(parsed.highlightRules.isEmpty())

        assertEquals(20, parsed.textSize)
        assertEquals(12, parsed.headerFontSize)
        assertEquals(12, parsed.footerFontSize)
        assertEquals(12, parsed.lineSpacingExtra)
        assertEquals(12, parsed.titleLineSpacingExtra)
        assertEquals(1f, parsed.titleSegScaling, 0f)
        assertEquals(24, parsed.resolvedTitleSizeSp())
        assertTrue(parsed.id.isNotBlank())
    }

    @Test
    fun `合法的零值负值自定义参数不会被误改`() {
        val customJson = """
            {
              "name": "紧凑定制",
              "bgAlpha": 0,
              "textSize": 18,
              "lineSpacingExtra": 15,
              "paragraphSpacing": 0,
              "titleSize": -2,
              "titleLineSpacingExtra": 8,
              "titleLineSpacingSub": -5,
              "titleSegScaling": 0.0,
              "letterSpacing": -0.05
            }
        """.trimIndent()

        val parsed = parseReadStyleConfig(INITIAL_GSON, customJson).getOrThrow()

        assertEquals(0, parsed.bgAlpha)
        assertEquals(18, parsed.textSize)
        assertEquals(15, parsed.lineSpacingExtra)
        assertEquals(0, parsed.paragraphSpacing)
        assertEquals(-2, parsed.titleSize)
        assertEquals(16, parsed.resolvedTitleSizeSp())
        assertEquals(8, parsed.titleLineSpacingExtra)
        assertEquals(-5, parsed.titleLineSpacingSub)
        assertEquals(0f, parsed.titleSegScaling, 0f)
        assertEquals(-0.05f, parsed.letterSpacing, 1e-6f)
    }

    @Test
    fun `规范化幂等且重复解析生成独立运行时标识`() {
        val json = """{"name":"幂等验证","tipColor":-10461088,"titleLineSpacingExtra":0}"""

        val first = parseReadStyleConfig(INITIAL_GSON, json).getOrThrow()
        val normalizedAgain = first.normalized()
        assertEquals(first, normalizedAgain)

        val roundTripped = parseReadStyleConfig(INITIAL_GSON, INITIAL_GSON.toJson(first)).getOrThrow()
        assertNotEquals(first.id, roundTripped.id)
        assertEquals(first.copy(id = roundTripped.id), roundTripped)
    }

    @Test
    fun `模拟反射未初始化字段时 normalized 也能修复空字段与零行距`() {
        val raw = ReadBookConfig.Config(
            textSize = 0,
            lineSpacingExtra = 0,
            titleLineSpacingExtra = 0,
            bgAlpha = -10,
            titleSegScaling = Float.NaN,
            id = "",
        )
        // 用反射把非空 String 字段置 null，模拟极端反射绕过构造的场景
        val titleFontField = ReadBookConfig.Config::class.java.getDeclaredField("titleFont")
            .apply { isAccessible = true }
        val rulesField = ReadBookConfig.Config::class.java.getDeclaredField("highlightRules")
            .apply { isAccessible = true }
        titleFontField.set(raw, null)
        rulesField.set(raw, null)

        val fixed = raw.normalized()

        assertEquals(20, fixed.textSize)
        assertEquals(12, fixed.lineSpacingExtra)
        assertEquals(12, fixed.titleLineSpacingExtra)
        assertEquals(0, fixed.bgAlpha)
        assertEquals(1f, fixed.titleSegScaling, 0f)
        assertEquals("", fixed.titleFont)
        assertTrue(fixed.highlightRules.isEmpty())
        assertTrue(fixed.id.isNotBlank())
        assertFalse(fixed.resolvedTitleSizeSp() <= 0)
    }

    @Test
    fun `非对象或空字符串输入返回失败而不是崩溃`() {
        assertTrue(parseReadStyleConfig(INITIAL_GSON, "").isFailure)
        assertTrue(parseReadStyleConfig(INITIAL_GSON, "[]").isFailure)
        assertTrue(parseReadStyleConfigList(INITIAL_GSON, "{}").isFailure)
        assertTrue(parseReadStyleConfigList(INITIAL_GSON, "[123]").isFailure)
    }
}
