package io.legado.app.help.storage

import org.junit.Assert.assertEquals
import org.junit.Test

class RestoreChangeStatsCalculatorTest {

    @Test
    fun `counts added updated and deleted items by stable identity`() {
        val before = mapOf(
            "bookSource" to """[{"id":1,"name":"old"},{"id":2,"name":"same"}]""",
        )
        val after = mapOf(
            "bookSource" to """[{"id":1,"name":"new"},{"id":2,"name":"same"},{"id":3,"name":"added"}]""",
        )

        val stats = RestoreChangeStatsCalculator.calculate("bookSource", before, after)

        assertEquals(1, stats.addedCount)
        assertEquals(1, stats.updatedCount)
        assertEquals(0, stats.deletedCount)
    }

    @Test
    fun `counts resource paths independently`() {
        val before = mapOf(
            "backgroundResources" to """{"bg/a.png":"1:old","bg/removed.png":"2:old"}""",
        )
        val after = mapOf(
            "backgroundResources" to """{"bg/a.png":"1:new","bg/added.png":"3:new"}""",
        )

        val stats = RestoreChangeStatsCalculator.calculate("backgroundResources", before, after)

        assertEquals(1, stats.addedCount)
        assertEquals(1, stats.updatedCount)
        assertEquals(1, stats.deletedCount)
    }
    @Test
    fun `counts config keys independently`() {
        val before = mapOf(
            "themeConfig" to """{"appTheme":"old","removed":1}""",
        )
        val after = mapOf(
            "themeConfig" to """{"appTheme":"new","added":2}""",
        )

        val stats = RestoreChangeStatsCalculator.calculate("themeConfig", before, after)

        assertEquals(1, stats.addedCount)
        assertEquals(1, stats.updatedCount)
        assertEquals(1, stats.deletedCount)
    }

    @Test
    fun `counts homepageSettings config keys independently`() {
        val before = mapOf(
            "homepageSettings" to """{"home_dashboard_sections":"recent_book","daily_reading_goal_minutes":30}""",
        )
        val after = mapOf(
            "homepageSettings" to """{"home_dashboard_sections":"recent_book,webdav_backup","daily_reading_goal_minutes":30,"home_source_set_url":"custom://1"}""",
        )

        val stats = RestoreChangeStatsCalculator.calculate("homepageSettings", before, after)

        assertEquals(1, stats.addedCount)
        assertEquals(1, stats.updatedCount)
        assertEquals(0, stats.deletedCount)
    }

    @Test
    fun `counts readSettings fields styles and composite entities without false delete-add pairs`() {
        val readStats = RestoreChangeStatsCalculator.calculate(
            category = "readSettings",
            before = mapOf(
                "readSettings" to """{"keepLight":true,"brightness":50}""",
                "readSettingsStyles" to """[{"name":"Day","textSize":18}]""",
            ),
            after = mapOf(
                "readSettings" to """{"keepLight":false,"brightness":50}""",
                "readSettingsStyles" to """[{"name":"Day","textSize":20}]""",
            ),
        )
        assertEquals(0, readStats.addedCount)
        assertEquals(2, readStats.updatedCount)
        assertEquals(0, readStats.deletedCount)

        val groupStats = RestoreChangeStatsCalculator.calculate(
            category = "bookGroup",
            before = mapOf("bookGroup" to """[{"groupId":1,"groupName":"Old"}]"""),
            after = mapOf("bookGroup" to """[{"groupId":1,"groupName":"New"}]"""),
        )
        assertEquals(0, groupStats.addedCount)
        assertEquals(1, groupStats.updatedCount)
        assertEquals(0, groupStats.deletedCount)

        val rssStarStats = RestoreChangeStatsCalculator.calculate(
            category = "rssStar",
            before = mapOf("rssStar" to """[{"origin":"o1","link":"l1","title":"old"}]"""),
            after = mapOf("rssStar" to """[{"origin":"o1","link":"l1","title":"new"}]"""),
        )
        assertEquals(0, rssStarStats.addedCount)
        assertEquals(1, rssStarStats.updatedCount)
        assertEquals(0, rssStarStats.deletedCount)

        val directLinkStats = RestoreChangeStatsCalculator.calculate(
            category = "directLinkUploadRule",
            before = mapOf("directLinkUploadRule" to """{"uploadUrl":"a","downloadUrlRule":"b"}"""),
            after = mapOf("directLinkUploadRule" to """{"uploadUrl":"c","downloadUrlRule":"b"}"""),
        )
        assertEquals(0, directLinkStats.addedCount)
        assertEquals(1, directLinkStats.updatedCount)
        assertEquals(0, directLinkStats.deletedCount)
    }

    @Test
    fun `streaming list fingerprints match json diff and handle field reordering without false updates`() {
        val beforeFp = linkedMapOf<String, String>()
        val afterFp = linkedMapOf<String, String>()
        RestoreChangeStatsCalculator.collectListFingerprints(
            category = "bookSource",
            snapshotKey = "bookSource",
            items = listOf(
                mapOf("bookSourceUrl" to "https://a.test", "name" to "A", "rule" to "x".repeat(4096)),
                mapOf("bookSourceUrl" to "https://b.test", "name" to "B", "enabled" to true),
            ),
            target = beforeFp,
        )
        RestoreChangeStatsCalculator.collectListFingerprints(
            category = "bookSource",
            snapshotKey = "bookSource",
            items = listOf(
                mapOf("enabled" to true, "name" to "B", "bookSourceUrl" to "https://b.test"),
                mapOf("bookSourceUrl" to "https://a.test", "name" to "A-updated", "rule" to "x".repeat(4096)),
                mapOf("bookSourceUrl" to "https://c.test", "name" to "C"),
            ),
            target = afterFp,
        )

        val stats = RestoreChangeStatsCalculator.calculateFromFingerprints(beforeFp, afterFp)
        assertEquals(1, stats.addedCount)
        assertEquals(1, stats.updatedCount)
        assertEquals(0, stats.deletedCount)
    }

