package io.legado.app.ui.widget.components.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.MutableInteractionSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import io.oxygenx.ui.navigation.NavigationBarItem as OxygenNavigationBarItem
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomAppBarDefaults
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.ShortNavigationBarItemDefaults
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.HorizontalAlignmentLine
import androidx.compose.ui.layout.Measured
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.domain.model.settings.customColors
import io.legado.app.ui.theme.ComposeEngine
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.LocalAppUiConfiguration
import io.legado.app.ui.theme.LocalHazeState
import io.legado.app.ui.theme.regularHazeEffect
import io.legado.app.ui.theme.miuixBottomBarBlur
import io.legado.app.ui.widget.components.GlassDefaults
import io.legado.app.ui.widget.components.text.AnimatedText
import top.yukonga.miuix.kmp.basic.NavigationBarDisplayMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.basic.NavigationBar as MiuixNavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem as MiuixNavigationBarItem

@Composable
fun AppNavigationBar(
    modifier: Modifier = Modifier,
    showLabel: Boolean = true,
    alwaysShowLabel: Boolean = true,
    content: @Composable RowScope.() -> Unit
) {
    val configuration = LocalAppUiConfiguration.current
    val themeSettings = configuration.theme
    val isEInkTheme = configuration.appShell.eInkGlobalMode || themeSettings.appTheme == "4"
    val miuixMode = when {
        !showLabel -> NavigationBarDisplayMode.IconOnly
        alwaysShowLabel -> NavigationBarDisplayMode.IconAndText
        else -> NavigationBarDisplayMode.IconWithSelectedLabel
    }
    val opacity = (themeSettings.bottomBarOpacity.coerceIn(0, 100)) / 100f
    val customSecondaryColor = themeSettings.customColors(LegadoTheme.isDark).secondary
    val hasCustomSecondary = themeSettings.appTheme == "12" &&
        themeSettings.enableDeepPersonalization && customSecondaryColor != 0 &&
        (LegadoTheme.composeEngine != ComposeEngine.Oxygen || themeSettings.useMiuixMonet)
    val hazeState = LocalHazeState.current
    val hazeModifier = if (hazeState != null) {
        Modifier.regularHazeEffect(hazeState)
    } else {
        Modifier
    }

    when (LegadoTheme.composeEngine) {
        ComposeEngine.Oxygen -> {
            val baseColor = when {
                isEInkTheme -> LegadoTheme.colorScheme.surface
                hasCustomSecondary -> Color(customSecondaryColor)
                else -> io.oxygenx.theme.OxygenTheme.colorScheme.surfaceContainer
            }
            val barColors = if (isEInkTheme) {
                io.oxygenx.ui.navigation.NavigationBarDefaults.colors(
                    containerColor = baseColor,
                    dividerColor = LegadoTheme.colorScheme.outline.copy(alpha = 0.4f),
                    selectedContent = LegadoTheme.colorScheme.onSurface,
                    unselectedContent = LegadoTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                io.oxygenx.ui.navigation.NavigationBarDefaults.colors(
                    containerColor = baseColor.copy(alpha = baseColor.alpha * opacity)
                )
            }
            io.oxygenx.material3.ProvideMaterial3Content {
                io.oxygenx.ui.navigation.NavigationBar(
                    modifier = modifier.navigationBarsPadding(),
                    colors = barColors,
                    content = content,
                )
            }
        }
        ComposeEngine.Miuix -> {
            val baseColor =
                if (hasCustomSecondary) {
                    Color(customSecondaryColor)
                } else {
                    GlassDefaults.glassColor(
                        noBlurColor = MiuixTheme.colorScheme.surface,
                        blurAlpha = GlassDefaults.TransparentAlpha
                    )
                }
            val finalColor = baseColor.copy(alpha = (baseColor.alpha * opacity).coerceIn(0f, 1f))

            MiuixNavigationBar(
                modifier = modifier.miuixBottomBarBlur(),
                color = finalColor,
                mode = miuixMode,
                content = content
            )
        }
        ComposeEngine.Material, ComposeEngine.Mochi, ComposeEngine.Coui -> {
            val baseColor =
                if (hasCustomSecondary) {
                    Color(customSecondaryColor)
                } else {
                    GlassDefaults.glassColor(
                        noBlurColor = BottomAppBarDefaults.containerColor,
                        blurAlpha = GlassDefaults.TransparentAlpha
                    )
                }
            val finalColor = baseColor.copy(alpha = (baseColor.alpha * opacity).coerceIn(0f, 1f))

            ShortNavigationBar(
                modifier = modifier.then(hazeModifier),
                containerColor = finalColor,
                content = {
                    ShortNavigationBarRowScope.content()
                }
            )
        }
    }
}

private object ShortNavigationBarRowScope : RowScope {
    override fun Modifier.weight(weight: Float, fill: Boolean): Modifier = this
    override fun Modifier.align(alignment: Alignment.Vertical): Modifier = this
    override fun Modifier.alignBy(alignmentLine: HorizontalAlignmentLine): Modifier = this
    override fun Modifier.alignByBaseline(): Modifier = this
    override fun Modifier.alignBy(alignmentLineBlock: (Measured) -> Int): Modifier = this
}

internal object NoOpMutableInteractionSource : MutableInteractionSource {
    override val interactions: Flow<Interaction> = emptyFlow()
    override suspend fun emit(interaction: Interaction) = Unit
    override fun tryEmit(interaction: Interaction): Boolean = true
}

@Composable
fun RowScope.AppNavigationBarItem(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    labelString: String,
    iconVector: ImageVector,
    m3Icon: @Composable () -> Unit,
    m3IndicatorColor: Color,
    m3ShowLabel: Boolean,
    m3AlwaysShowLabel: Boolean = true,
    useCustomIcon: Boolean = false,
) {
    val configuration = LocalAppUiConfiguration.current
    val isEInkTheme = configuration.theme.appTheme == "4" || configuration.appShell.eInkGlobalMode
    val eInkOutlineColor = LegadoTheme.colorScheme.onSurface
    if (LegadoTheme.composeEngine == ComposeEngine.Oxygen) {
        io.oxygenx.material3.ProvideMaterial3Content {
            val itemColors = if (isEInkTheme) {
                io.oxygenx.ui.navigation.NavigationBarDefaults.colors(
                    containerColor = LegadoTheme.colorScheme.surface,
                    dividerColor = LegadoTheme.colorScheme.outline.copy(alpha = 0.4f),
                    selectedContent = LegadoTheme.colorScheme.onSurface,
                    unselectedContent = LegadoTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                io.oxygenx.ui.navigation.NavigationBarDefaults.colors()
            }
            OxygenNavigationBarItem(
                selected = selected,
                onClick = onClick,
                modifier = modifier,
                colors = itemColors,
                label = if (m3ShowLabel && (m3AlwaysShowLabel || selected)) {
                    { io.legado.app.ui.widget.components.text.AppText(labelString) }
                } else null,
                icon = {
                    EInkSelectedIndicatorBox(
                        selected = isEInkTheme && selected,
                        outlineColor = eInkOutlineColor,
                        content = m3Icon,
                    )
                },
            )
        }
        return
    }
    val isMiuix = LegadoTheme.composeEngine == ComposeEngine.Miuix
    val useCustomIconBox =
        useCustomIcon && configuration.appShell.useFloatingBottomBar

    if (useCustomIconBox) {
        Box(
            modifier = modifier
                .weight(1f)
                .fillMaxHeight()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    // 导航项专用的无界 32dp 反馈：刻意不随主题 indication 分发，电纸书模式下关闭。
                    indication = if (configuration.appShell.eInkGlobalMode) {
                        null
                    } else {
                        ripple(bounded = false, radius = 32.dp)
                    },
                    onClick = onClick
                ),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Box(
                    modifier = Modifier
                        .width(64.dp)
                        .height(32.dp)
                        .then(
                            if (isEInkTheme) {
                                Modifier.border(
                                    width = 1.5.dp,
                                    color = LegadoTheme.colorScheme.onSurface,
                                    shape = RoundedCornerShape(16.dp),
                                )
                            } else {
                                Modifier
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(m3IndicatorColor)
                            }
                        )
                )
            }
            m3Icon()
        }
    } else if (isMiuix && useCustomIcon) {
        MiuixCustomNavigationBarItem(
            selected = selected,
            onClick = onClick,
            modifier = modifier,
            labelString = labelString,
            showLabel = m3ShowLabel && (m3AlwaysShowLabel || selected),
            icon = m3Icon,
        )
    } else when (LegadoTheme.composeEngine) {
        ComposeEngine.Miuix -> {
            MiuixNavigationBarItem(
                selected = selected,
                onClick = onClick,
                icon = iconVector,
                label = labelString,
                modifier = modifier
            )
        }
        ComposeEngine.Oxygen, ComposeEngine.Material, ComposeEngine.Mochi, ComposeEngine.Coui -> {
            ShortNavigationBarItem(
                selected = selected,
                onClick = onClick,
                modifier = modifier,
                interactionSource = if (configuration.appShell.eInkGlobalMode) {
                    NoOpMutableInteractionSource
                } else {
                    null
                },
                icon = {
                    EInkSelectedIndicatorBox(
                        selected = isEInkTheme && selected,
                        outlineColor = eInkOutlineColor,
                        content = m3Icon,
                    )
                },
                colors = ShortNavigationBarItemDefaults.colors(
                    selectedIndicatorColor = if (isEInkTheme) Color.Transparent else m3IndicatorColor
                ),
                label = if (m3ShowLabel && (m3AlwaysShowLabel || selected)) {
                    {
                        AnimatedText(labelString)
                    }
                } else null
            )
        }
    }
}

@Composable
private fun RowScope.MiuixCustomNavigationBarItem(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
    labelString: String,
    showLabel: Boolean,
    icon: @Composable () -> Unit,
) {
    val itemColor = MiuixTheme.colorScheme.onSurfaceContainer.let { color ->
        if (selected) color else color.copy(alpha = 0.4f)
    }
    Column(
        modifier = modifier
            .height(64.dp)
            .weight(1f)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        icon()
        if (showLabel) {
            AnimatedText(
                text = labelString,
                color = itemColor,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun EInkSelectedIndicatorBox(
    selected: Boolean,
    outlineColor: Color,
    content: @Composable () -> Unit,
) {
    if (!selected) {
        content()
        return
    }
    Box(
        modifier = Modifier.drawBehind {
            val strokeWidth = 1.5.dp.toPx()
            val w = 64.dp.toPx()
            val h = 32.dp.toPx()
            drawRoundRect(
                color = outlineColor,
                topLeft = Offset((size.width - w) / 2f, (size.height - h) / 2f),
                size = Size(w, h),
                cornerRadius = CornerRadius(h / 2f, h / 2f),
                style = Stroke(width = strokeWidth),
            )
        },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}
