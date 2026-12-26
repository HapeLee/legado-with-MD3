package io.legado.app.ui.main

import androidx.compose.runtime.Stable
import io.legado.app.ui.main.my.PrefClickEvent
import kotlinx.collections.immutable.ImmutableList

@Stable
data class MainUiState(
    val destinations: ImmutableList<MainDestination> = MainDestination.mainDestinations,
    val defaultHomePage: String = "bookshelf",
    val showBottomView: Boolean = true,
    val usePagerTopBar: Boolean = false,
    val useFloatingBottomBar: Boolean = false,
    val useFloatingBottomBarLiquidGlass: Boolean = false,
    val labelVisibilityMode: String = "auto",
    val navExtended: Boolean = false,
    val navIconHome: String = "",
    val navIconBookshelf: String = "",
    val navIconExplore: String = "",
    val navIconRss: String = "",
    val navIconMy: String = "",
    val navIconHomeSelected: String = "",
    val navIconBookshelfSelected: String = "",
    val navIconExploreSelected: String = "",
    val navIconRssSelected: String = "",
    val navIconMySelected: String = "",
    val navIconHomeNight: String = "",
    val navIconBookshelfNight: String = "",
    val navIconExploreNight: String = "",
    val navIconRssNight: String = "",
    val navIconMyNight: String = "",
    val navIconHomeNightSelected: String = "",
    val navIconBookshelfNightSelected: String = "",
    val navIconExploreNightSelected: String = "",
    val navIconRssNightSelected: String = "",
    val navIconMyNightSelected: String = "",
    val deepPersonalizationActive: Boolean = false,
    val secondaryThemeColor: Int = 0,
    val secondaryThemeColorNight: Int = 0,
) {
    /**
     * 解析导航图标路径。
     * 未选中：夜间未选中 → 日间未选中；
     * 选中：夜间选中 → 夜间未选中 → 日间选中 → 日间未选中。
     */
    fun resolvedIconPath(destination: MainDestination, selected: Boolean, dark: Boolean): String {
        val dayUnselected = when (destination) {
            MainDestination.Home -> navIconHome
            MainDestination.Bookshelf -> navIconBookshelf
            MainDestination.Explore -> navIconExplore
            MainDestination.Rss -> navIconRss
            MainDestination.My -> navIconMy
        }
        val daySelected = when (destination) {
            MainDestination.Home -> navIconHomeSelected
            MainDestination.Bookshelf -> navIconBookshelfSelected
            MainDestination.Explore -> navIconExploreSelected
            MainDestination.Rss -> navIconRssSelected
            MainDestination.My -> navIconMySelected
        }
        if (!dark) {
            return if (selected) daySelected.ifEmpty { dayUnselected } else dayUnselected
        }
        val nightUnselected = when (destination) {
            MainDestination.Home -> navIconHomeNight
            MainDestination.Bookshelf -> navIconBookshelfNight
            MainDestination.Explore -> navIconExploreNight
            MainDestination.Rss -> navIconRssNight
            MainDestination.My -> navIconMyNight
        }
        if (!selected) return nightUnselected.ifEmpty { dayUnselected }
        val nightSelected = when (destination) {
            MainDestination.Home -> navIconHomeNightSelected
            MainDestination.Bookshelf -> navIconBookshelfNightSelected
            MainDestination.Explore -> navIconExploreNightSelected
            MainDestination.Rss -> navIconRssNightSelected
            MainDestination.My -> navIconMyNightSelected
        }
        return nightSelected
            .ifEmpty { nightUnselected }
            .ifEmpty { daySelected }
            .ifEmpty { dayUnselected }
    }
}

sealed interface MainUiIntent {
    data class SetNavigationRailExpanded(val expanded: Boolean) : MainUiIntent
    data class HandlePreferenceClick(val event: PrefClickEvent) : MainUiIntent
}

sealed interface MainEffect {
    data class OpenUrl(val url: String) : MainEffect
    data class CopyUrl(val url: String) : MainEffect
    data class StartActivity(val destination: Class<*>, val configTag: String? = null) : MainEffect
    data object ExitApp : MainEffect
    data object NavigateToReadRecord : MainEffect
    data object NavigateToHighlightTagRule : MainEffect
    data object NavigateToAbout : MainEffect
}
