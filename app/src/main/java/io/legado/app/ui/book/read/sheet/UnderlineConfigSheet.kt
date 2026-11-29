package io.legado.app.ui.book.read.sheet

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.book.read.ReadSheetConfigUiState
import io.legado.app.ui.book.read.ConfigUpdate
import io.legado.app.ui.book.read.ReadBookIntent
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.dialog.ColorPickerSheet
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
import io.legado.app.ui.widget.components.settingItem.TinyColorSettingItem
import io.legado.app.ui.widget.components.settingItem.TinySliderSettingItem
import io.legado.app.ui.widget.components.settingItem.TinySwitchSettingItem
import io.legado.app.ui.widget.components.text.AppText

@Composable
fun UnderlineConfigSheet(
    show: Boolean,
    config: ReadSheetConfigUiState,
    onDismissRequest: () -> Unit,
    onIntent: (ReadBookIntent) -> Unit,
) {
    var underline by remember(show, config.underline) { mutableStateOf(config.underline) }
    var dottedLine by remember(show, config.dottedLine) { mutableStateOf(config.dottedLine) }
    var underlineExtend by remember(show, config.underlineExtend) { mutableStateOf(config.underlineExtend) }
    var underlineColor by remember(show, config.underlineColor) { mutableStateOf(config.underlineColor) }
    var underlineHeight by remember(show, config.underlineHeight) { mutableFloatStateOf(config.underlineHeight.toFloat()) }
    var underlinePadding by remember(show, config.underlinePadding) { mutableFloatStateOf(config.underlinePadding.toFloat()) }
    var dottedBase by remember(show, config.dottedBase) { mutableFloatStateOf(config.dottedBase) }
    var dottedRatio by remember(show, config.dottedRatio) { mutableFloatStateOf(config.dottedRatio) }
    var showColorPicker by remember { mutableStateOf(false) }

    AppModalBottomSheet(
        show = show,
        onDismissRequest = onDismissRequest,
        title = stringResource(R.string.text_underline),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 16.dp),
        ) {
            TinySwitchSettingItem(
                title = stringResource(R.string.text_underline),
                checked = underline,
                onCheckedChange = {
                    underline = it
                    onIntent(ReadBookIntent.UpdateConfig(ConfigUpdate.Underline(it)))
                    if (!it) {
                        dottedLine = false
                        onIntent(ReadBookIntent.UpdateConfig(ConfigUpdate.DottedLine(false)))
                    }
                },
            )
            TinyColorSettingItem(
                title = stringResource(R.string.underline_color),
                colorValue = underlineColor,
                onClick = { showColorPicker = true },
            )
            TinySwitchSettingItem(
                title = stringResource(R.string.text_dottedline),
                checked = dottedLine,
                enabled = underline,
                onCheckedChange = {
                    dottedLine = it
                    onIntent(ReadBookIntent.UpdateConfig(ConfigUpdate.DottedLine(it)))
                },
            )
            TinySwitchSettingItem(
                title = stringResource(R.string.underline_extend),
                checked = underlineExtend,
                onCheckedChange = {
                    underlineExtend = it
                    onIntent(ReadBookIntent.UpdateConfig(ConfigUpdate.UnderlineExtend(it)))
                },
            )

            // Underline height & padding
            TinySliderSettingItem(
                title = stringResource(R.string.underline_height),
                value = underlineHeight,
                valueRange = 0f..20f,
                // 拖动中只更新预览，松手一次下发（逐帧 UpdateConfig 会逐帧刷新页面）
                onValueChange = { value -> underlineHeight = value },
                onValueChangeFinished = {
                    onIntent(ReadBookIntent.UpdateConfig(ConfigUpdate.UnderlineHeight(underlineHeight.toInt())))
                },
            )
            TinySliderSettingItem(
                title = stringResource(R.string.underline_padding),
                value = underlinePadding,
                valueRange = 0f..20f,
                // 拖动中只更新预览，松手一次下发（逐帧 UpdateConfig 会逐帧刷新页面）
                onValueChange = { value -> underlinePadding = value },
                onValueChangeFinished = {
                    onIntent(ReadBookIntent.UpdateConfig(ConfigUpdate.UnderlinePadding(underlinePadding.toInt())))
                },
            )

            Spacer(Modifier.height(8.dp))

            // Dotted line section title
            AppText(
                text = stringResource(R.string.text_dottedline),
                style = LegadoTheme.typography.titleSmallEmphasized,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(8.dp))

            // Dotted line sliders
            TinySliderSettingItem(
                title = stringResource(R.string.dotted_line_black),
                value = dottedBase,
                valueRange = 0f..20f,
                // 拖动中只更新预览，松手一次下发（逐帧 UpdateConfig 会逐帧刷新页面）
                onValueChange = { value -> dottedBase = value },
                onValueChangeFinished = {
                    onIntent(ReadBookIntent.UpdateConfig(ConfigUpdate.DottedBase(dottedBase)))
                },
            )
            TinySliderSettingItem(
                title = stringResource(R.string.dotted_line_while),
                value = dottedRatio,
                valueRange = 0f..20f,
                // 拖动中只更新预览，松手一次下发（逐帧 UpdateConfig 会逐帧刷新页面）
                onValueChange = { value -> dottedRatio = value },
                onValueChangeFinished = {
                    onIntent(ReadBookIntent.UpdateConfig(ConfigUpdate.DottedRatio(dottedRatio)))
                },
            )
        }
    }

    // Color picker
    ColorPickerSheet(
        show = showColorPicker,
        initialColor = underlineColor,
        onDismissRequest = { showColorPicker = false },
        onColorSelected = { color ->
            underlineColor = color
            onIntent(ReadBookIntent.UpdateConfig(ConfigUpdate.UnderlineColor(color)))
            showColorPicker = false
        },
    )
}
