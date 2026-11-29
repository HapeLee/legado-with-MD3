package io.legado.app.ui.widget.components

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import io.legado.app.ui.widget.components.coui.AppCouiSwitch
import io.legado.app.ui.widget.components.mochi.AppMochiSwitch
import io.legado.app.ui.theme.ComposeEngine
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.LocalAppUiConfiguration
import top.yukonga.miuix.kmp.basic.Switch as MiuixSwitch

@Composable
fun AdaptiveSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    checkedIcon: ImageVector = Icons.Filled.Check,
    uncheckedIcon: ImageVector? = null,
    showIcon: Boolean = true,
    includeStateSemantics: Boolean = true
) {
    val composeEngine = LegadoTheme.composeEngine
    when (composeEngine) {
        ComposeEngine.Oxygen -> {
            OxygenEInkSwitch(
                checked = checked,
                onCheckedChange = onCheckedChange ?: {},
                modifier = modifier,
                enabled = enabled,
            )
        }
        ComposeEngine.Miuix -> {
            MiuixSwitch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                modifier = if (includeStateSemantics) {
                    modifier.semantics {
                        toggleableState = if (checked) ToggleableState.On else ToggleableState.Off
                    }
                } else {
                    modifier
                },
                enabled = enabled
            )
        }
        ComposeEngine.Mochi -> {
            AppMochiSwitch(checked, onCheckedChange ?: {}, modifier, enabled, includeStateSemantics)
        }
        ComposeEngine.Coui -> {
            AppCouiSwitch(checked, onCheckedChange ?: {}, modifier, enabled, includeStateSemantics)
        }
        ComposeEngine.Material -> {
            IconSwitch(
                modifier = modifier,
                checked = checked,
                onCheckedChange = onCheckedChange,
                enabled = enabled,
                checkedIcon = checkedIcon,
                uncheckedIcon = uncheckedIcon,
                showIcon = showIcon,
                includeStateSemantics = includeStateSemantics
            )
        }
    }
}

@Composable
fun TinySwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    checkedIcon: ImageVector = Icons.Filled.Check,
    uncheckedIcon: ImageVector? = null,
    showIcon: Boolean = true,
    includeStateSemantics: Boolean = true
) {
    val composeEngine = LegadoTheme.composeEngine
    when (composeEngine) {
        ComposeEngine.Oxygen -> {
            OxygenEInkSwitch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                modifier = modifier.scale(0.9f),
                enabled = enabled,
            )
        }
        ComposeEngine.Miuix -> {
            MiuixSwitch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                modifier = if (includeStateSemantics) {
                    modifier
                        .scale(0.9f)
                        .semantics {
                            toggleableState = if (checked) ToggleableState.On else ToggleableState.Off
                        }
                } else {
                    modifier.scale(0.9f)
                },
                enabled = enabled
            )
        }
        ComposeEngine.Mochi -> {
            AppMochiSwitch(checked, onCheckedChange, modifier, enabled, includeStateSemantics)
        }
        ComposeEngine.Coui -> {
            AppCouiSwitch(checked, onCheckedChange, modifier.scale(0.9f), enabled, includeStateSemantics)
        }
        ComposeEngine.Material -> {
            IconSwitch(
                modifier = modifier.scale(0.72f),
                checked = checked,
                onCheckedChange = onCheckedChange,
                enabled = enabled,
                checkedIcon = checkedIcon,
                uncheckedIcon = uncheckedIcon,
                showIcon = showIcon,
                includeStateSemantics = includeStateSemantics
            )
        }
    }
}

@Composable
fun IconSwitch(
    modifier: Modifier,
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    enabled: Boolean = true,
    checkedIcon: ImageVector = Icons.Filled.Check,
    uncheckedIcon: ImageVector? = null,
    showIcon: Boolean = true,
    colors: SwitchColors = SwitchDefaults.colors(),
    includeStateSemantics: Boolean = true
) {
    Switch(
        modifier = if (includeStateSemantics) {
            modifier.semantics {
                toggleableState = if (checked) ToggleableState.On else ToggleableState.Off
            }
        } else {
            modifier
        },
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        colors = colors,
        thumbContent = {
            if (!showIcon) return@Switch

            val icon = if (checked) checkedIcon else uncheckedIcon

            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(SwitchDefaults.IconSize)
                )
            }
        }
    )
}

@Composable
private fun OxygenEInkSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val uiConfig = LocalAppUiConfiguration.current
    val isEInkTheme = uiConfig.appShell.eInkGlobalMode || uiConfig.theme.appTheme == "4"
    val isDark = LegadoTheme.isDark
    io.oxygenx.material3.ProvideMaterial3Content {
        val colors = if (isEInkTheme) {
            io.oxygenx.ui.basic.SwitchDefaults.colors(
                trackOn = LegadoTheme.colorScheme.primary,
                trackOff = if (isDark) Color(0xFF424242) else Color(0xFFC8C8C8),
                thumbOn = LegadoTheme.colorScheme.onPrimary,
                thumbOff = if (isDark) Color(0xFFE0E0E0) else Color.White,
                ripple = Color.Transparent,
                trackDisabled = if (isDark) Color(0xFF2B2B2B) else Color(0xFFE5E5E5),
                thumbDisabled = if (isDark) Color(0xFF757575) else Color(0xFFA0A0A0),
            )
        } else {
            io.oxygenx.ui.basic.SwitchDefaults.colors()
        }
        io.oxygenx.ui.basic.Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = modifier,
            enabled = enabled,
            colors = colors,
        )
    }
}
