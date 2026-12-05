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
}
