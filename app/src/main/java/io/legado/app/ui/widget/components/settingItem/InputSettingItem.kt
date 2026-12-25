package io.legado.app.ui.widget.components.settingItem

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.theme.ComposeEngine
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.button.ConfirmDismissButtonsRow
import io.legado.app.ui.widget.components.SplicedColumnDivider
import io.legado.app.ui.widget.components.text.AppText
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.TextField as MiuixTextField

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InputSettingItem(
    title: String,
    value: String,
    defaultValue: String? = "",
    description: String? = null,
    displayValue: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    inputTransformation: InputTransformation? = null,
    onConfirm: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val state = rememberTextFieldState(initialText = value)
    val shownValue = displayValue ?: value
    val focusManager = LocalFocusManager.current
    val expansion = stringResource(if (expanded) R.string.a11y_expanded else R.string.a11y_collapsed)
    var fieldModifier = Modifier.fillMaxWidth().semantics { contentDescription = title }
    var buttonsModifier = Modifier.padding(top = 16.dp)
    if (expanded && keyboardOptions.imeAction == ImeAction.Done) {
        val actions = remember { BringIntoViewRequester() }
        var focused by remember { mutableStateOf(false) }
        fieldModifier = fieldModifier.onFocusChanged { focused = it.isFocused }
        buttonsModifier = buttonsModifier.bringIntoViewRequester(actions)
        // 输入框自动避让键盘时不会包含下方的“默认 / 确认”行。
        if (focused) {
            val density = LocalDensity.current
            val bottom = WindowInsets.ime.getBottom(density)
            if (bottom > 0 && bottom == WindowInsets.imeAnimationTarget.getBottom(density)) {
                LaunchedEffect(Unit) { actions.bringIntoView() }
            }
        }
    }
    val setExpanded: (Boolean) -> Unit = { open ->
        if (open) state.setTextAndPlaceCursorAtEnd(value) else focusManager.clearFocus()
        expanded = open
    }
    val confirm: () -> Unit = {
        onConfirm(state.text.toString())
        setExpanded(false)
    }
    val reset: () -> Unit = { state.setTextAndPlaceCursorAtEnd(defaultValue.orEmpty()) }

    val composeEngine = LegadoTheme.composeEngine
    SplicedColumnDivider()

    when (composeEngine) {
        ComposeEngine.Miuix -> {
            Column(modifier = Modifier.fillMaxWidth()) {
                BasicComponent(
                    modifier = Modifier.semantics { stateDescription = expansion },
                    title = title,
                    summary = shownValue,
                    role = Role.Button,
                    onClick = { setExpanded(!expanded) }
                )

                AnimatedVisibility(visible = expanded) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                    ) {
                        MiuixTextField(
                            state = state,
                            modifier = fieldModifier,
                            label = stringResource(R.string.edit),
                            keyboardOptions = keyboardOptions,
                            inputTransformation = inputTransformation,
                            lineLimits = if (keyboardOptions.imeAction == ImeAction.Done) {
                                TextFieldLineLimits.SingleLine
                            } else TextFieldLineLimits.Default,
                            onKeyboardAction = { confirm() }
                        )

                        ConfirmDismissButtonsRow(
                            modifier = buttonsModifier,
                            onDismiss = reset,
                            onConfirm = confirm,
                            dismissText = stringResource(R.string.text_default),
                            confirmText = stringResource(R.string.confirm)
                        )
                    }
                }
            }
        }
        ComposeEngine.Oxygen, ComposeEngine.Material, ComposeEngine.Mochi, ComposeEngine.Coui -> {
            SettingItem(
                title = title,
                description = description,
                option = shownValue,
                semanticRole = Role.Button,
                semanticStateDescription = expansion,
                expanded = expanded,
                onExpandChange = setExpanded,
                expandContent = {
                    TextField(
                        state = state,
                        modifier = fieldModifier.heightIn(min = 48.dp),
                        label = { AppText(stringResource(R.string.edit)) },
                        keyboardOptions = keyboardOptions,
                        inputTransformation = inputTransformation,
                        lineLimits = TextFieldLineLimits.SingleLine,
                        contentPadding = PaddingValues(
                            top = 4.dp,
                            bottom = 4.dp,
                            start = 12.dp,
                            end = 12.dp
                        ),
                        onKeyboardAction = { confirm() }
                    )

                    ConfirmDismissButtonsRow(
                        modifier = buttonsModifier,
                        onDismiss = reset,
                        onConfirm = confirm,
                        dismissText = stringResource(R.string.text_default),
                        confirmText = stringResource(R.string.confirm)
                    )
                }
            )
        }
    }
}
