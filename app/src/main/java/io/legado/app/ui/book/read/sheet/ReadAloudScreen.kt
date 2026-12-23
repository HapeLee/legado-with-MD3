package io.legado.app.ui.book.read.sheet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.domain.model.settings.ReadAloudTimerMode
import io.legado.app.domain.model.readaloud.ReadAloudSpeedLimit
import io.legado.app.ui.book.read.ReadBookIntent
import io.legado.app.ui.book.read.ReadBookUiState
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.button.series.MediumTonalButton
import io.legado.app.ui.widget.components.settingItem.TinyClickableSettingItem
import io.legado.app.ui.widget.components.settingItem.TinySliderSettingItem
import io.legado.app.ui.widget.components.settingItem.TinySwitchSettingItem
import io.legado.app.ui.widget.components.text.AppText

/**
 * 经典朗读控制面板的内容。
 *
 * 它自身不是弹层：宿主提供层级与动画。阅读界面用 `AppModalBottomSheet` 承载
 * （保留自下而上的进出动画与下拉关闭手势），因此不会再被塞进阅读菜单的一页里。
 */
@Composable
fun ReadAloudContent(
    state: ReadBookUiState,
    onIntent: (ReadBookIntent) -> Unit,
    onDismissRequest: () -> Unit,
    onOpenChapterList: () -> Unit,
    onGoToBackground: () -> Unit,
    onOpenMainMenu: () -> Unit,
    onShowReadAloudConfig: () -> Unit,
    onShowTimerSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ttsSpeechRate = state.readAloudTtsSpeechRate
    val speedMax = ReadAloudSpeedLimit.sliderMax(state.readAloudMaxPlaybackSpeed)
    val speedValue = ttsSpeechRate.coerceIn(0, maxOf(speedMax, 0))
    // 上限收到 0.5× 时档位只剩 0，Compose 不允许 valueRange 0..0 / steps=-1；锁在 0 档并禁用即可。
    val sliderCeiling = maxOf(speedMax, 1)
    var speechRatePreview by remember(speedValue, speedMax) {
        mutableFloatStateOf(speedValue.toFloat())
    }
    // 总音量同样只在松手时提交：拖动中每像素写 prefs 并回灌会让滑块来回跳
    var bgmVolumePreview by remember(state.bgmVolume) {
        mutableFloatStateOf(state.bgmVolume * 100f)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
    ) {
        // Media controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MediumTonalButton(
                onClick = { onIntent(ReadBookIntent.ReadAloudPrevParagraph) },
                icon = Icons.Default.SkipPrevious,
                contentDescription = stringResource(R.string.prev_sentence),
            )
            Spacer(Modifier.width(6.dp))
            MediumTonalButton(
                onClick = { onIntent(ReadBookIntent.ReadAloudTogglePause) },
                icon = if (state.isReadAloudPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                contentDescription = stringResource(
                    if (state.isReadAloudPaused) R.string.audio_play else R.string.pause
                ),
            )
            Spacer(Modifier.width(6.dp))
            MediumTonalButton(
                onClick = {
                    onIntent(ReadBookIntent.ReadAloudStop)
                    onDismissRequest()
                },
                icon = Icons.Default.Stop,
                contentDescription = stringResource(R.string.stop),
            )
            Spacer(Modifier.width(6.dp))
            MediumTonalButton(
                onClick = { onIntent(ReadBookIntent.ReadAloudNextParagraph) },
                icon = Icons.Default.SkipNext,
                text = stringResource(R.string.next_sentence),
            )
        }

        Spacer(Modifier.height(12.dp))

        TinyClickableSettingItem(
            title = stringResource(R.string.set_timer),
            description = readAloudTimerSummary(state),
            onClick = onShowTimerSettings,
        )

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MediumTonalButton(
                onClick = { onIntent(ReadBookIntent.ReadAloudPrevChapter) },
                text = stringResource(R.string.previous_chapter),
                modifier = Modifier.weight(1f),
            )
            MediumTonalButton(
                onClick = { onIntent(ReadBookIntent.ReadAloudNextChapter) },
                text = stringResource(R.string.next_chapter),
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(Modifier.height(12.dp))

        // 多角色朗读 / 多角色分配 / 背景音乐分配 / 人物配音 / 本章背景音乐 / AI 场景分配
        // 都是「一次性设定」的入口，统一收进朗读设置卡片「引擎与音色」，控制面板只留
        // 播放中随时要拧的总音量，避免这里堆一排半用不上的开关。
        //
        // 总音量：朗读设置里的这一根是「背景音乐相对人声整体多响」，
        // 与配乐库每条曲子的音量、段内音量相乘
        TinySliderSettingItem(
            title = stringResource(R.string.cast_bgm_master_volume),
            value = state.bgmVolume * 100f,
            valueRange = 0f..100f,
            steps = 19,
            valueFormat = { "${it.toInt()}%" },
            onValueChange = { bgmVolumePreview = it },
            onValueChangeFinished = {
                onIntent(ReadBookIntent.SetBgmVolume(bgmVolumePreview / 100f))
            },
        )
        Spacer(Modifier.height(12.dp))
        TinySwitchSettingItem(
            title = stringResource(R.string.flow_sys),
            checked = state.readAloudTtsFollowSys,
            onCheckedChange = {
                onIntent(ReadBookIntent.SetReadAloudTtsFollowSys(it))
            },
        )

        TinySliderSettingItem(
            title = stringResource(R.string.read_aloud_speed),
            description = stringResource(R.string.read_aloud_speed_summary),
            value = speedValue.toFloat(),
            valueRange = 0f..sliderCeiling.toFloat(),
            steps = (sliderCeiling - 1).coerceAtLeast(0),
            enabled = !state.readAloudTtsFollowSys && speedMax > 0,
            // 拖动中写设置会与外部 value 回流打架（滑块来回跳），松手才提交
            onValueChange = { speechRatePreview = it },
            onValueChangeFinished = {
                onIntent(
                    ReadBookIntent.SetReadAloudTtsSpeechRate(
                        speechRatePreview.toInt().coerceIn(0, maxOf(speedMax, 0))
                    )
                )
            },
        )

        Spacer(Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            ActionButton(
                icon = Icons.Default.Menu,
                label = stringResource(R.string.main_menu),
                onClick = onOpenMainMenu,
            )
            ActionButton(
                icon = Icons.AutoMirrored.Filled.List,
                label = stringResource(R.string.chapter_list),
                onClick = onOpenChapterList,
            )
            ActionButton(
                icon = Icons.Default.VisibilityOff,
                label = stringResource(R.string.to_backstage),
                onClick = onGoToBackground,
            )
            ActionButton(
                icon = Icons.Default.Settings,
                label = stringResource(R.string.setting),
                onClick = onShowReadAloudConfig,
            )
            ActionButton(
                icon = Icons.Default.Headphones,
                label = stringResource(R.string.switch_to_read_aloud_player),
                onClick = { onIntent(ReadBookIntent.OpenReadAloudPlayer) },
            )
        }
    }
}

