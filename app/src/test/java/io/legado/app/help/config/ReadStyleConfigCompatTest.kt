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
 * 不兼容字段丢弃回退默认值、零值/空值/非有限值修复、合法边界保留与恢复前预校验。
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

            // 原版已有配置原样保留（含 pageAnimEInk=4 原值保留）
            assertEquals("预设5", parsed.name)
            assertEquals(28, parsed.textSize)
            assertEquals(11, parsed.lineSpacingExtra)
            assertEquals(4, parsed.paragraphSpacing)
            assertEquals(0, parsed.textBold)
            assertEquals(0, parsed.titleSize)
            assertEquals(0, parsed.getPageAnim())
            assertEquals(4, parsed.getPageAnimEInk())
            assertNull(parsed.titleSizeRelative)
            assertTrue(parsed.isTitleSizeRelative())
            assertEquals(28, parsed.resolvedTitleSizeSp())
            assertEquals(1, parsed.headerMode)
            assertEquals(0, parsed.footerMode)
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
    fun `原版 readConfig 脱敏样本丢弃过时 tipColor 并保留翻页动画与背景图原值`() {
        val baselineArrayJson = """
            [
              {
                "name": "微信读书",
                "bgStr": "#F4ECE0",
                "textColor": "#333333",
                "textSize": 25,
                "titleSize": 4,
                "lineSpacingExtra": 11,
                "letterSpacing": 0.0,
                "textBold": 0,
                "pageAnim": 2,
                "pageAnimEInk": 3,
                "tipColor": -10461088
              },
              {
                "name": "",
                "bgType": 1,
                "bgStr": "宁静夜色.jpg",
                "textColor": "#ffdccaa5",
                "textSize": 28,
                "pageAnim": 4,
                "pageAnimEInk": 4
              },
              {
                "name": "已显式配置页眉页脚",
                "tipColor": -10461088,
                "tipHeaderColor": -16776961,
                "tipFooterColor": -65536
              }
            ]
        """.trimIndent()

        val list = parseReadStyleConfigList(INITIAL_GSON, baselineArrayJson).getOrThrow()
        assertEquals(3, list.size)

        val weRead = list[0]
        assertEquals("微信读书", weRead.name)
        assertEquals(0, weRead.tipHeaderColor)
        assertEquals(0, weRead.tipFooterColor)
        assertEquals(2, weRead.getPageAnim())
        assertEquals(3, weRead.getPageAnimEInk())
        assertEquals(12, weRead.titleLineSpacingExtra)

        val nightAsset = list[1]
        assertEquals("", nightAsset.name)
        assertEquals(1, nightAsset.bgType)
        assertEquals("宁静夜色.jpg", nightAsset.bgStr)
        assertEquals(4, nightAsset.getPageAnim())
        assertEquals(4, nightAsset.getPageAnimEInk())

        val explicitBoth = list[2]
        assertEquals(-16776961, explicitBoth.tipHeaderColor)
        assertEquals(-65536, explicitBoth.tipFooterColor)
    }

    @Test
    fun `已损坏落盘的零值负值越界值与显式 null 字段能被丢弃并回退默认值且不抛 NPE`() {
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

        // 负值 bgAlpha 同样丢弃并回退默认值 100
        val negativeAlpha = parseReadStyleConfig(INITIAL_GSON, """{"bgAlpha": -10}""").getOrThrow()
        assertEquals(100, negativeAlpha.bgAlpha)
    }

    @Test
    fun `不兼容类型的脏字段只丢弃该字段并保留默认值与同对象其他合法字段`() {
        val mixedDirtyJson = """
            {
              "name": "局部脏数据",
              "textColor": "#112233",
              "paragraphSpacing": 8,
              "bgAlpha": "abc",
              "textBold": true,
              "textSize": {},
              "lineSpacingExtra": 12.5,
              "titleTopSpacing": 99999999999999,
              "titleSizeRelative": "yes",
              "underline": "true",
              "letterSpacing": "invalid",
              "bgStr": 12345,
              "highlightRules": {"unexpected": 1},
              "unknownObsoleteKey": [1, 2, 3]
            }
        """.trimIndent()

        listOf(bareGson, INITIAL_GSON).forEach { gson ->
            val parsed = parseReadStyleConfig(gson, mixedDirtyJson).getOrThrow()

            // 同对象的合法字段完整保留
            assertEquals("局部脏数据", parsed.name)
            assertEquals("#112233", parsed.getTextColor())
            assertEquals(8, parsed.paragraphSpacing)

            // 类型不兼容字段全部丢弃，回退各自默认值
            assertEquals(100, parsed.bgAlpha)
            assertEquals(500, parsed.textBold)
            assertEquals(20, parsed.textSize)
            assertEquals(12, parsed.lineSpacingExtra)
            assertEquals(0, parsed.titleTopSpacing)
            assertNull(parsed.titleSizeRelative)
            assertFalse(parsed.underline)
            assertEquals(0.1f, parsed.letterSpacing, 1e-6f)
            assertEquals("#EEEEEE", parsed.bgStr)
            assertTrue(parsed.highlightRules.isEmpty())
        }
    }

    @Test
    fun `highlightRules 清洗非对象条目及条目内脏子字段并保留可空字段与合法值`() {
        val json = """
            {
              "name": "含高亮规则",
              "highlightRules": [
                null,
                123,
                "bad",
                [],
                {
                  "id": "",
                  "name": "对话高亮",
                  "pattern": "「.*?」",
                  "enabled": "not-bool",
                  "textColor": -65536,
                  "bgColor": null,
                  "underlineColor": "not-int",
                  "bgImage": "bubble.png",
                  "configName": "[\"默认\"]",
                  "fontSizeOffset": 1.5,
                  "underlineWidth": "bad",
                  "bgImageScale": 1e999,
                  "unknownField": true
                }
              ]
            }
        """.trimIndent()

        listOf(bareGson, INITIAL_GSON).forEach { gson ->
            val parsed = parseReadStyleConfig(gson, json).getOrThrow()
            assertEquals(1, parsed.highlightRules.size)

            val rule = parsed.highlightRules.single()
            assertTrue(rule.id.isNotBlank())
            assertEquals("对话高亮", rule.name)
            assertEquals("「.*?」", rule.pattern)
            assertTrue(rule.enabled)
            assertEquals(-65536, rule.textColor)
            assertNull(rule.bgColor)
            assertNull(rule.underlineColor)
            assertEquals("bubble.png", rule.bgImage)
            assertEquals("[\"默认\"]", rule.configName)
            assertEquals(0, rule.fontSizeOffset)
            assertEquals(1f, rule.underlineWidth, 0f)
            assertEquals(1f, rule.bgImageScale, 0f)
        }
    }

    @Test
    fun `非有限浮点负值绘制参数空白颜色串与越界枚举丢弃回退默认值且保留 titleSegScaling 上限截断`() {
        val jsonWithOverflowAndInvalidValues = """
            {
              "bgType": 9,
              "bgTypeNight": -1,
              "bgTypeEInk": 3,
              "bgStr": "   ",
              "bgStrNight": "",
              "bgStrEInk": "\t",
              "textColor": "",
              "textColorNight": "  ",
              "textColorEInk": "",
              "textAccentColor": "",
              "shadowColor": " ",
              "underlineColor": "",
              "pageAnimSpeed": 9,
              "titleMode": 5,
              "headerMode": -1,
              "footerMode": 2,
              "shadowRadius": -4.0,
              "underlineHeight": -2,
              "dottedBase": -1.5,
              "dottedRatio": -0.5,
              "letterSpacing": 1e999,
              "titleSegScaling": 1e999
            }
        """.trimIndent()

        val fromJson = parseReadStyleConfig(INITIAL_GSON, jsonWithOverflowAndInvalidValues).getOrThrow()
        assertEquals(0, fromJson.bgType)
        assertEquals(0, fromJson.bgTypeNight)
        assertEquals(0, fromJson.bgTypeEInk)
        assertEquals("#EEEEEE", fromJson.bgStr)
        assertEquals("#000000", fromJson.bgStrNight)
        assertEquals("#FFFFFF", fromJson.bgStrEInk)
        assertEquals("#3E3D3B", fromJson.getTextColor())
        assertEquals("#ADADAD", fromJson.getTextColorNight())
        assertEquals("#000000", fromJson.getTextColorEInk())
        assertEquals(2, fromJson.getPageAnimSpeed())
        assertEquals(0, fromJson.titleMode)
        assertEquals(0, fromJson.headerMode)
        assertEquals(0, fromJson.footerMode)
        assertEquals(16f, fromJson.shadowRadius, 0f)
        assertEquals(1, fromJson.underlineHeight)
        assertEquals(6f, fromJson.dottedBase, 0f)
        assertEquals(6f, fromJson.dottedRatio, 0f)
        assertEquals(0.1f, fromJson.letterSpacing, 1e-6f)
        assertEquals(1f, fromJson.titleSegScaling, 0f)

        // titleSegScaling 有限值 > 2f 保留上限截断为 2f
        val clampedScaling = parseReadStyleConfig(INITIAL_GSON, """{"titleSegScaling": 3.5}""").getOrThrow()
        assertEquals(2f, clampedScaling.titleSegScaling, 0f)

        // 直接调用 normalized() 处理 Kotlin 层 Infinity / NaN 与负值
        val fromKotlin = ReadBookConfig.Config(
            shadowRadius = Float.POSITIVE_INFINITY,
            shadowDx = Float.NEGATIVE_INFINITY,
            shadowDy = Float.NaN,
            letterSpacing = Float.POSITIVE_INFINITY,
            titleSegScaling = Float.POSITIVE_INFINITY,
            dottedBase = Float.NaN,
            dottedRatio = Float.NEGATIVE_INFINITY,
            underlineHeight = -3,
        ).normalized()
        assertEquals(16f, fromKotlin.shadowRadius, 0f)
        assertEquals(1f, fromKotlin.shadowDx, 0f)
        assertEquals(1f, fromKotlin.shadowDy, 0f)
        assertEquals(0.1f, fromKotlin.letterSpacing, 1e-6f)
        assertEquals(1f, fromKotlin.titleSegScaling, 0f)
        assertEquals(6f, fromKotlin.dottedBase, 0f)
        assertEquals(6f, fromKotlin.dottedRatio, 0f)
        assertEquals(1, fromKotlin.underlineHeight)

        // 非纯色背景类型（bgType != 0）允许空 bgStr 不被改写为颜色默认值
        val imageBgEmpty = parseReadStyleConfig(INITIAL_GSON, """{"bgType": 1, "bgStr": ""}""").getOrThrow()
        assertEquals(1, imageBgEmpty.bgType)
        assertEquals("", imageBgEmpty.bgStr)
    }

    @Test
    fun `合法的零值负值自定义参数不会被误改`() {
        val customJson = """
            {
              "name": "紧凑定制",
              "bgAlpha": 0,
              "bgType": 2,
              "pageAnimSpeed": 3,
              "textSize": 18,
              "lineSpacingExtra": 15,
              "paragraphSpacing": 0,
              "titleMode": 2,
              "headerMode": 2,
              "footerMode": 1,
              "titleSize": -2,
              "titleLineSpacingExtra": 8,
              "titleLineSpacingSub": -5,
              "titleSegScaling": 0.0,
              "letterSpacing": -0.05,
              "shadowRadius": 0.0,
              "underlineHeight": 0,
              "dottedBase": 0.0,
              "dottedRatio": 0.0
            }
        """.trimIndent()

        val parsed = parseReadStyleConfig(INITIAL_GSON, customJson).getOrThrow()

        assertEquals(0, parsed.bgAlpha)
        assertEquals(2, parsed.bgType)
        assertEquals(3, parsed.getPageAnimSpeed())
        assertEquals(18, parsed.textSize)
        assertEquals(15, parsed.lineSpacingExtra)
        assertEquals(0, parsed.paragraphSpacing)
        assertEquals(2, parsed.titleMode)
        assertEquals(2, parsed.headerMode)
        assertEquals(1, parsed.footerMode)
        assertEquals(-2, parsed.titleSize)
        assertEquals(16, parsed.resolvedTitleSizeSp())
        assertEquals(8, parsed.titleLineSpacingExtra)
        assertEquals(-5, parsed.titleLineSpacingSub)
        assertEquals(0f, parsed.titleSegScaling, 0f)
        assertEquals(-0.05f, parsed.letterSpacing, 1e-6f)
        assertEquals(0f, parsed.shadowRadius, 0f)
        assertEquals(0, parsed.underlineHeight)
        assertEquals(0f, parsed.dottedBase, 0f)
        assertEquals(0f, parsed.dottedRatio, 0f)
    }

    @Test
    fun `规范化幂等且重复解析生成独立运行时标识`() {
        val json = """{"name":"幂等验证","tipColor":-10461088,"titleLineSpacingExtra":0}"""

        val first = parseReadStyleConfig(INITIAL_GSON, json).getOrThrow()
        assertEquals(0, first.tipHeaderColor)
        assertEquals(0, first.tipFooterColor)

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
        assertEquals(100, fixed.bgAlpha)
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

    @Test
    fun `恢复前预校验拒绝损坏和空列表配置并放行有效配置`() {
        assertTrue(validateReadStyleConfigListForRestore(INITIAL_GSON, "").isFailure)
        assertTrue(validateReadStyleConfigListForRestore(INITIAL_GSON, "{not-json").isFailure)
        assertTrue(validateReadStyleConfigListForRestore(INITIAL_GSON, "{}").isFailure)
        assertTrue(validateReadStyleConfigListForRestore(INITIAL_GSON, "[]").isFailure)
        assertTrue(validateReadStyleConfigListForRestore(INITIAL_GSON, "[null]").isFailure)
        assertTrue(validateReadStyleConfigListForRestore(INITIAL_GSON, "[123]").isFailure)

        val valid = validateReadStyleConfigListForRestore(
            INITIAL_GSON,
            """[{"name":"基线样式","bgAlpha":"bad","pageAnim":4}]""",
        ).getOrThrow()
        assertEquals(1, valid.size)
        assertEquals("基线样式", valid[0].name)
        assertEquals(100, valid[0].bgAlpha)
        assertEquals(4, valid[0].getPageAnim())
    }
}
