package io.legado.app.ui.book.read.sheet

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.constant.ReadAloudBgMode
import io.legado.app.domain.model.AiReasoningLevel
import io.legado.app.domain.model.readaloud.ReadAloudContentSplitSetting
import io.legado.app.domain.model.readaloud.ReadAloudSplitSymbol
import io.legado.app.domain.model.settings.ReadAloudContentSplitMode
import io.legado.app.domain.gateway.ReadAloudSettingsGateway
import io.legado.app.feature.readaloud.battery.ReadAloudBatteryOptimizationRoute
import io.legado.app.feature.readaloud.overlay.ReadAloudOverlayPermissionRoute
import io.legado.app.ui.book.read.ReadAloudSubPage
import io.legado.app.ui.book.read.ReadBookIntent
import io.legado.app.ui.book.read.ReadBookSheet
import io.legado.app.ui.book.read.ReadBookUiState
import io.legado.app.ui.book.readaloud.player.ReadAloudPlayerIntent
import io.legado.app.ui.book.readaloud.player.ReadAloudPlayerUiState
import io.legado.app.ui.widget.components.SectionTitle
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
import io.legado.app.ui.widget.components.settingItem.SliderSettingItem
import io.legado.app.ui.widget.components.settingItem.TinyClickableSettingItem
import io.legado.app.ui.widget.components.settingItem.TinyDropdownSettingItem
import io.legado.app.ui.widget.components.settingItem.TinySettingItem
import io.legado.app.ui.widget.components.settingItem.TinySwitchSettingItem
import io.legado.app.ui.widget.components.tabRow.CardTabRow
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext

