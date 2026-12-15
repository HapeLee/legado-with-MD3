package io.legado.app.ui.widget.components.coui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Density
import com.itos.coui.layout.CouiPageDefaults
import com.itos.coui.textfield.CouiTextFieldDefaults
import com.itos.coui.theme.CouiTheme
import io.legado.app.ui.widget.components.mergeFieldSlots
import com.itos.coui.textfield.TextField as CouiTextField

/**
 * COUI 原生输入框的共享适配。
 *
 * 映射宿主组件库与 COUI 都具备的字段：受控值 / [TextFieldState]、标题与占位提示、禁用与只读、
 * 单行与行数、前后图标槽、键盘与输入转换、多行滚动状态、卡片轮廓与内留白。
 *
 * `prefix` / `suffix` 没有独立槽位，合成进 `leading` / `trailing`（COUI 的装饰行是无固定宽度的
 * Row），视觉顺序与宿主语义一致：图标 → 前缀 → 输入 → 后缀 → 尾图标。
 *
 * COUI 输入框没有错误态与卡片下方的辅助文字，`isError` / `supportingText` 因此静默丢弃，
 * 与 Miuix 引擎的现状保持一致；需要错误提示的调用点应自行在卡片外补充。
 *
 * COUI 新版的输入行是无边框行（设计上放进同页分组卡片），不再自己画底色与轮廓。为了保持宿主的
 * 既有观感，这里按旧版默认值在输入行外补一层 `card` 底色 + [CouiPageDefaults.shape] 轮廓。
 *
 * [placeholderText] / [label] 是纯文本：COUI 的标题与占位提示和输入共用同一排版，
 * 宿主侧 `placeholder` 是可组合内容，无法在 COUI 中复用。
 *
 * [onTextLayout] 与 [scrollState] 是宿主多行编辑器的既有能力，COUI 的输入行内部自行处理滚动与
 * 行数截断，没有对应出口；参数保留用于共享签名，在 COUI 引擎下不生效。
 */
@Composable
internal fun AppCouiTextField(
    state: TextFieldState,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    backgroundColor: Color = Color.Unspecified,
    label: String? = null,
    placeholderText: String? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    prefix: (@Composable () -> Unit)? = null,
    suffix: (@Composable () -> Unit)? = null,
    inputTransformation: InputTransformation? = null,
    outputTransformation: OutputTransformation? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    onKeyboardAction: KeyboardActionHandler? = null,
    lineLimits: TextFieldLineLimits = TextFieldLineLimits.Default,
    @Suppress("UNUSED_PARAMETER") onTextLayout: (Density.(getResult: () -> TextLayoutResult?) -> Unit)? = null,
    @Suppress("UNUSED_PARAMETER") scrollState: ScrollState = rememberScrollState(),
    shape: Shape = CouiPageDefaults.shape,
    contentPadding: PaddingValues? = null,
    interactionSource: MutableInteractionSource? = null,
) {
    val dark = CouiTheme.isDark
    val multiLine = lineLimits as? TextFieldLineLimits.MultiLine
    val minLines = multiLine?.minHeightInLines ?: 1
    val maxLines = when {
        multiLine == null -> 1
        // COUI 会在组合期校验 maxLines >= minLines；调用方的非法组合按下限收敛，不把异常抛给页面。
        else -> multiLine.maxHeightInLines.coerceAtLeast(minLines)
    }
    CouiTextField(
        modifier = modifier.couiFieldSurface(shape, dark, backgroundColor),
        state = state,
        title = label,
        placeholder = placeholderText,
        leading = mergeFieldSlots(leadingIcon, prefix),
        trailing = mergeFieldSlots(suffix, trailingIcon),
        enabled = enabled,
        readOnly = readOnly,
        minLines = minLines,
        maxLines = maxLines,
        dark = dark,
        contentPadding = contentPadding ?: CouiTextFieldDefaults.contentPadding,
        keyboardOptions = keyboardOptions,
        onKeyboardAction = onKeyboardAction,
        inputTransformation = inputTransformation,
        outputTransformation = outputTransformation,
        interactionSource = interactionSource,
    )
}

@Composable
internal fun AppCouiTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    backgroundColor: Color = Color.Unspecified,
    label: String? = null,
    placeholderText: String? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    prefix: (@Composable () -> Unit)? = null,
    suffix: (@Composable () -> Unit)? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    shape: Shape = CouiPageDefaults.shape,
    contentPadding: PaddingValues? = null,
    interactionSource: MutableInteractionSource? = null,
) {
    val dark = CouiTheme.isDark
    val resolvedMinLines = minLines.coerceAtLeast(1)
    val resolvedMaxLines = if (singleLine) resolvedMinLines else maxLines.coerceAtLeast(resolvedMinLines)
    CouiTextField(
        modifier = modifier.couiFieldSurface(shape, dark, backgroundColor),
        value = value,
        onValueChange = onValueChange,
        title = label,
        placeholder = placeholderText,
        leading = mergeFieldSlots(leadingIcon, prefix),
        trailing = mergeFieldSlots(suffix, trailingIcon),
        enabled = enabled,
        readOnly = readOnly,
        minLines = resolvedMinLines,
        maxLines = resolvedMaxLines,
        dark = dark,
        contentPadding = contentPadding ?: CouiTextFieldDefaults.contentPadding,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        visualTransformation = visualTransformation,
        interactionSource = interactionSource,
    )
}

/**
 * 输入行底色与轮廓：调用方显式给了底色就用它，否则沿用旧版 `colors.container`（主题 `card`）。
 * COUI 新版输入行自身不画卡片，这里补回来，避免页面里的输入框在卡片上出现「无边框透明」断层。
 */
@Composable
private fun Modifier.couiFieldSurface(shape: Shape, dark: Boolean, backgroundColor: Color): Modifier =
    clip(shape).background(
        if (backgroundColor == Color.Unspecified) CouiTheme.colorSchemeFor(dark).card else backgroundColor,
    )