/**
 * 定时入口的摘要：按当前模式显示剩余分钟或剩余章数，未开启显示「关闭」。
 */
@Composable
private fun readAloudTimerSummary(state: ReadBookUiState): String = when {
    state.readAloudTimerMode == ReadAloudTimerMode.Chapter.storageValue &&
            state.readAloudTimerChapters > 0 ->
        stringResource(R.string.timer_chapters, state.readAloudTimerChapters)

    state.readAloudTimerMode == ReadAloudTimerMode.Minute.storageValue &&
            state.readAloudTtsTimer > 0 ->
        stringResource(R.string.timer_m, state.readAloudTtsTimer)

    else -> stringResource(R.string.close)
}

@Composable
private fun ActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MediumTonalButton(
            onClick = onClick,
            icon = icon,
            contentDescription = label,
        )
        Spacer(Modifier.height(4.dp))
        AppText(
            text = label,
            style = LegadoTheme.typography.labelSmall,
            // 下方文字与按钮的 contentDescription 重复，清掉语义只留按钮一个焦点，
            // 避免“设置/后台”这类入口被朗读两遍。
            modifier = Modifier.clearAndSetSemantics { },
            // 底栏有五个入口，标签在窄屏上会换行；单行 + 省略号保证按钮行高一致
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}