    @Test
    fun `counts readRecord three tables, bookmark and marking, and themeConfigExtras`() {
        val readRecordStats = RestoreChangeStatsCalculator.calculate(
            category = "readRecord",
            before = mapOf(
                "readRecord" to """[{"deviceId":"local","bookName":"A","bookAuthor":"X","readTime":10}]""",
                "readRecordDetail" to """[{"deviceId":"local","bookName":"A","bookAuthor":"X","date":"2026-12-01","readTime":10}]""",
                "readRecordSession" to """[{"deviceId":"local","bookName":"A","bookAuthor":"X","bookUrl":"u1","startTime":1,"endTime":2,"words":100}]""",
            ),
            after = mapOf(
                "readRecord" to """[{"deviceId":"local","bookName":"A","bookAuthor":"X","readTime":20}]""",
                "readRecordDetail" to """[{"deviceId":"local","bookName":"A","bookAuthor":"X","date":"2026-12-01","readTime":10}]""",
                "readRecordSession" to """[{"deviceId":"local","bookName":"A","bookAuthor":"X","bookUrl":"u1","startTime":1,"endTime":2,"words":100},{"deviceId":"local","bookName":"A","bookAuthor":"X","bookUrl":"u1","startTime":3,"endTime":4,"words":50}]""",
            ),
        )
        assertEquals(1, readRecordStats.addedCount)
        assertEquals(1, readRecordStats.updatedCount)
        assertEquals(0, readRecordStats.deletedCount)

        val bookmarkStats = RestoreChangeStatsCalculator.calculate(
            category = "bookmark",
            before = mapOf(
                "bookmark" to """[{"time":1,"bookName":"A","bookAuthor":"X","chapterName":"C1"}]""",
                "bookMarking" to """[{"id":1,"bookName":"A","bookAuthor":"X","note":"old"}]""",
            ),
            after = mapOf(
                "bookmark" to """[{"time":1,"bookName":"A","bookAuthor":"X","chapterName":"C1"}]""",
                "bookMarking" to """[{"id":1,"bookName":"A","bookAuthor":"X","note":"new"},{"id":2,"bookName":"A","bookAuthor":"X","note":"added"}]""",
            ),
        )
        assertEquals(1, bookmarkStats.addedCount)
        assertEquals(1, bookmarkStats.updatedCount)
        assertEquals(0, bookmarkStats.deletedCount)

        val themeStats = RestoreChangeStatsCalculator.calculate(
            category = "themeConfig",
            before = mapOf(
                "themeConfigExtras" to """[{"themeName":"Day","primaryColor":"#111111"},{"themeName":"Removed","primaryColor":"#222222"}]""",
            ),
            after = mapOf(
                "themeConfigExtras" to """[{"themeName":"Day","primaryColor":"#333333"},{"themeName":"Added","primaryColor":"#444444"}]""",
            ),
        )
        assertEquals(1, themeStats.addedCount)
        assertEquals(1, themeStats.updatedCount)
        assertEquals(1, themeStats.deletedCount)
    }

    @Test
    fun `counts singleton extras as single items and ignores readRecordSession auto id`() {
        val coverStats = RestoreChangeStatsCalculator.calculate(
            category = "coverConfig",
            before = mapOf(
                "coverConfigExtras" to """{"enable":true,"searchUrl":"a","coverRule":"b"}""",
            ),
            after = mapOf(
                "coverConfigExtras" to """{"enable":false,"searchUrl":"x","coverRule":"y"}""",
            ),
        )
        assertEquals(0, coverStats.addedCount)
        assertEquals(1, coverStats.updatedCount)
        assertEquals(0, coverStats.deletedCount)

        val shareStats = RestoreChangeStatsCalculator.calculate(
            category = "readSettings",
            before = mapOf(
                "readSettingsShareStyle" to """{"name":"Share","textSize":16,"bgColor":1}""",
            ),
            after = mapOf(
                "readSettingsShareStyle" to """{"name":"Share","textSize":20,"bgColor":2}""",
            ),
        )
        assertEquals(0, shareStats.addedCount)
        assertEquals(1, shareStats.updatedCount)
        assertEquals(0, shareStats.deletedCount)

        val sessionStats = RestoreChangeStatsCalculator.calculate(
            category = "readRecord",
            before = mapOf(
                "readRecordSession" to """[{"id":1,"deviceId":"","bookName":"Book","bookAuthor":"Author","startTime":100,"endTime":200,"words":50}]""",
            ),
            after = mapOf(
                "readRecordSession" to """[{"id":99,"deviceId":"","bookName":"Book","bookAuthor":"Author","startTime":100,"endTime":200,"words":50}]""",
            ),
        )
        assertEquals(0, sessionStats.addedCount)
        assertEquals(0, sessionStats.updatedCount)
        assertEquals(0, sessionStats.deletedCount)
    }
}
