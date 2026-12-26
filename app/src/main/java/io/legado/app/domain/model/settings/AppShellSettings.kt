package io.legado.app.domain.model.settings

data class AppShellSettings(
    val themeMode: String = "0",
    val fontScale: Int = 10,
    val composeEngine: String = "material",
    val showHome: Boolean = true,
    val showDiscovery: Boolean = true,
    val showRss: Boolean = true,
    val showStatusBar: Boolean = true,
    val swipeAnimation: Boolean = true,
    val predictiveBackEnabled: Boolean = true,
    val readerSharedElementEnabled: Boolean = true,
    val showBottomView: Boolean = true,
    /** Oxygen 引擎下用主页面的横划顶栏代替底栏导航与各页顶栏。 */
    val usePagerTopBar: Boolean = false,
    val useFloatingBottomBar: Boolean = false,
    val useFloatingBottomBarLiquidGlass: Boolean = false,
    val tabletInterface: String = "auto",
    val multiPaneMode: String = "auto",
    val labelVisibilityMode: String = "auto",
    val defaultHomePage: String = "bookshelf",
    val mainNavigationOrder: String = "home,bookshelf,explore,rss,my",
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
    val launcherIcon: String = "ic_launcher",
    val navigationAnimationStyle: NavigationAnimationStyle = NavigationAnimationStyle.Default,
    /** 运行时导航动画总开关，仅由 `AppUiConfiguration.applyRuntimeOverrides()` 控制，不落库。 */
    val navigationAnimationEnabled: Boolean = true,
    val textAnimationLevel: TextAnimationLevel = TextAnimationLevel.Slide,
    val eInkGlobalMode: Boolean = false,
)

enum class TextAnimationLevel(val storedValue: String) {
    Slide("slide"),
    Off("off"),
    Subtle("subtle"),
    Standard("standard"),
    Strong("strong");

    companion object {
        fun fromStoredValue(value: String?): TextAnimationLevel =
            entries.firstOrNull { it.storedValue == value } ?: Slide
    }
}

enum class NavigationAnimationStyle(val storedValue: String) {
    Default("default"),
    Miuix("miuix"),
    Scale("scale");

    companion object {
        fun fromStoredValue(value: String?): NavigationAnimationStyle = when (value) {
            "mochi" -> Miuix
            "aosp" -> Scale
            else -> entries.firstOrNull { it.storedValue == value } ?: Default
        }
    }
}
