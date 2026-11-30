package io.legado.app.ui.widget.components

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.layout.Divider as CouiDivider
import com.itos.coui.shape.CouiShape
import com.itos.coui.text.CouiTextKind
import com.itos.coui.text.Text as CouiText
import io.legado.app.ui.theme.ComposeEngine
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.LocalAppUiConfiguration
import io.legado.app.ui.widget.components.divider.SettingItemDivider
import io.legado.app.ui.widget.components.title.AdaptiveTitle
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import ui.feice.mochi.list.MochiListCard
import ui.feice.mochi.list.MochiListDefaults
import ui.feice.mochi.list.MochiListSectionHeader
import ui.feice.mochi.shape.MochiRoundedRectangle

internal val LocalMochiSettingsGroup = staticCompositionLocalOf { false }
internal val LocalCouiSettingsGroup = staticCompositionLocalOf<CouiSettingsGroupState?> { null }

internal class CouiSettingsGroupState {
    var coordinates: LayoutCoordinates? = null
}

val LocalSplicedColumnGroupState = compositionLocalOf { SplicedColumnGroupState(
    enableItemDivider = false,
    currentIndex = { 0 },
    incrementIndex = { }
) }

data class SplicedColumnGroupState(
    val enableItemDivider: Boolean,
    val currentIndex: () -> Int,
    val incrementIndex: () -> Unit
)

