package io.legado.app.ui.main

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 导航图标解析回退链：
 * 未选中：夜间未选中 → 日间未选中；
 * 选中：夜间选中 → 夜间未选中 → 日间选中 → 日间未选中。
 */
class MainContractNavIconTest {

    @Test
    fun `日间按未选中与选中槽位解析`() {
        val state = MainUiState(
            navIconHome = "day-home",
            navIconHomeSelected = "day-home-selected",
        )

        assertEquals(
            "day-home",
            state.resolvedIconPath(MainDestination.Home, selected = false, dark = false),
        )
        assertEquals(
            "day-home-selected",
            state.resolvedIconPath(MainDestination.Home, selected = true, dark = false),
        )
    }

    @Test
    fun `日间选中为空时回退日间未选中`() {
        val state = MainUiState(navIconHome = "day-home")

        assertEquals(
            "day-home",
            state.resolvedIconPath(MainDestination.Home, selected = true, dark = false),
        )
    }

    @Test
    fun `夜间两套齐全时未选中与选中各用夜间槽位`() {
        val state = MainUiState(
            navIconHome = "day-home",
            navIconHomeSelected = "day-home-selected",
            navIconHomeNight = "night-home",
            navIconHomeNightSelected = "night-home-selected",
        )

        assertEquals(
            "night-home",
            state.resolvedIconPath(MainDestination.Home, selected = false, dark = true),
        )
        assertEquals(
            "night-home-selected",
            state.resolvedIconPath(MainDestination.Home, selected = true, dark = true),
        )
    }

    @Test
    fun `夜间选中为空时先回退夜间未选中而不是日间选中`() {
        val state = MainUiState(
            navIconHome = "day-home",
            navIconHomeSelected = "day-home-selected",
            navIconHomeNight = "night-home",
        )

        assertEquals(
            "night-home",
            state.resolvedIconPath(MainDestination.Home, selected = true, dark = true),
        )
    }

    @Test
    fun `夜间两套都为空时深色回退日间同槽位`() {
        val state = MainUiState(
            navIconHome = "day-home",
            navIconHomeSelected = "day-home-selected",
        )

        assertEquals(
            "day-home",
            state.resolvedIconPath(MainDestination.Home, selected = false, dark = true),
        )
        assertEquals(
            "day-home-selected",
            state.resolvedIconPath(MainDestination.Home, selected = true, dark = true),
        )
    }

    @Test
    fun `只有日间未选中时深色选中回退日间未选中`() {
        val state = MainUiState(navIconHome = "day-home")

        assertEquals(
            "day-home",
            state.resolvedIconPath(MainDestination.Home, selected = true, dark = true),
        )
    }

    @Test
    fun `全部槽位为空时返回空串`() {
        val state = MainUiState()

        MainDestination.mainDestinations.forEach { destination ->
            assertEquals("", state.resolvedIconPath(destination, selected = false, dark = false))
            assertEquals("", state.resolvedIconPath(destination, selected = true, dark = false))
            assertEquals("", state.resolvedIconPath(destination, selected = false, dark = true))
            assertEquals("", state.resolvedIconPath(destination, selected = true, dark = true))
        }
    }

    @Test
    fun `五个 tab 的日间夜间槽位互不串用`() {
        val state = MainUiState(
            navIconHome = "day-home",
            navIconBookshelf = "day-bookshelf",
            navIconExplore = "day-explore",
            navIconRss = "day-rss",
            navIconMy = "day-my",
            navIconHomeSelected = "day-home-selected",
            navIconBookshelfSelected = "day-bookshelf-selected",
            navIconExploreSelected = "day-explore-selected",
            navIconRssSelected = "day-rss-selected",
            navIconMySelected = "day-my-selected",
            navIconHomeNight = "night-home",
            navIconBookshelfNight = "night-bookshelf",
            navIconExploreNight = "night-explore",
            navIconRssNight = "night-rss",
            navIconMyNight = "night-my",
            navIconHomeNightSelected = "night-home-selected",
            navIconBookshelfNightSelected = "night-bookshelf-selected",
            navIconExploreNightSelected = "night-explore-selected",
            navIconRssNightSelected = "night-rss-selected",
            navIconMyNightSelected = "night-my-selected",
        )

        MainDestination.mainDestinations.forEach { destination ->
            val route = destination.route
            assertEquals(
                "day-$route",
                state.resolvedIconPath(destination, selected = false, dark = false),
            )
            assertEquals(
                "day-$route-selected",
                state.resolvedIconPath(destination, selected = true, dark = false),
            )
            assertEquals(
                "night-$route",
                state.resolvedIconPath(destination, selected = false, dark = true),
            )
            assertEquals(
                "night-$route-selected",
                state.resolvedIconPath(destination, selected = true, dark = true),
            )
        }
    }
}
