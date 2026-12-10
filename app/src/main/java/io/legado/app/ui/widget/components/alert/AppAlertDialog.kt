package io.legado.app.ui.widget.components.alert

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.itos.coui.dialog.CouiDialogAction
import com.itos.coui.dialog.CouiDialogActionStyle
import com.itos.coui.dialog.CouiDialogDefaults
import com.itos.coui.dialog.CouiDialogPlacement
import com.itos.coui.dialog.Dialog as CouiDialog
import com.itos.coui.menu.rememberCouiWindowBackdrop
import com.itos.coui.theme.CouiTheme
import io.legado.app.ui.theme.ComposeEngine
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.LegadoTheme.composeEngine
import io.legado.app.ui.theme.LocalAppUiConfiguration
import io.legado.app.ui.theme.LocalHasMiuixPopupHost
import io.legado.app.ui.theme.ThemeResolver
import io.legado.app.ui.theme.LocalMiuixBarBackdrop
import io.legado.app.ui.theme.ProvideAppDensity
import io.legado.app.ui.theme.ProvidePopupThemeOverride
import io.legado.app.ui.theme.rememberMochiOverlayBackdrop
import io.legado.app.ui.theme.rememberPopupThemeOverride
import kotlinx.collections.immutable.persistentListOf
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.effect.glass.LocalMochiBackdrop
import io.legado.app.ui.widget.components.mochi.MochiOverlayAccessibility
import io.legado.app.ui.widget.components.mochi.mochiOverlayContentModifier
import io.legado.app.ui.widget.components.LocalAppGlassOverlay
import io.legado.app.ui.widget.components.button.PrimaryButton
import io.legado.app.ui.widget.components.button.SecondaryButton
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AppAlertDialog(
    modifier: Modifier = Modifier,
    show: Boolean,
    onDismissRequest: () -> Unit,
    title: String? = null,
    text: String? = null,
    content: (@Composable () -> Unit)? = null,
    confirmText: String = "确定", // 默认文字
    onConfirm: (() -> Unit)? = null,
    /** 确定按钮是否可点：表单类弹窗里输入还不合法时置 false，而不是点了才弹一句提示。 */
    confirmEnabled: Boolean = true,
    dismissText: String = "取消",
    onDismiss: (() -> Unit)? = null,
    contentMaxHeight: Dp? = null,
    fixedContentHeight: Boolean = false,
    actionTopPadding: Dp = 24.dp,
    /** 为 false 时禁止点遮罩或按返回键关闭（用于进行中的备份/恢复等不可中断进度弹窗）。 */
    dismissible: Boolean = true,
) {
    val safeOnDismissRequest: () -> Unit = {
        if (dismissible) onDismissRequest()
    }
    when (composeEngine) {
        ComposeEngine.Oxygen -> {
            io.oxygenx.material3.ProvideMaterial3Content {
                if (show) {
                    io.oxygenx.ui.basic.AlertDialog(
                        onDismissRequest = safeOnDismissRequest,
                        modifier = modifier,
                        title = title?.let { value ->
                            {
                                DisableEInkDialogWindowEffects()
                                io.legado.app.ui.widget.components.text.AppText(value)
                            }
                        },
                        text = if (text != null || content != null) {
                            {
                                DisableEInkDialogWindowEffects()
                                ProvideAppDensity {
                                    Column(
                                        modifier = Modifier
                                            .then(
                                                when {
                                                    contentMaxHeight == null -> Modifier
                                                    fixedContentHeight -> Modifier.height(contentMaxHeight)
                                                    else -> Modifier.heightIn(max = contentMaxHeight)
                                                }
                                            )
                                            .then(
                                                if (fixedContentHeight) Modifier
                                                else Modifier.verticalScroll(rememberScrollState())
                                            )
                                    ) {
                                        text?.let { value -> SelectionContainer { io.legado.app.ui.widget.components.text.AppText(value) } }
                                        content?.invoke()
                                    }
                                }
                            }
                        } else {
                            { DisableEInkDialogWindowEffects() }
                        },
                        confirmButton = {
                            onConfirm?.let { action ->
                                io.oxygenx.ui.basic.TextButton(action, enabled = confirmEnabled) {
                                    io.legado.app.ui.widget.components.text.AppText(confirmText)
                                }
                            }
                        },
                        dismissButton = onDismiss?.let { action ->
                            { io.oxygenx.ui.basic.TextButton(action) { io.legado.app.ui.widget.components.text.AppText(dismissText) } }
                        },
                    )
                }
            }
        }
        ComposeEngine.Miuix -> {
            val themeSettings = LocalAppUiConfiguration.current.theme
            // 开关打开后只走玻璃；无玻璃设施的独立窗口（如朗读悬浮窗）才退回窗口弹窗。
            val useGlassContainer = themeSettings.useHyperOs4Components &&
                ThemeResolver.isBlurSupported() &&
                LocalAppGlassOverlay.current != null
            val backdrop = LocalMiuixBarBackdrop.current
            val glassOverlay = LocalAppGlassOverlay.current
            val themeOverride = rememberPopupThemeOverride()
            val rawDialogBody: @Composable () -> Unit = {
                // WindowDialog has no popup host; its content must not inherit the Scaffold's
                // host signal. A glass dialog shares the root host with its dropdowns.
                CompositionLocalProvider(
                    LocalHasMiuixPopupHost provides useGlassContainer,
                    LocalAppGlassOverlay provides glassOverlay.takeIf { useGlassContainer },
                    LocalMiuixBarBackdrop provides backdrop.takeIf { useGlassContainer },
                ) {
                    ProvideAppDensity {
                        if (content != null) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 12.dp)
                                    .then(
                                        when {
                                            contentMaxHeight == null -> Modifier
                                            fixedContentHeight -> Modifier.height(contentMaxHeight)
                                            else -> Modifier.heightIn(max = contentMaxHeight)
                                        }
                                    )
                                    .then(
                                        if (fixedContentHeight) Modifier
                                        else Modifier.verticalScroll(rememberScrollState())
                                    )
                            ) {
                                content()
                            }
                        }

                        if (onDismiss != null || onConfirm != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = actionTopPadding),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (onDismiss != null) {
                                    if (useGlassContainer) {
                                        GlassDialogButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                                            MiuixText(dismissText, style = MiuixTheme.textStyles.button)
                                        }
                                    } else {
                                        SecondaryButton(
                                            text = dismissText,
                                            modifier = Modifier.weight(1f),
                                            onClick = onDismiss,
                                        )
                                    }
                                }

                                if (onConfirm != null) {
                                    if (useGlassContainer) {
                                        GlassDialogButton(
                                            onClick = onConfirm,
                                            modifier = Modifier.weight(1f),
                                            enabled = confirmEnabled,
                                            role = GlassDialogButtonRole.Primary,
                                        ) {
                                            MiuixText(confirmText, style = MiuixTheme.textStyles.button)
                                        }
                                    } else {
                                        PrimaryButton(
                                            text = confirmText,
                                            modifier = Modifier.weight(1f),
                                            enabled = confirmEnabled,
                                            onClick = onConfirm,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            // 玻璃 dialog 的内容由 root popup host 的独立 composition 执行，只继承全局
            // 色板；在这里重放宿主侧捕获的页面级覆盖，窗口分支重复提供同值幂等。
            val dialogBody: @Composable () -> Unit = {
                ProvidePopupThemeOverride(themeOverride) {
                    rawDialogBody()
                }
            }
            if (useGlassContainer) {
                GlassDialog(
                    onDismissRequest = safeOnDismissRequest,
                    show = show,
                    backdrop = backdrop,
                    modifier = modifier,
                    title = title,
                    summary = text,
                    content = dialogBody,
                )
            } else {
                WindowDialog(
                    show = show,
                    modifier = modifier,
                    title = title,
                    summary = text,
                    onDismissRequest = safeOnDismissRequest,
                    content = dialogBody,
                )
            }
        }
        ComposeEngine.Mochi -> {
            MochiOverlayAccessibility(show)
            val backdrop = rememberMochiOverlayBackdrop(show)
            CompositionLocalProvider(LocalMochiBackdrop provides backdrop) {
                MochiDialog(
                    visible = show,
                    onDismissRequest = safeOnDismissRequest,
                    title = title.orEmpty(),
                    modifier = modifier,
                    dismissOnOutsideTap = dismissible,
                    // Native actions auto-dismiss. Forms keep ownership of their asynchronous
                    // confirmation and validation, so render the app buttons in the content slot.
                    actions = persistentListOf(),
                ) {
                    DisableEInkDialogWindowEffects()
                    ProvideAppDensity {
                        Column(
                            modifier = mochiOverlayContentModifier(safeOnDismissRequest, title)
                        ) {
                            if (text != null) SelectionContainer {
                                Text(text, Modifier.padding(bottom = if (content != null) 16.dp else 0.dp))
                            }
                            if (content != null) {
                                // 与 Miuix 分支保持一致：定高/限高只作用在内容区容器，
                                // 避免 fillMaxHeight 内容把底部操作按钮挤出弹窗可视区域。
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(
                                            when {
                                                contentMaxHeight == null -> Modifier
                                                fixedContentHeight -> Modifier.height(contentMaxHeight)
                                                else -> Modifier.heightIn(max = contentMaxHeight)
                                            }
                                        )
                                        .then(
                                            if (fixedContentHeight) Modifier
                                            else Modifier.verticalScroll(rememberScrollState())
                                        )
                                ) {
                                    content()
                                }
                            }
                            if (onDismiss != null || onConfirm != null) {
                                Row(
                                    Modifier.fillMaxWidth().padding(top = actionTopPadding),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    if (onDismiss != null) SecondaryButton(
                                        text = dismissText, modifier = Modifier.weight(1f), onClick = onDismiss,
                                    )
                                    if (onConfirm != null) PrimaryButton(
                                        text = confirmText, modifier = Modifier.weight(1f),
                                        enabled = confirmEnabled, onClick = onConfirm,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        ComposeEngine.Material -> {
            val uiConfig = LocalAppUiConfiguration.current
            val isEInkTheme = uiConfig.isEInkTheme
            if (show) {
                AlertDialog(
                    onDismissRequest = safeOnDismissRequest,
                    properties = DialogProperties(
                        dismissOnBackPress = dismissible,
                        dismissOnClickOutside = dismissible,
                    ),
                    modifier = modifier.then(
                        if (isEInkTheme) {
                            Modifier.border(
                                width = 1.dp,
                                color = LegadoTheme.colorScheme.outline,
                                shape = AlertDialogDefaults.shape,
                            )
                        } else {
                            Modifier
                        }
                    ),
                    containerColor = LegadoTheme.colorScheme.surfaceContainer,
                    iconContentColor = LegadoTheme.colorScheme.primary,
                    titleContentColor = LegadoTheme.colorScheme.onSurface,
                    textContentColor = LegadoTheme.colorScheme.onSurfaceVariant,
                    tonalElevation = if (isEInkTheme) 0.dp else AlertDialogDefaults.TonalElevation,
                    title = title?.let { { ProvideAppDensity { Text(text = it) } } },
                    text = {
                        DisableEInkDialogWindowEffects()
                        ProvideAppDensity {
                            Column(
                                modifier = Modifier
                                    .then(
                                        when {
                                            contentMaxHeight == null -> Modifier
                                            fixedContentHeight -> Modifier.height(contentMaxHeight)
                                            else -> Modifier.heightIn(max = contentMaxHeight)
                                        }
                                    )
                                    .then(
                                        if (fixedContentHeight) Modifier
                                        else Modifier.verticalScroll(rememberScrollState())
                                    )
                            ) {
                                if (text != null) {
                                    SelectionContainer {
                                        Text(
                                            text = text,
                                            modifier = Modifier.padding(bottom = if (content != null) 16.dp else 0.dp)
                                        )
                                    }
                                }
                                if (content != null) {
                                    content()
                                }
                            }
                        }
                    },
                    confirmButton = {
                        if (onConfirm != null) {
                            ProvideAppDensity {
                                PrimaryButton(
                                    onClick = onConfirm,
                                    enabled = confirmEnabled,
                                    text = confirmText
                                )
                            }
                        }
                    },
                    dismissButton = {
                        if (onDismiss != null) {
                            ProvideAppDensity {
                                SecondaryButton(
                                    onClick = {
                                        onDismiss()
                                    },
                                    text = dismissText
                                )
                            }
                        }
                    }
                )
            }
        }
        ComposeEngine.Coui -> {
            val windowBackdrop = rememberCouiWindowBackdrop()
            // COUI 弹窗只有材质形态；AppTheme 在 COUI 引擎下必定提供页面背景源。
            val useMaterial = windowBackdrop != null && CouiDialogDefaults.isMaterialSupported()
            val dark = CouiTheme.isDark
            CouiDialog(
                modifier = modifier,
                onDismissRequest = safeOnDismissRequest,
                title = title,
                message = text,
                dark = dark,
                confirmAction = onConfirm?.let {
                    CouiDialogAction(
                        text = confirmText,
                        onClick = it,
                        enabled = confirmEnabled,
                        style = CouiDialogActionStyle.Primary,
                        colors = CouiDialogDefaults.primaryActionColors(CouiTheme.colorScheme.accent),
                    )
                },
                dismissAction = onDismiss?.let { CouiDialogAction(text = dismissText, onClick = it) },
                placement = CouiDialogPlacement.Bottom,
                material = if (useMaterial) CouiDialogDefaults.material(dark) else null,
                backdrop = windowBackdrop.takeIf { useMaterial },
                properties = DialogProperties(
                    dismissOnBackPress = dismissible,
                    dismissOnClickOutside = dismissible,
                    usePlatformDefaultWidth = false,
                    windowTitle = title.orEmpty(),
                ),
                visible = show,
            ) {
                DisableEInkDialogWindowEffects()
                if (content != null) {
                    ProvideAppDensity {
                        // CouiDialog 外层自带 verticalScroll（会传无限高度约束）；
                        // 这里直接把定高/限高加在内容容器上，保证内部 LazyColumn/weight 能获得有限高度并正常显示。
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    start = CouiDialogDefaults.contentPadding,
                                    end = CouiDialogDefaults.contentPadding,
                                    top = if (title.isNullOrEmpty() && text.isNullOrEmpty()) {
                                        CouiDialogDefaults.contentPadding
                                    } else {
                                        16.dp
                                    },
                                    bottom = if (onConfirm == null && onDismiss == null) {
                                        CouiDialogDefaults.messageBottom
                                    } else {
                                        0.dp
                                    },
                                )
                                .then(
                                    when {
                                        contentMaxHeight == null -> Modifier
                                        fixedContentHeight -> Modifier.height(contentMaxHeight)
                                        else -> Modifier.heightIn(max = contentMaxHeight)
                                    }
                                )
                        ) {
                            content()
                        }
                    }
                }
            }
        }
    }
}

/**
 * 专为 nullable 数据设计的 AppAlertDialog 重载。
 * 当 [data] 不为 null 时显示弹窗；当 [data] 变为 null 时，自动缓存最后一次数据并播放退出动画。
 */
@Composable
fun <T> AppAlertDialog(
    data: T?,
    onDismissRequest: () -> Unit,
    title: String? = null,
    text: String? = null,
    textProvider: @Composable (T.() -> String)? = null,
    confirmText: String = "确定",
    onConfirm: ((T) -> Unit)? = null,
    confirmEnabled: Boolean = true,
    dismissText: String = "取消",
    onDismiss: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    contentMaxHeight: Dp? = null,
    fixedContentHeight: Boolean = false,
    actionTopPadding: Dp = 24.dp,
    content: (@Composable (T) -> Unit)? = null,
) {
    var cachedData by remember { mutableStateOf(data) }

    if (data != null) {
        cachedData = data
    }

    val currentData = cachedData
    if (currentData != null) {
        val currentText = text ?: textProvider?.invoke(currentData)
        var lastValidText by remember { mutableStateOf(currentText) }
        
        if (currentText != null) {
            lastValidText = currentText
        }

        AppAlertDialog(
            show = data != null,
            onDismissRequest = onDismissRequest,
            title = title,
            text = currentText ?: lastValidText,
            modifier = modifier,
            confirmText = confirmText,
            onConfirm = onConfirm?.let { { it(currentData) } },
            confirmEnabled = confirmEnabled,
            dismissText = dismissText,
            onDismiss = onDismiss,
            contentMaxHeight = contentMaxHeight,
            fixedContentHeight = fixedContentHeight,
            actionTopPadding = actionTopPadding,
            content = content?.let { { it(currentData) } },
        )
    }
}

/**
 * 全局电纸书模式下禁用 Compose Dialog / BottomSheet 宿主窗口自带的淡入淡出过渡与渐变遮罩，
 * 避免独立 Window 未继承父窗口 Recomposer 缩放而仍残留渐显动画。
 */
@Composable
internal fun DisableEInkDialogWindowEffects() {
    if (!LocalAppUiConfiguration.current.appShell.eInkGlobalMode) return
    val view = LocalView.current
    SideEffect {
        val window = generateSequence(view.parent) { it.parent }
            .filterIsInstance<DialogWindowProvider>()
            .firstOrNull()
            ?.window
            ?: return@SideEffect
        if (window.attributes.windowAnimations != 0) {
            window.setWindowAnimations(0)
        }
    }
}
