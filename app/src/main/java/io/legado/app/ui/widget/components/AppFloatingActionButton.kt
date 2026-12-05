package io.legado.app.ui.widget.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuOpen
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.FloatingActionButtonMenu
import androidx.compose.material3.FloatingActionButtonMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleFloatingActionButton
import androidx.compose.material3.ToggleFloatingActionButtonDefaults.animateIcon
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.animateFloatingActionButton
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.itos.coui.theme.CouiTheme
import io.legado.app.R
import io.legado.app.ui.theme.ComposeEngine
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.LocalAppUiConfiguration
import io.legado.app.ui.theme.ProvideAppDensity
import io.legado.app.ui.theme.ThemeResolver
import io.legado.app.ui.widget.components.coui.AppCouiFloatingActionButton
import io.legado.app.ui.widget.components.text.AppText
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.basic.FloatingActionButton as MiuixFloatingActionButton
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon
import top.yukonga.miuix.kmp.basic.Text as MiuixText

/**
 * 跨引擎浮动操作按钮。
 *
 * [containerColor] / [contentColor] 为 null 时按引擎取默认配色：Material / Mochi 用
 * `primaryContainer` + `primary`；COUI 用主题强调色，图标与默认内容色固定为白色。
 * COUI 仍支持显式 [containerColor]，其余引擎保留 [contentColor] 的覆盖。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppFloatingActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tooltipText: String? = null,
    icon: ImageVector? = null,
    containerColor: Color? = null,
    contentColor: Color? = null,
    content: (@Composable () -> Unit)? = null
) {
    val tooltip = tooltipText
    // Miuix 引擎不显示 M3 提示气泡，保持原有表现。
    if (tooltip != null && LegadoTheme.composeEngine != ComposeEngine.Miuix) {
        Box(modifier = modifier) {
            TooltipBox(
                positionProvider = TooltipDefaults.rememberTooltipPositionProvider(
                    TooltipAnchorPosition.Above
                ),
                tooltip = {
                    ProvideAppDensity {
                        PlainTooltip(
                            containerColor = LegadoTheme.colorScheme.surfaceContainerLow,
                            contentColor = LegadoTheme.colorScheme.onSurface,
                        ) { AppText(tooltip) }
                    }
                },
                state = rememberTooltipState(),
            ) {
                FloatingActionButtonByEngine(
                    modifier = Modifier,
                    onClick = onClick,
                    tooltipText = tooltip,
                    icon = icon,
                    containerColor = containerColor,
                    contentColor = contentColor,
                    content = content,
                )
            }
        }
    } else {
        FloatingActionButtonByEngine(
            modifier = modifier,
            onClick = onClick,
            tooltipText = tooltip,
            icon = icon,
            containerColor = containerColor,
            contentColor = contentColor,
            content = content,
        )
    }
}

@Composable
private fun FloatingActionButtonByEngine(
    modifier: Modifier,
    onClick: () -> Unit,
    tooltipText: String?,
    icon: ImageVector?,
    containerColor: Color?,
    contentColor: Color?,
    content: (@Composable () -> Unit)?,
) {
    val isMiuix = LegadoTheme.composeEngine == ComposeEngine.Miuix
    val uiConfig = LocalAppUiConfiguration.current
    val isEInkTheme = uiConfig.appShell.eInkGlobalMode || uiConfig.theme.appTheme == "4"
    val eInkOutlineColor = LegadoTheme.colorScheme.onSurface
    val fabContent: @Composable () -> Unit = {
        if (icon != null) {
            if (isMiuix) {
                MiuixIcon(
                    imageVector = icon,
                    contentDescription = tooltipText,
                    tint = if (isEInkTheme) {
                        contentColor ?: eInkOutlineColor
                    } else {
                        contentColor ?: containerColor ?: LegadoTheme.colorScheme.primaryContainer
                    }
                )
            } else {
                Icon(
                    imageVector = icon,
                    contentDescription = tooltipText,
                )
            }

        } else {
            content?.invoke()
        }
    }

    val roundedEInkModifier = if (isEInkTheme) {
        modifier.border(
            width = 1.5.dp,
            color = eInkOutlineColor,
            shape = FloatingActionButtonDefaults.shape,
        )
    } else {
        modifier
    }
    val circleEInkModifier = if (isEInkTheme) {
        modifier.border(
            width = 1.5.dp,
            color = eInkOutlineColor,
            shape = CircleShape,
        )
    } else {
        modifier
    }

    when (LegadoTheme.composeEngine) {
        ComposeEngine.Oxygen -> {
            io.oxygenx.material3.ProvideMaterial3Content {
                if (icon != null) {
                    val defaults = io.oxygenx.ui.basic.FabDefaults.colors()
                    io.oxygenx.ui.basic.FloatingActionButton(
                        onClick,
                        icon,
                        tooltipText,
                        roundedEInkModifier,
                        colors = defaults.copy(
                            containerColor = containerColor
                                ?: if (isEInkTheme) LegadoTheme.colorScheme.surface else defaults.containerColor,
                            contentColor = contentColor
                                ?: if (isEInkTheme) eInkOutlineColor else defaults.contentColor,
                        ),
                    )
                } else {
                    // The library's FAB is vector-based; retain arbitrary custom content.
                    MaterialFloatingActionButton(
                        modifier = roundedEInkModifier,
                        onClick = onClick,
                        containerColor = containerColor
                            ?: if (isEInkTheme) LegadoTheme.colorScheme.surface else LegadoTheme.colorScheme.primaryContainer,
                        contentColor = contentColor
                            ?: if (isEInkTheme) eInkOutlineColor else LegadoTheme.colorScheme.onPrimaryContainer,
                        isEInkTheme = isEInkTheme,
                        content = fabContent,
                    )
                }
            }
        }
        ComposeEngine.Miuix -> {
            MiuixFloatingActionButton(
                onClick = onClick,
                modifier = circleEInkModifier,
                content = fabContent,
                containerColor = containerColor ?: if (isEInkTheme) {
                    LegadoTheme.colorScheme.surface
                } else {
                    LegadoTheme.colorScheme.surfaceContainer
                }
            )
        }
        ComposeEngine.Coui -> {
            if (ThemeResolver.isCouiSupported()) {
                AppCouiFloatingActionButton(
                    onClick = onClick,
                    modifier = circleEInkModifier,
                    containerColor = containerColor
                        ?: if (isEInkTheme) LegadoTheme.colorScheme.surface else CouiTheme.colorScheme.accent,
                    contentColor = contentColor
                        ?: if (isEInkTheme) eInkOutlineColor else Color.White,
                    content = fabContent,
                )
            } else {
                MaterialFloatingActionButton(
                    modifier = roundedEInkModifier,
                    onClick = onClick,
                    containerColor = containerColor
                        ?: if (isEInkTheme) LegadoTheme.colorScheme.surface else LegadoTheme.colorScheme.primaryContainer,
                    contentColor = contentColor
                        ?: if (isEInkTheme) eInkOutlineColor else Color.White,
                    isEInkTheme = isEInkTheme,
                    content = fabContent,
                )
            }
        }
        ComposeEngine.Material, ComposeEngine.Mochi -> {
            MaterialFloatingActionButton(
                modifier = roundedEInkModifier,
                onClick = onClick,
                containerColor = containerColor
                    ?: if (isEInkTheme) LegadoTheme.colorScheme.surface else LegadoTheme.colorScheme.primaryContainer,
                contentColor = contentColor
                    ?: if (isEInkTheme) eInkOutlineColor else LegadoTheme.colorScheme.primary,
                isEInkTheme = isEInkTheme,
                content = fabContent,
            )
        }
    }
}

@Composable
private fun MaterialFloatingActionButton(
    modifier: Modifier,
    onClick: () -> Unit,
    containerColor: Color,
    contentColor: Color,
    isEInkTheme: Boolean = false,
    content: @Composable () -> Unit,
) {
    FloatingActionButton(
        onClick = onClick,
        modifier = modifier,
        containerColor = containerColor,
        contentColor = contentColor,
        elevation = if (isEInkTheme) {
            FloatingActionButtonDefaults.elevation(
                defaultElevation = 0.dp,
                pressedElevation = 0.dp,
                focusedElevation = 0.dp,
                hoveredElevation = 0.dp,
            )
        } else {
            FloatingActionButtonDefaults.elevation()
        },
        content = content,
    )
}

data class FabMenuItem(
    val icon: ImageVector,
    val label: String,
    val action: () -> Unit
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)
@Composable
fun AppFloatingActionButtonMenu(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    items: List<FabMenuItem>,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
    focusRequester: FocusRequester = remember { FocusRequester() }
) {

    when (LegadoTheme.composeEngine) {
        ComposeEngine.Miuix -> {
            Column(
                modifier = modifier.padding(horizontal = 16.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items.forEachIndexed { index, (icon, label, action) ->
                    AnimatedVisibility(
                        visible = expanded,
                        enter = fadeIn(tween(delayMillis = index * 40)) +
                                scaleIn(tween(delayMillis = index * 40), initialScale = 0.8f),
                        exit = fadeOut(tween(80)) + scaleOut(tween(80), targetScale = 0.8f)
                    ) {
                        Button(
                            onClick = {
                                action()
                                onExpandedChange(false)
                            }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                MiuixIcon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                MiuixText(
                                    text = label,
                                    style = MiuixTheme.textStyles.subtitle
                                )
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = visible,
                    enter = fadeIn() + scaleIn(initialScale = 0.8f),
                    exit = fadeOut() + scaleOut(targetScale = 0.8f)
                ) {
                    MiuixFloatingActionButton(
                        onClick = { onExpandedChange(!expanded) }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier.padding(horizontal = 16.dp)
                        ) {
                            MiuixIcon(
                                imageVector = if (expanded) Icons.Filled.Close
                                else Icons.AutoMirrored.Filled.MenuOpen,
                                contentDescription = stringResource(R.string.menu),
                                tint = Color.White
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.menu), color = Color.White)
                        }
                    }
                }
            }
        }
        ComposeEngine.Oxygen, ComposeEngine.Material, ComposeEngine.Mochi, ComposeEngine.Coui -> {
            FloatingActionButtonMenu(
                modifier = modifier,
                expanded = expanded,
                button = {
                    ToggleFloatingActionButton(
                        modifier = Modifier
                            .animateFloatingActionButton(
                                visible = visible,
                                alignment = Alignment.BottomEnd,
                            )
                            .focusRequester(focusRequester),
                        checked = expanded,
                        onCheckedChange = { onExpandedChange(!expanded) },
                    ) {
                        val imageVector by remember {
                            derivedStateOf {
                                if (checkedProgress > 0.5f) Icons.Filled.Close
                                else Icons.AutoMirrored.Filled.MenuOpen
                            }
                        }
                        Icon(
                            imageVector = imageVector,
                            contentDescription = stringResource(R.string.menu),
                            modifier = Modifier.animateIcon({ checkedProgress }),
                        )
                    }
                }
            ) {
                items.forEach { (icon, label, action) ->
                    FloatingActionButtonMenuItem(
                        onClick = {
                            action()
                            onExpandedChange(false)
                        },
                        icon = { Icon(icon, contentDescription = null) },
                        text = { Text(text = label) }
                    )
                }
            }
        }
    }
}