@Composable
fun ReadAloudConfigContent(
    state: ReadBookUiState,
    playerState: ReadAloudPlayerUiState,
    onIntent: (ReadBookIntent) -> Unit,
    onPlayerIntent: (ReadAloudPlayerIntent) -> Unit,
    modifier: Modifier = Modifier,
    /**
     * true 表示内容被整页宿主承载，数值项就地铺开成滑块；
     * false（默认）表示宿主是卡片弹层，数值项继续打开选择器弹层。
     */
    asPage: Boolean = false,
    /**
     * 卡片停在哪个 tab（0=常规，1=引擎与音色，2=角色与配乐）。宿主是窗口级浮层时这份状态
     * 必须存在浮层外面：压进整屏页（引擎与音色 / 角色与配乐里那几个跳转项）会把这层
     * composition 拆掉，`rememberPagerState` 的初值回到 0，用户看到的就是「从子项进去、
     * 回来落在常规」。
     */
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    /**
     * 是否展示「本章背景音乐 / AI 识别背景音乐」这两个正文内浮层入口。
     *
     * 它们发出的意图由阅读器 ViewModel 的分配域处理，听书播放页是 Activity 级浮层、
     * 没有这套宿主，传 false 以免留下点了没反应的死入口。
     */
    bgmSceneActionsEnabled: Boolean = true,
) {
    val pagerState = rememberPagerState(initialPage = selectedTab, pageCount = { 3 })
    val scope = rememberCoroutineScope()
    // 双向：宿主给的 tab 推着 pager 走（弹层重建后停在原页），滑页/点 tab 再写回宿主
    LaunchedEffect(selectedTab) {
        if (pagerState.currentPage != selectedTab) pagerState.scrollToPage(selectedTab)
    }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }
            .distinctUntilChanged()
            .collect(onTabSelected)
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
    ) {
        CardTabRow(
            modifier = modifier,
            tabTitles = listOf(
                stringResource(R.string.read_aloud_settings_general_tab),
                stringResource(R.string.read_aloud_settings_voice_tab),
                stringResource(R.string.read_aloud_settings_casting_tab),
            ),
            selectedTabIndex = pagerState.currentPage,
            onTabSelected = { page ->
                scope.launch { pagerState.animateScrollToPage(page) }
            }
        )
        HorizontalPager(
            state = pagerState,
            verticalAlignment = Alignment.Top,
            // 页数不多，手势频繁停在边界；保留平台 stretch 过冲会在松手后反向回弹。
            overscrollEffect = null,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false),
        ) { page ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(top = 8.dp, bottom = 16.dp),
            ) {
                if (page == 0) {
                    TinyDropdownSettingItem(
                        title = stringResource(R.string.default_read_aloud_interface),
                        selectedValue = state.defaultReadAloudInterface,
                        displayEntries = arrayOf(
                            stringResource(R.string.read_aloud_interface_classic),
                            stringResource(R.string.read_aloud_interface_player),
                        ),
                        entryValues = arrayOf("classic", "player"),
                        description = stringResource(R.string.default_read_aloud_interface_summary),
                        onValueChange = { onIntent(ReadBookIntent.SetDefaultReadAloudInterface(it)) },
                    )
                    // 纠音表：写 prefs（随 config.xml 进备份），入口放在「常规」页靠前，
                    // 与「引擎与音色」里的音色选择分开——前者改词，后者改声音
                    val settingsGateway = remember {
                        GlobalContext.get().get<ReadAloudSettingsGateway>()
                    }
                    var showPronunciations by remember { mutableStateOf(false) }
                    var pronunciationEntries by remember {
                        mutableStateOf(settingsGateway.currentSettings.pronunciations)
                    }
                    var speedCapTick by remember {
                        mutableStateOf((settingsGateway.currentSettings.playbackSpeedCap * 10).toInt())
                    }
                    var effectLeadMs by remember {
                        mutableStateOf(settingsGateway.currentSettings.effectLeadMs)
                    }
                    var synthesisSpeedSplit by remember {
                        mutableStateOf(settingsGateway.currentSettings.synthesisSpeedSplit)
                    }
                    var cacheTextIndexEntries by remember {
                        mutableStateOf(settingsGateway.currentSettings.cacheTextIndexEntries)
                    }
                    TinyClickableSettingItem(
                        title = stringResource(R.string.read_aloud_pronunciations),
                        description = stringResource(
                            R.string.read_aloud_pronunciations_summary,
                            pronunciationEntries.size,
                        ),
                        onClick = { showPronunciations = true },
                    )
                    PronunciationSheet(
                        show = showPronunciations,
                        entries = pronunciationEntries,
                        onDismiss = { showPronunciations = false },
                        onCommit = { entries ->
                            scope.launch {
                                settingsGateway.update { it.copy(pronunciations = entries) }
                                pronunciationEntries = entries
                                showPronunciations = false
                            }
                        },
                    )
                    // 倍速上限与音效提前量：两项都要「可配置」，只改常量不算落地。
                    // 倍速上限存 0.1× 刻度（0 = 跟随链路自身上限），提前量存毫秒。
                    ReadAloudNumberSliderItem(
                        title = stringResource(R.string.read_aloud_speed_cap),
                        description = stringResource(
                            R.string.read_aloud_speed_cap_summary,
                            if (speedCapTick == 0) {
                                stringResource(
                                    R.string.read_aloud_speed_cap_follow,
                                    state.readAloudMaxPlaybackSpeed,
                                )
                            } else {
                                "%.1f×".format(speedCapTick / 10f)
                            },
                        ),
                        value = speedCapTick,
                        defaultValue = 0,
                        valueRange = 0f..85f,
                        onValueChange = { value ->
                            speedCapTick = value
                            scope.launch {
                                settingsGateway.update {
                                    it.copy(playbackSpeedCap = value / 10f)
                                }
                            }
                        },
                    )
                    ReadAloudNumberSliderItem(
                        title = stringResource(R.string.read_aloud_effect_lead),
                        description = stringResource(
                            R.string.read_aloud_effect_lead_summary,
                            effectLeadMs,
                        ),
                        value = effectLeadMs,
                        defaultValue = 900,
                        valueRange = 0f..2000f,
                        onValueChange = { value ->
                            effectLeadMs = value
                            scope.launch {
                                settingsGateway.update { it.copy(effectLeadMs = value) }
                            }
                        },
                    )
                    TinySwitchSettingItem(
                        title = stringResource(R.string.read_aloud_synthesis_speed_split),
                        description = stringResource(
                            R.string.read_aloud_synthesis_speed_split_summary,
                        ),
                        checked = synthesisSpeedSplit,
                        onCheckedChange = { checked ->
                            synthesisSpeedSplit = checked
                            scope.launch {
                                settingsGateway.update {
                                    it.copy(synthesisSpeedSplit = checked)
                                }
                            }
                        },
                    )
                    ReadAloudNumberSliderItem(
                        title = stringResource(R.string.read_aloud_cache_index_entries),
                        description = stringResource(
                            R.string.read_aloud_cache_index_entries_summary,
                            cacheTextIndexEntries,
                        ),
                        value = cacheTextIndexEntries,
                        defaultValue = 10_000,
                        valueRange = 200f..20_000f,
                        onValueChange = { value ->
                            cacheTextIndexEntries = value
                            scope.launch {
                                settingsGateway.update {
                                    it.copy(cacheTextIndexEntries = value)
                                }
                            }
                        },
                    )
                    TinyDropdownSettingItem(
                        title = stringResource(R.string.read_aloud_player_background),
                        selectedValue = playerState.bgMode.toString(),
                        displayEntries = arrayOf(
                            stringResource(R.string.read_aloud_bg_solid),
                            stringResource(R.string.read_aloud_bg_blur),
                            stringResource(R.string.read_aloud_bg_flowing_light),
                            stringResource(R.string.read_aloud_bg_transparent),
                        ),
                        entryValues = arrayOf(
                            ReadAloudBgMode.Solid.toString(),
                            ReadAloudBgMode.Blur.toString(),
                            ReadAloudBgMode.FlowingLight.toString(),
                            ReadAloudBgMode.Transparent.toString(),
                        ),
                        onValueChange = { onPlayerIntent(ReadAloudPlayerIntent.SetBgMode(it.toInt())) },
                    )
                    // 与阅读器的「标题位置=隐藏」互不影响：那边管正文渲染，这边管朗读队列
                    TinySwitchSettingItem(
                        title = stringResource(R.string.read_aloud_chapter_title),
                        description = stringResource(R.string.read_aloud_chapter_title_summary),
                        checked = state.readChapterTitle,
                        onCheckedChange = {
                            onIntent(ReadBookIntent.SetReadChapterTitle(it))
                        },
                    )
                    TinySwitchSettingItem(
                        title = stringResource(R.string.show_read_aloud_capsule),
                        description = stringResource(R.string.show_read_aloud_capsule_summary),
                        checked = state.showReadAloudCapsule,
                        onCheckedChange = {
                            onIntent(ReadBookIntent.SetShowReadAloudCapsule(it))
                        },
                    )
                    if (state.showReadAloudCapsule) {
                        ReadAloudOverlayPermissionRoute()
                        TinySwitchSettingItem(
                            title = stringResource(R.string.capsule_auto_collapse),
                            description = stringResource(R.string.capsule_auto_collapse_summary),
                            checked = state.capsuleAutoCollapse,
                            onCheckedChange = {
                                onIntent(ReadBookIntent.SetCapsuleAutoCollapse(it))
                            },
                        )
                        // 胶囊的圆角/背景/头像形状：只在胶囊开着时才有意义，跟着上面的开关一起出现
                        TinyClickableSettingItem(
                            title = stringResource(R.string.capsule_style_title),
                            description = stringResource(R.string.capsule_style_hub_summary),
                            onClick = {
                                onIntent(
                                    ReadBookIntent.OpenReadAloudSubPage(ReadAloudSubPage.CapsuleStyle)
                                )
                            },
                        )
                    }
                    TinySwitchSettingItem(
                        title = stringResource(R.string.ignore_audio_focus_title),
                        description = stringResource(R.string.ignore_audio_focus_summary),
                        checked = state.readAloudIgnoreAudioFocus,
                        onCheckedChange = {
                            onIntent(ReadBookIntent.SetReadAloudIgnoreAudioFocus(it))
                        },
                    )
                    TinySwitchSettingItem(
                        title = stringResource(R.string.pause_read_aloud_while_phone_calls_title),
                        description = stringResource(R.string.pause_read_aloud_while_phone_calls_summary),
                        checked = state.readAloudPauseOnPhoneCall,
                        enabled = state.readAloudIgnoreAudioFocus,
                        onCheckedChange = {
                            onIntent(ReadBookIntent.SetReadAloudPauseOnPhoneCall(it))
                        },
                    )
                    TinySwitchSettingItem(
                        title = stringResource(R.string.read_aloud_wake_lock),
                        description = stringResource(R.string.read_aloud_wake_lock_summary),
                        checked = state.readAloudWakeLock,
                        onCheckedChange = {
                            onIntent(ReadBookIntent.SetReadAloudWakeLock(it))
                        },
                    )
                    TinySwitchSettingItem(
                        title = stringResource(R.string.read_aloud_keep_on_exit),
                        description = stringResource(R.string.read_aloud_keep_on_exit_summary),
                        checked = state.readAloudKeepOnExit,
                        onCheckedChange = {
                            onIntent(ReadBookIntent.SetReadAloudKeepOnExit(it))
                        },
                    )
                    ReadAloudBatteryOptimizationRoute()
                    TinySwitchSettingItem(
                        title = stringResource(R.string.pref_media_button_per_next),
                        description = stringResource(R.string.pref_media_button_per_next_summary),
                        checked = state.readAloudMediaButtonPerNext,
                        onCheckedChange = {
                            onIntent(ReadBookIntent.SetReadAloudMediaButtonPerNext(it))
                        },
                    )
                    TinySwitchSettingItem(
                        title = stringResource(R.string.read_aloud_android_media_control),
                        description = stringResource(R.string.read_aloud_android_media_control_summary),
                        checked = state.readAloudAndroidMediaControl,
                        onCheckedChange = {
                            onIntent(ReadBookIntent.SetReadAloudAndroidMediaControl(it))
                        },
                    )
                    TinySwitchSettingItem(
                        title = stringResource(R.string.system_media_control_compatibility_change),
                        description = stringResource(R.string.system_media_control_compatibility_change_summary),
                        checked = state.readAloudSystemMediaCompat,
                        onCheckedChange = {
                            onIntent(ReadBookIntent.SetReadAloudSystemMediaCompat(it))
                        },
                    )
                    TinySwitchSettingItem(
                        title = stringResource(R.string.stream_read_aloud_audio),
                        description = stringResource(R.string.stream_read_aloud_audio_summary),
                        checked = state.readAloudStreamAudio,
                        onCheckedChange = {
                            onIntent(ReadBookIntent.SetReadAloudStreamAudio(it))
                        },
                    )
                    TinyClickableSettingItem(
                        title = stringResource(R.string.reset_read_aloud_capsule_position),
                        description = stringResource(R.string.reset_read_aloud_capsule_position_summary),
                        onClick = { onIntent(ReadBookIntent.ResetReadAloudCapsulePosition) },
                    )
                } else if (page == 1) {
                    // 引擎与音色：语音从哪来、正文怎么切分。控制面板里原有的多角色、人物配音、
                    // 配乐入口都已收进朗读设置，这里留在「引擎与音色」「角色与配乐」两个 tab，
                    // 用户不必在正文和朗读设置之间来回找同一个开关。
                    SectionTitle(stringResource(R.string.read_aloud_section_engine))
                    TinyClickableSettingItem(
                        title = stringResource(R.string.read_aloud_engines_and_voices),
                        description = stringResource(R.string.read_aloud_engines_and_voices_summary),
                        onClick = { onIntent(ReadBookIntent.OpenTtsEnginesAndVoices) },
                    )
                    TinyClickableSettingItem(
                        title = stringResource(R.string.sys_tts_config),
                        onClick = { onIntent(ReadBookIntent.OpenSystemTtsSettings) },
                    )
                    TinyClickableSettingItem(
                        title = stringResource(R.string.tts_cache_manage),
                        description = stringResource(R.string.tts_cache_manage_summary),
                        onClick = { onIntent(ReadBookIntent.OpenTtsCache) },
                    )
                    if (asPage) {
                        // 整页宿主自己就是一层，数值项直接铺开成滑块：
                        // 再叠一层选择器 sheet 会重新引入「sheet 套 sheet」的层级问题。
                        ReadAloudNumberSliderItem(
                            title = stringResource(R.string.read_aloud_preload),
                            description = stringResource(
                                R.string.read_aloud_preload_summary, state.preDownloadNum,
                            ),
                            value = state.preDownloadNum,
                            defaultValue = 10,
                            valueRange = 0f..100f,
                            onValueChange = { onIntent(ReadBookIntent.ApplyPreDownloadNum(it)) },
                        )
                        ReadAloudNumberSliderItem(
                            title = stringResource(R.string.tts_pre_synthesis_concurrency),
                            description = stringResource(
                                R.string.tts_pre_synthesis_concurrency_summary,
                                state.preSynthesisConcurrency,
                            ),
                            value = state.preSynthesisConcurrency,
                            defaultValue = 3,
                            valueRange = 1f..8f,
                            onValueChange = {
                                onIntent(ReadBookIntent.ApplyPreSynthesisConcurrency(it))
                            },
                        )
                        ReadAloudNumberSliderItem(
                            title = stringResource(R.string.tts_paragraph_interval),
                            description = stringResource(
                                R.string.tts_paragraph_interval_summary,
                                state.readAloudParagraphInterval,
                            ),
                            value = state.readAloudParagraphInterval,
                            defaultValue = 0,
                            valueRange = 0f..5000f,
                            onValueChange = { onIntent(ReadBookIntent.ApplyParagraphInterval(it)) },
                        )
                        ReadAloudNumberSliderItem(
                            title = stringResource(R.string.audio_cache_clean_time),
                            description = stringResource(
                                R.string.audio_cache_clean_time_summary,
                                state.audioCacheCleanTime,
                            ),
                            value = state.audioCacheCleanTime,
                            defaultValue = 10,
                            valueRange = 0f..10080f,
                            onValueChange = { onIntent(ReadBookIntent.ApplyAudioCacheCleanTime(it)) },
                        )
                    } else {
                        TinyClickableSettingItem(
                            title = stringResource(R.string.read_aloud_preload),
                            onClick = { onIntent(ReadBookIntent.OpenPreDownloadNumPicker) },
                        )
                        TinyClickableSettingItem(
                            title = stringResource(R.string.tts_pre_synthesis_concurrency),
                            onClick = {
                                onIntent(ReadBookIntent.OpenPreSynthesisConcurrencyPicker)
                            },
                        )
                        TinyClickableSettingItem(
                            title = stringResource(R.string.tts_paragraph_interval),
                            onClick = { onIntent(ReadBookIntent.OpenParagraphIntervalPicker) },
                        )
                        TinyClickableSettingItem(
                            title = stringResource(R.string.audio_cache_clean_time),
                            onClick = { onIntent(ReadBookIntent.OpenCacheCleanTimePicker) },
                        )
                    }
                    TinyClickableSettingItem(
                        title = stringResource(R.string.clear_cache),
                        onClick = { onIntent(ReadBookIntent.ClearTtsCache) },
                    )

                    SectionTitle(stringResource(R.string.read_aloud_section_analysis))
                    TinyDropdownSettingItem(
                        title = stringResource(R.string.speech_analysis_mode),
                        selectedValue = state.speechAnalysisMode,
                        displayEntries = arrayOf(
                            stringResource(R.string.speech_analysis_rule),
                            stringResource(R.string.speech_analysis_rule_ai),
                            stringResource(R.string.speech_analysis_ai),
                        ),
                        entryValues = arrayOf("rule", "rule_with_ai", "ai_understanding"),
                        description = when (state.speechAnalysisMode) {
                            "rule_with_ai" -> stringResource(R.string.speech_analysis_rule_ai_summary)
                            "ai_understanding" -> stringResource(R.string.speech_analysis_ai_summary)
                            else -> stringResource(R.string.speech_analysis_rule_summary)
                        },
                        onValueChange = { onIntent(ReadBookIntent.SetSpeechAnalysisMode(it)) },
                    )
                    TinyDropdownSettingItem(
                        title = stringResource(R.string.speech_analysis_reasoning_level),
                        selectedValue = state.speechAnalysisReasoningLevel,
                        displayEntries = arrayOf(
                            stringResource(R.string.ai_thinking_off),
                            stringResource(R.string.ai_thinking_auto),
                            stringResource(R.string.ai_reasoning_level_low),
                            stringResource(R.string.ai_reasoning_level_medium),
                            stringResource(R.string.ai_reasoning_level_high),
                            stringResource(R.string.ai_reasoning_level_xhigh),
                            stringResource(R.string.ai_reasoning_level_max),
                        ),
                        entryValues = AiReasoningLevel.entries
                            .map { it.storageValue }
                            .toTypedArray(),
                        description = stringResource(
                            R.string.speech_analysis_reasoning_level_summary
                        ),
                        onValueChange = {
                            onIntent(ReadBookIntent.SetSpeechAnalysisReasoningLevel(it))
                        },
                    )
                    TinyDropdownSettingItem(
                        title = stringResource(R.string.read_aloud_content_split_mode),
                        selectedValue = state.readAloudContentSplitMode,
                        displayEntries = arrayOf(
                            stringResource(R.string.read_aloud_content_split_default),
                            stringResource(R.string.read_aloud_content_split_paragraph),
                            stringResource(R.string.read_aloud_content_split_page),
                            stringResource(R.string.read_aloud_content_split_symbols),
                        ),
                        entryValues = ReadAloudContentSplitMode.entries
                            .map { it.storageValue }
                            .toTypedArray(),
                        description = when (state.readAloudContentSplitMode) {
                            ReadAloudContentSplitMode.Paragraph.storageValue ->
                                stringResource(R.string.read_aloud_content_split_paragraph_summary)

                            ReadAloudContentSplitMode.Page.storageValue ->
                                stringResource(R.string.read_aloud_content_split_page_summary)

                            ReadAloudContentSplitMode.Symbols.storageValue ->
                                stringResource(R.string.read_aloud_content_split_symbols_summary)

                            else ->
                                stringResource(R.string.read_aloud_content_split_default_summary)
                        },
                        onValueChange = { value ->
                            onIntent(
                                ReadBookIntent.SetReadAloudContentSplitMode(
                                    ReadAloudContentSplitSetting.encode(
                                        mode = ReadAloudContentSplitMode.fromStorage(value),
                                        symbols = state.readAloudContentSplitSymbols
                                            .mapNotNull { it.firstOrNull() }
                                            .ifEmpty { ReadAloudSplitSymbol.sentenceEnds },
                                    )
                                )
                            )
                        },
                    )
                    if (state.readAloudContentSplitMode ==
                        ReadAloudContentSplitMode.Symbols.storageValue
                    ) {
                        // 未显式保存过标点时实际生效的是默认句末标点，界面必须显示同一集合，
                        // 否则勾选框全空、朗读却仍按句末标点切分。
                        val selected = state.readAloudContentSplitSymbols
                            .mapNotNull { it.firstOrNull() }
                            .toSet()
                            .ifEmpty { ReadAloudSplitSymbol.sentenceEnds }
                        ContentSplitSymbolSettingItem(
                            selectedSymbols = selected.map(Char::toString).toImmutableSet(),
                            onToggle = { symbol, checked ->
                                // 至少保留一个标点：全部取消会让「按符号」退化成整段
                                val next = if (checked) selected + symbol else selected - symbol
                                if (next.isNotEmpty()) {
                                    onIntent(
                                        ReadBookIntent.SetReadAloudContentSplitMode(
                                            ReadAloudContentSplitSetting.encode(
                                                mode = ReadAloudContentSplitMode.Symbols,
                                                symbols = next,
                                            )
                                        )
                                    )
                                }
                            },
                        )
                    }

                } else {
                    // 角色与配乐：谁在读、配什么乐。分片/推理这些决定「谁在说话」的分析项
                    // 留在引擎与音色侧（属合成管线），这里只放多角色与背景音乐本身。
                    SectionTitle(stringResource(R.string.read_aloud_section_casting))
                    TinySwitchSettingItem(
                        title = stringResource(R.string.use_multi_speaker),
                        description = stringResource(R.string.use_multi_speaker_summary),
                        checked = state.useMultiSpeaker,
                        onCheckedChange = {
                            onIntent(ReadBookIntent.SetUseMultiSpeaker(it))
                        },
                    )
                    TinySwitchSettingItem(
                        title = stringResource(R.string.multi_role_cast),
                        description = stringResource(R.string.multi_role_cast_summary),
                        checked = state.multiRoleCast,
                        onCheckedChange = {
                            onIntent(ReadBookIntent.SetMultiRoleCast(it))
                        },
                    )
                    TinyClickableSettingItem(
                        title = stringResource(R.string.read_aloud_character_casting),
                        description = stringResource(R.string.book_voice_casting_entry_summary),
                        onClick = { onIntent(ReadBookIntent.OpenBookVoiceCasting) },
                    )
                    TinyClickableSettingItem(
                        title = stringResource(R.string.cast_voice_pool),
                        description = stringResource(R.string.cast_voice_pool_summary),
                        onClick = {
                            onIntent(
                                ReadBookIntent.OpenReadAloudSubPage(ReadAloudSubPage.VoicePool)
                            )
                        },
                    )

                    SectionTitle(stringResource(R.string.read_aloud_section_bgm))
                    TinySwitchSettingItem(
                        title = stringResource(R.string.bgm_assign),
                        description = stringResource(R.string.bgm_assign_summary),
                        checked = state.bgmAssign,
                        onCheckedChange = {
                            onIntent(ReadBookIntent.SetBgmAssign(it))
                        },
                    )
                    TinyClickableSettingItem(
                        title = stringResource(R.string.cast_bgm_pool),
                        description = stringResource(R.string.cast_bgm_pool_summary),
                        onClick = {
                            onIntent(
                                ReadBookIntent.OpenReadAloudSubPage(ReadAloudSubPage.BgmPool)
                            )
                        },
                    )
                    if (bgmSceneActionsEnabled) {
                        // 本章配乐总览 / AI 识别配乐场景都是正文内浮层，需要阅读器 ViewModel
                        // 处理意图；听书播放页没有这套宿主，入口由宿主决定是否展示。
                        TinyClickableSettingItem(
                            title = stringResource(R.string.cast_bgm_scene_table),
                            description = stringResource(R.string.cast_bgm_scene_table_summary),
                            onClick = {
                                onIntent(ReadBookIntent.ShowSheet(ReadBookSheet.BgmSceneTable))
                            },
                        )
                        // 场景识别只依赖「背景音乐分配」这个副开关，与开不开多角色朗读无关
                        TinyClickableSettingItem(
                            title = stringResource(R.string.ai_scene_assign_entry),
                            description = stringResource(R.string.ai_cast_scene_only_hint),
                            onClick = { onIntent(ReadBookIntent.OpenAiSceneDialog) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * 整页宿主用的数值项：直接铺开滑块，不再叠一层选择器弹层。
 */
@Composable
private fun ReadAloudNumberSliderItem(
    title: String,
    description: String,
    value: Int,
    defaultValue: Int,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Int) -> Unit,
) {
    SliderSettingItem(
        title = title,
        description = description,
        value = value.toFloat(),
        defaultValue = defaultValue.toFloat(),
        valueRange = valueRange,
        onValueChange = { onValueChange(it.toInt()) },
    )
}

/**
 * 「按符号」划分方式的标点多选。
 *
 * 至少保留一个标点：全部取消会让「按符号」退化成整段，与用户刚选的划分方式矛盾。
 */
@Composable
private fun ContentSplitSymbolSettingItem(
    selectedSymbols: ImmutableSet<String>,
    onToggle: (Char, Boolean) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    TinySettingItem(
        title = stringResource(R.string.read_aloud_content_split_symbols),
        description = stringResource(R.string.read_aloud_content_split_selected_symbols) + ": " +
                selectedSymbols.joinToString(" "),
        expanded = expanded,
        onExpandChange = { expanded = it },
        expandContent = {
            ReadAloudSplitSymbol.entries.forEach { option ->
                TinySwitchSettingItem(
                    title = stringResource(symbolLabelRes(option)),
                    checked = option.symbol.toString() in selectedSymbols,
                    onCheckedChange = { onToggle(option.symbol, it) },
                )
            }
        },
    )
}

private fun symbolLabelRes(option: ReadAloudSplitSymbol): Int = when (option) {
    ReadAloudSplitSymbol.FullStop -> R.string.symbol_period
    ReadAloudSplitSymbol.Exclamation -> R.string.symbol_exclamation
    ReadAloudSplitSymbol.Question -> R.string.symbol_question
    ReadAloudSplitSymbol.Ellipsis -> R.string.symbol_ellipsis
    ReadAloudSplitSymbol.Semicolon -> R.string.symbol_semicolon
    ReadAloudSplitSymbol.Comma -> R.string.symbol_comma
    ReadAloudSplitSymbol.EnumerationComma -> R.string.symbol_enumeration_comma
    ReadAloudSplitSymbol.Colon -> R.string.symbol_colon
    ReadAloudSplitSymbol.Dot -> R.string.symbol_halfwidth_period
    ReadAloudSplitSymbol.Bang -> R.string.symbol_halfwidth_exclamation
    ReadAloudSplitSymbol.QuestionMark -> R.string.symbol_halfwidth_question
    ReadAloudSplitSymbol.HalfSemicolon -> R.string.symbol_halfwidth_semicolon
    ReadAloudSplitSymbol.HalfComma -> R.string.symbol_halfwidth_comma
    ReadAloudSplitSymbol.HalfColon -> R.string.symbol_halfwidth_colon
}

@Composable
fun ReadAloudNumberConfigSheet(
    show: Boolean,
    title: String,
    description: String,
    value: Int,
    defaultValue: Int,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Int) -> Unit,
    onDismissRequest: () -> Unit,
) {
    AppModalBottomSheet(
        show = show,
        onDismissRequest = onDismissRequest,
        title = title,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp)
        ) {
            SliderSettingItem(
                title = title,
                description = description,
                value = value.toFloat(),
                defaultValue = defaultValue.toFloat(),
                valueRange = valueRange,
                onValueChange = { onValueChange(it.toInt()) },
            )
        }
    }
}