@Composable
fun SplicedColumnGroup(
    modifier: Modifier = Modifier,
    title: String = "",
    items: @Composable ColumnScope.() -> Unit,
) {
    val composeEngine = LegadoTheme.composeEngine
    val uiConfig = LocalAppUiConfiguration.current
    val themeSettings = uiConfig.theme
    val isEInkTheme = uiConfig.appShell.eInkGlobalMode || themeSettings.appTheme == "4"
    val enableItemDivider = themeSettings.enableItemDivider
    val cornerRadius = when {
        themeSettings.disableSplicedColumnGroupCornerRadius -> 0.dp
        themeSettings.overrideBaseCardCornerRadius -> themeSettings.baseCardCornerRadius.dp
        composeEngine == ComposeEngine.Mochi -> MochiListDefaults.SectionCorner
        else -> 16.dp
    }
    val border = if (themeSettings.overrideBaseCardBorder) {
        val configuredColor = if (LegadoTheme.isDark) {
            themeSettings.baseCardBorderColorNight
        } else {
            themeSettings.baseCardBorderColor
        }
        BorderStroke(
            themeSettings.baseCardBorderWidth.dp,
            configuredColor.takeIf { it != 0 }?.let(::Color)
                ?: LegadoTheme.colorScheme.outlineVariant
        )
    } else if (isEInkTheme) {
        BorderStroke(
            1.dp,
            LegadoTheme.colorScheme.outlineVariant.copy(
                alpha = if (LegadoTheme.isDark) 0.55f else 0.25f
            )
        )
    } else {
        null
    }
    // 组内序号只在同一轮组合里被读写，所以用普通持有者：换成 mutableStateOf 会让每轮组合都
    // 重新失效别的作用域，画面不变却持续重组。
    val currentIndex = remember { IntArray(1) }

    val groupState = remember(enableItemDivider) {
        SplicedColumnGroupState(
            enableItemDivider = enableItemDivider,
            currentIndex = { currentIndex[0] },
            incrementIndex = { currentIndex[0]++ }
        )
    }

    if (composeEngine == ComposeEngine.Coui) {
        val couiGroup = remember { CouiSettingsGroupState() }
        val groupContent: @Composable ColumnScope.() -> Unit = {
            CompositionLocalProvider(LocalCouiSettingsGroup provides couiGroup) {
                items()
            }
        }
        val customShape = themeSettings.disableSplicedColumnGroupCornerRadius ||
            themeSettings.overrideBaseCardCornerRadius
        val colors = CouiPageDefaults.themeColors()
        val shape = if (customShape) CouiShape(cornerRadius, cornerWeight = 3f) else CouiPageDefaults.shape
        val topSpacing = if (title.isEmpty()) CouiPageDefaults.groupSpacing else CouiPageDefaults.categoryTopSpacing
        // The surrounding list supplies the outer page margin. Keep only the row/header inset here.
        Column(modifier.fillMaxWidth().padding(top = topSpacing)) {
            if (title.isNotEmpty()) {
                CouiText(
                    text = title,
                    kind = CouiTextKind.GroupTitle,
                    color = colors.summary,
                    modifier = Modifier
                        .padding(horizontal = CouiPageDefaults.rowPadding, vertical = 8.dp)
                        .semantics { heading() },
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .onPlaced { couiGroup.coordinates = it }
                    .clip(shape)
                    .background(colors.card)
                    .then(border?.let { Modifier.border(it, shape) } ?: Modifier)
                    .appContainerBackground(AppContainerBackgroundType.Large),
                content = groupContent,
            )
        }
        return
    }

    Column(modifier = modifier.padding(top = 8.dp, bottom = 8.dp)) {
        if (composeEngine == ComposeEngine.Mochi) {
            if (title.isNotEmpty()) MochiListSectionHeader(title)
            val shape = MochiRoundedRectangle(cornerRadius)
            val colors = MochiListDefaults.colors()
            MochiListCard(
                modifier = Modifier
                    .clip(shape)
                    .then(border?.let { Modifier.border(it, shape) } ?: Modifier)
                    .background(colors.container)
                    .appContainerBackground(AppContainerBackgroundType.Large),
                colors = MochiListDefaults.colors(
                    container = Color.Transparent,
                    divider = if (enableItemDivider && themeSettings.itemDividerColor != 0) {
                        Color(themeSettings.itemDividerColor)
                    } else {
                        colors.divider
                    },
                ),
            ) {
                CompositionLocalProvider(LocalMochiSettingsGroup provides true) {
                    items()
                }
            }
            return@Column
        }

        if (title.isNotEmpty()) {
            AdaptiveTitle(
                text = title,
                modifier = Modifier.padding(start = 16.dp, bottom = 8.dp)
            )
        }

        CompositionLocalProvider(LocalSplicedColumnGroupState provides groupState) {
            when (composeEngine) {
                ComposeEngine.Miuix -> {
                    MiuixCard(
                        modifier = Modifier.then(
                            border?.let { Modifier.border(it, RoundedCornerShape(cornerRadius)) }
                                ?: Modifier
                        ),
                        cornerRadius = cornerRadius,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .animateContentSize()
                                .clip(RoundedCornerShape(cornerRadius))
                        ) {
                            Spacer(
                                modifier = Modifier
                                    .matchParentSize()
                                    .appContainerBackground(AppContainerBackgroundType.Large)
                            )
                            Column(modifier = Modifier.fillMaxWidth()) {
                                currentIndex[0] = 0
                                items()
                            }
                        }
                    }
                }
                ComposeEngine.Oxygen, ComposeEngine.Material, ComposeEngine.Mochi, ComposeEngine.Coui -> {
                    val shape = RoundedCornerShape(cornerRadius)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateContentSize()
                            .clip(shape)
                            .then(border?.let { Modifier.border(it, shape) } ?: Modifier)
                    ) {
                        Spacer(
                            modifier = Modifier
                                .matchParentSize()
                                .appContainerBackground(AppContainerBackgroundType.Large)
                        )
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            currentIndex[0] = 0
                            items()
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SplicedColumnDivider() {
    if (LocalMochiSettingsGroup.current) return
    val couiGroup = LocalCouiSettingsGroup.current
    if (couiGroup != null) {
        CouiGroupDivider(couiGroup)
        return
    }
    val groupState = LocalSplicedColumnGroupState.current
    if (groupState.enableItemDivider && groupState.currentIndex() > 0) SettingItemDivider()
    groupState.incrementIndex()
}

@Composable
fun SettingItemWithDivider(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val groupState = LocalSplicedColumnGroupState.current
    val couiGroup = LocalCouiSettingsGroup.current
    val useLegacyDivider = !LocalMochiSettingsGroup.current && couiGroup == null
    if (couiGroup != null) CouiGroupDivider(couiGroup)
    else if (useLegacyDivider && groupState.enableItemDivider && groupState.currentIndex() > 0) SettingItemDivider()
    Column(modifier = modifier.fillMaxWidth()) {
        if (useLegacyDivider) groupState.incrementIndex()
        content()
    }
}

@Composable
private fun CouiGroupDivider(group: CouiSettingsGroupState) {
    // Measure against the group body so conditionally composed rows never leave a leading divider.
    var visible by remember(group) { mutableStateOf(false) }
    val placement = Modifier.onGloballyPositioned { divider ->
        val top = group.coordinates?.takeIf { it.isAttached }?.localPositionOf(divider, Offset.Zero)?.y
        visible = top != null && top > 0.5f
    }
    if (visible) {
        val theme = LocalAppUiConfiguration.current.theme
        val color = if (theme.enableItemDivider && theme.itemDividerColor != 0) {
            Color(theme.itemDividerColor)
        } else {
            CouiPageDefaults.themeColors().divider
        }
        CouiDivider(modifier = placement, color = color)
    } else {
        Box(placement)
    }
}
