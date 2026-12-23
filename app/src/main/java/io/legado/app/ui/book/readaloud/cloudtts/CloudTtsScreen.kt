package io.legado.app.ui.book.readaloud.cloudtts

import android.content.ClipData
import android.media.MediaPlayer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.data.entities.HttpTTS
import io.legado.app.domain.model.readaloud.CloudTtsProviderType
import io.legado.app.domain.model.readaloud.ReadAloudVoice
import io.legado.app.domain.model.readaloud.profile
import io.legado.app.help.readaloud.playback.BreezeCloudTtsOptions
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.adaptiveContentPadding
import io.legado.app.ui.widget.components.AppFloatingActionButton
import io.legado.app.ui.widget.components.AppFloatingActionButtonMenu
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.AppTextField
import io.legado.app.ui.widget.components.FabMenuItem
import io.legado.app.ui.widget.components.SearchBar
import io.legado.app.ui.widget.components.alert.AppAlertDialog
import io.legado.app.ui.widget.components.button.series.MediumTonalButton
import io.legado.app.ui.widget.components.filePicker.FilePickerSheet
import io.legado.app.ui.widget.components.icon.AppIcon
import io.legado.app.ui.widget.components.icon.AppIcons
import io.legado.app.ui.widget.components.importComponents.BatchImportDialog
import io.legado.app.ui.widget.components.importComponents.SourceInputDialog
import io.legado.app.ui.widget.components.menu.AppAction
import io.legado.app.ui.widget.components.menu.AppActionGroup
import io.legado.app.ui.widget.components.menu.AppActionMenu
import io.legado.app.ui.widget.components.menu.AppChoiceDropdown
import io.legado.app.ui.widget.components.menu.AppChoiceOption
import io.legado.app.ui.widget.components.menu.AppMenuAnchor
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
import io.legado.app.ui.widget.components.modalBottomSheet.OptionCard
import io.legado.app.ui.widget.components.modalBottomSheet.OptionSheet
import io.legado.app.ui.widget.components.modalBottomSheet.SheetAction
import io.legado.app.ui.widget.components.modalBottomSheet.SheetMenuAction
import io.legado.app.ui.widget.components.settingItem.TinyClickableSettingItem
import io.legado.app.ui.widget.components.settingItem.TinySliderSettingItem
import io.legado.app.ui.widget.components.settingItem.TinySwitchSettingItem
import io.legado.app.ui.widget.components.tabRow.AppTabRow
import io.legado.app.ui.widget.components.tabRow.rememberTabPagerState
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.ui.widget.components.topbar.GlassMediumFlexibleTopAppBar
import io.legado.app.ui.widget.components.topbar.GlassTopAppBarDefaults
import io.legado.app.ui.widget.components.topbar.TopBarActionButton
import io.legado.app.ui.widget.components.topbar.TopBarNavigationButton
import io.legado.app.utils.GSON
import io.legado.app.utils.toastOnUi
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@Composable
fun CloudTtsScreen(
    state: CloudTtsUiState,
    onIntent: (CloudTtsIntent) -> Unit,
    effects: Flow<CloudTtsEffect>,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    // tab 是唯一事实源（在 VM 里）：点 tab / 滑页都回到同一个 SelectTab，见 rememberTabPagerState
    val pagerState = rememberTabPagerState(
        selectedIndex = state.selectedTab.ordinal,
        pageCount = CloudTtsTab.entries.size,
        onPageSelected = { page ->
            CloudTtsTab.entries.getOrNull(page)
                ?.let { onIntent(CloudTtsIntent.SelectTab(it)) }
        },
    )
    var showAddEngineSheet by remember { mutableStateOf(false) }
    var showHttpTtsImportSheet by remember { mutableStateOf(false) }
    var showHttpTtsUrlInput by remember { mutableStateOf(false) }
    // 行尾试听按钮长按：弹出试听文本悬浮窗（改默认文本 / 直接试听草稿）
    var previewTextVoice by remember { mutableStateOf<CloudTtsVoiceItemUi?>(null) }
    // 常驻组合 + show：miuix 的窗口靠 show 驱动退场动画，条件组合会直接丢动画
    VoicePreviewTextDialog(
        voice = previewTextVoice,
        initialText = state.previewText,
        onDismiss = { previewTextVoice = null },
        onPreview = { voice, draft -> onIntent(CloudTtsIntent.PreviewVoice(voice.id, draft)) },
        onConfirm = { draft ->
            onIntent(CloudTtsIntent.SavePreviewText(draft))
            previewTextVoice = null
        },
    )
    val player = remember { MediaPlayer() }
    /** 批量操作的右下角折叠菜单：只在批量模式下有意义，退出就收起来。 */
    var voiceBatchMenuExpanded by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.voiceBatchMode) {
        if (!state.voiceBatchMode) voiceBatchMenuExpanded = false
    }
    val errorTitle = stringResource(R.string.cloud_tts_error)
    val previewPlaybackFailed = stringResource(R.string.cloud_tts_preview_playback_failed)
    DisposableEffect(player) { onDispose { player.release() } }
    LaunchedEffect(effects) {
        effects.collectLatest { effect ->
            when (effect) {
                is CloudTtsEffect.ShowToast -> context.toastOnUi(effect.message)
                is CloudTtsEffect.CopyText -> {
                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(errorTitle, effect.text)))
                    context.toastOnUi(effect.message)
                }
                is CloudTtsEffect.PlayPreview -> runCatching {
                    player.reset()
                    player.setDataSource(effect.path)
                    player.prepare()
                    player.start()
                }.onFailure { onIntent(CloudTtsIntent.ReportError(
                    "$previewPlaybackFailed\n\n${it::class.java.simpleName}: ${it.localizedMessage.orEmpty()}"
                )) }
                CloudTtsEffect.OpenHttpTtsImportPicker,
                CloudTtsEffect.OpenHttpTtsExportPicker,
                is CloudTtsEffect.OpenHttpTtsLogin -> Unit
            }
        }
    }
    val scrollBehavior = GlassTopAppBarDefaults.defaultScrollBehavior()
    AppScaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            GlassMediumFlexibleTopAppBar(
                title = stringResource(R.string.read_aloud_engines_and_voices),
                navigationIcon = { TopBarNavigationButton(onClick = onBack) },
                actions = {
                    if (state.selectedTab == CloudTtsTab.Voices) {
                        TopBarActionButton(
                            onClick = { onIntent(CloudTtsIntent.ToggleVoiceBatchMode) },
                            imageVector = if (state.voiceBatchMode) {
                                Icons.Default.Check
                            } else {
                                Icons.Default.SelectAll
                            },
                            contentDescription = stringResource(
                                if (state.voiceBatchMode) {
                                    R.string.cloud_tts_exit_batch
                                } else {
                                    R.string.cloud_tts_batch_mode
                                }
                            ),
                        )
                    }
                    if (state.selectedTab == CloudTtsTab.Engines) {
                        AppActionMenu(
                            groups = persistentListOf(
                                AppActionGroup(
                                    id = "cloud_tts_engines_menu",
                                    actions = persistentListOf(
                                        AppAction(
                                            id = "import_tts",
                                            label = stringResource(R.string.import_tts),
                                        ),
                                        AppAction(
                                            id = "export_tts_file",
                                            label = stringResource(R.string.export),
                                        ),
                                        AppAction(
                                            id = "copy_tts_url",
                                            label = stringResource(R.string.copy_url),
                                        ),
                                        AppAction(
                                            id = "clear_tts_cache",
                                            label = stringResource(R.string.clear_cache),
                                        ),
                                    ),
                                ),
                            ),
                            onAction = { id ->
                                when (id) {
                                    "import_tts" -> showHttpTtsImportSheet = true
                                    "export_tts_file" -> onIntent(CloudTtsIntent.ExportHttpTtsFile)
                                    "copy_tts_url" -> onIntent(CloudTtsIntent.ExportHttpTtsUrl)
                                    "clear_tts_cache" -> onIntent(CloudTtsIntent.ClearTtsCache)
                                }
                            },
                        ) {
                            AppIcon(
                                imageVector = AppIcons.MoreVert,
                                contentDescription = stringResource(R.string.more_menu),
                            )
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
                bottomContent = {
                    AppTabRow(
                        tabTitles = listOf(
                            stringResource(R.string.cloud_tts_voices_tab),
                            stringResource(R.string.cloud_tts_engines_tab),
                        ),
                        selectedTabIndex = state.selectedTab.ordinal,
                        // 点 tab 只派发意图；滚页交给上面那个 LaunchedEffect，保持一条同步路径
                        onTabSelected = { page ->
                            onIntent(CloudTtsIntent.SelectTab(CloudTtsTab.entries[page]))
                        },
                        isScrollable = false,
                    )
                }
            )
        },
        floatingActionButton = {
            // 批量操作放右下角折叠菜单：列表顶部那条横排按钮划到下面就够不着了
            if (state.selectedTab == CloudTtsTab.Voices && state.voiceBatchMode) {
                val selectedCount = state.selectedVoiceIds.size
                AppFloatingActionButtonMenu(
                    // 组件内部自带 horizontal 16 / vertical 24 的内边距，不抵消的话这颗
                    // 会比平时那颗 FAB 往里缩，进出批量模式时位置一跳（用户说的「割裂」）。
                    // 数值是量出来的：真机上两颗左沿都落在 1188px，纵向 24dp 会低 28px
                    // （560dpi = 8dp），所以 x 补满 16、y 只补 16。
                    modifier = Modifier.offset(x = 16.dp, y = 16.dp),
                    expanded = voiceBatchMenuExpanded,
                    onExpandedChange = { voiceBatchMenuExpanded = it },
                    items = listOf(
                        FabMenuItem(
                            icon = Icons.Default.SelectAll,
                            label = stringResource(R.string.select_all),
                            action = { onIntent(CloudTtsIntent.ToggleSelectAllVoices) },
                        ),
                        FabMenuItem(
                            icon = Icons.Default.PlaylistAdd,
                            label = stringResource(
                                R.string.cloud_tts_add_selected_to_pool, selectedCount,
                            ),
                            action = { onIntent(CloudTtsIntent.RequestAddToPool(emptyList())) },
                        ),
                        FabMenuItem(
                            icon = Icons.Default.Delete,
                            label = stringResource(
                                R.string.cloud_tts_delete_selected_count, selectedCount,
                            ),
                            action = { onIntent(CloudTtsIntent.RequestDeleteSelectedVoices) },
                        ),
                        FabMenuItem(
                            icon = Icons.Default.Close,
                            label = stringResource(R.string.cancel),
                            action = { onIntent(CloudTtsIntent.ToggleVoiceBatchMode) },
                        ),
                    ),
                )
            } else {
                AppFloatingActionButton(
                    onClick = {
                        if (state.selectedTab == CloudTtsTab.Engines) showAddEngineSheet = true
                        else onIntent(CloudTtsIntent.AddVoice)
                    },
                    icon = if (state.selectedTab == CloudTtsTab.Engines) Icons.Default.Add
                        else Icons.Default.RecordVoiceOver,
                    tooltipText = stringResource(
                        if (state.selectedTab == CloudTtsTab.Engines) R.string.cloud_tts_add_engine
                        else R.string.cloud_tts_add_voice
                    ),
                )
            }
        },
    ) { padding ->
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = adaptiveContentPadding(
                    top = padding.calculateTopPadding() + 8.dp,
                    bottom = padding.calculateBottomPadding() + 96.dp,
                ),
            ) {
                if (page == CloudTtsTab.Voices.ordinal) {
                if (state.voices.isEmpty() && !state.loading) {
                    item { AppText(stringResource(R.string.cloud_tts_no_saved_voices), Modifier.padding(24.dp)) }
                }
                items(state.voices, key = { "voice:${it.id}" }) { voice ->
                    TinyClickableSettingItem(
                        title = voice.title,
                        description = voice.summary,
                        trailingContent = {
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                if (state.voiceBatchMode) {
                                    if (voice.deletable) {
                                        MediumTonalButton(
                                            onClick = {
                                                onIntent(CloudTtsIntent.ToggleVoiceSelection(voice.id))
                                            },
                                            selected = voice.id in state.selectedVoiceIds,
                                            icon = Icons.Default.Check,
                                            contentDescription =
                                                stringResource(R.string.cloud_tts_batch_mode),
                                        )
                                    }
                                } else {
                                    MediumTonalButton(
                                        onClick = { onIntent(CloudTtsIntent.PreviewVoice(voice.id)) },
                                        onLongClick = { previewTextVoice = voice },
                                        icon = Icons.Default.PlayArrow,
                                        contentDescription =
                                            stringResource(R.string.cloud_tts_preview_a11y),
                                    )
                                    if (voice.deletable) {
                                        MediumTonalButton(
                                            onClick = {
                                                onIntent(CloudTtsIntent.RequestAddToPool(listOf(voice.id)))
                                            },
                                            icon = Icons.Default.PlaylistAdd,
                                            contentDescription =
                                                stringResource(R.string.cloud_tts_add_to_pool),
                                        )
                                        MediumTonalButton(
                                            onClick = {
                                                onIntent(CloudTtsIntent.RequestDeleteVoice(voice.id))
                                            },
                                            icon = Icons.Default.Delete,
                                            contentDescription = stringResource(R.string.delete),
                                        )
                                    }
                                }
                            }
                        },
                        onClick = {
                            when {
                                state.voiceBatchMode && voice.deletable ->
                                    onIntent(CloudTtsIntent.ToggleVoiceSelection(voice.id))

                                !state.voiceBatchMode && voice.editable ->
                                    onIntent(CloudTtsIntent.EditVoice(voice.id))
                            }
                        },
                    )
                }
                if (state.excludedVoiceCount > 0) {
                    item {
                        TinyClickableSettingItem(
                            title = stringResource(
                                R.string.cloud_tts_restore_excluded_voices,
                                state.excludedVoiceCount,
                            ),
                            onClick = { onIntent(CloudTtsIntent.RestoreExcludedVoices) },
                        )
                    }
                }
            } else {
                    item { EngineSectionTitle(R.string.cloud_tts_cloud_engines) }
                items(state.engines, key = { "engine:${it.id}" }) { engine ->
                    TinyClickableSettingItem(
                        title = engine.title,
                        description = listOf(
                            engine.summary,
                            stringResource(R.string.read_aloud_current_default_summary).takeIf { engine.selected },
                        ).filterNotNull().filter(String::isNotBlank).joinToString(" | "),
                        trailingContent = {
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                MediumTonalButton(
                                    onClick = { onIntent(CloudTtsIntent.EditEngine(engine.id)) },
                                    icon = Icons.Default.Edit,
                                    contentDescription = stringResource(R.string.edit),
                                )
                                MediumTonalButton(
                                    onClick = { onIntent(CloudTtsIntent.DeleteEngine(engine.id)) },
                                    icon = Icons.Default.Delete,
                                    contentDescription = stringResource(R.string.delete),
                                )
                            }
                        },
                        onClick = {
                            onIntent(
                                CloudTtsIntent.SetDefaultEngine(
                                    ReadAloudVoice.ENGINE_CLOUD,
                                    engine.id
                                )
                            )
                        },
                    )
                }
                    item { EngineSectionTitle(R.string.cloud_tts_http_engines) }
                    items(state.httpEngines, key = { "http:${it.engineId}" }) { engine ->
                        TinyClickableSettingItem(
                            title = engine.title,
                            description = listOf(
                                engine.summary,
                                stringResource(R.string.read_aloud_current_default_summary).takeIf { engine.selected },
                            ).filterNotNull().filter(String::isNotBlank).joinToString(" | "),
                            onClick = {
                                onIntent(
                                    CloudTtsIntent.SetDefaultEngine(
                                        engine.engineType,
                                        engine.engineId
                                    )
                                )
                            },
                            onLongClick = engine.loginUrl.takeIf(String::isNotBlank)?.let {
                                { onIntent(CloudTtsIntent.OpenHttpTtsLogin(engine.engineId)) }
                            },
                            trailingContent = {
                                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    MediumTonalButton(
                                        onClick = { onIntent(CloudTtsIntent.EditHttpTts(engine.engineId)) },
                                        icon = Icons.Default.Edit,
                                        contentDescription = stringResource(R.string.edit),
                                    )
                                    MediumTonalButton(
                                        onClick = { onIntent(CloudTtsIntent.DeleteHttpTts(engine.engineId)) },
                                        icon = Icons.Default.Delete,
                                        contentDescription = stringResource(R.string.delete),
                                    )
                                }
                        },
                    )
                }
                    item { EngineSectionTitle(R.string.cloud_tts_system_engines) }
                    items(state.systemEngines, key = { "system:${it.engineId}" }) { engine ->
                    TinyClickableSettingItem(
                        title = engine.title,
                        description = listOf(
                            engine.summary,
                            stringResource(R.string.read_aloud_current_default_summary).takeIf { engine.selected },
                        ).filterNotNull().filter(String::isNotBlank).joinToString(" | "),
                        onClick = {
                            onIntent(
                                CloudTtsIntent.SetDefaultEngine(
                                    engine.engineType,
                                    engine.engineId
                                )
                            )
                        },
                    )
                }
            }
            }
        }
    }
    OptionSheet(
        show = showAddEngineSheet,
        onDismissRequest = { showAddEngineSheet = false },
        title = stringResource(R.string.speak_engine),
    ) {
        OptionCard(
            icon = Icons.Default.Cloud,
            text = stringResource(R.string.cloud_tts_add_engine),
            onClick = {
                showAddEngineSheet = false
                onIntent(CloudTtsIntent.AddEngine)
            },
        )
        OptionCard(
            icon = Icons.Default.RecordVoiceOver,
            text = stringResource(R.string.cloud_tts_add_http_engine),
            onClick = {
                showAddEngineSheet = false
                onIntent(CloudTtsIntent.EditHttpTts())
            },
        )
    }
    CloudTtsEngineEditorSheet(state, state.engineEditor, onIntent)
    VoiceEnginePickerSheet(state.showVoiceEnginePicker, state, onIntent)
    TtsVoicePresetEditorSheet(state, state.voiceEditor, onIntent)
    HttpTtsEditorSheet(state.httpTtsEditor, onIntent)
    FilePickerSheet(
        show = showHttpTtsImportSheet,
        onDismissRequest = { showHttpTtsImportSheet = false },
        title = stringResource(R.string.import_tts),
        onSelectSysFile = {
            showHttpTtsImportSheet = false; onIntent(CloudTtsIntent.ImportHttpTtsFile)
        },
        onManualInput = { showHttpTtsImportSheet = false; showHttpTtsUrlInput = true },
        allowExtensions = arrayOf("json", "txt"),
    )
    SourceInputDialog(
        show = showHttpTtsUrlInput,
        title = stringResource(R.string.import_on_line),
        onDismissRequest = { showHttpTtsUrlInput = false },
        onConfirm = {
            showHttpTtsUrlInput = false; onIntent(CloudTtsIntent.ImportHttpTtsSource(it))
        },
    )
    BatchImportDialog(
        title = stringResource(R.string.import_tts),
        importState = state.httpTtsImportState,
        onDismissRequest = { onIntent(CloudTtsIntent.CancelHttpTtsImport) },
        onToggleItem = { onIntent(CloudTtsIntent.ToggleHttpTtsImportSelection(it)) },
        onToggleAll = { onIntent(CloudTtsIntent.ToggleHttpTtsImportAll(it)) },
        onUpdateItem = { index, value ->
            onIntent(
                CloudTtsIntent.UpdateHttpTtsImportItem(
                    index,
                    value
                )
            )
        },
        onConfirm = { onIntent(CloudTtsIntent.SaveImportedHttpTts) },
        itemTitle = { it.name },
        itemSubtitle = { it.url },
    )
    val deleteVoice = state.activeDialog as? CloudTtsDialog.DeleteVoice
    AppAlertDialog(
        show = deleteVoice != null,
        onDismissRequest = { onIntent(CloudTtsIntent.DismissError) },
        title = stringResource(R.string.delete),
        text = deleteVoice?.let {
            stringResource(
                R.string.cloud_tts_delete_voice_message,
                it.title
            )
        },
        confirmText = stringResource(R.string.delete),
        onConfirm = { onIntent(CloudTtsIntent.ConfirmDeleteVoice) },
        dismissText = stringResource(R.string.cancel),
        onDismiss = { onIntent(CloudTtsIntent.DismissError) },
    )
    val deleteVoices = state.activeDialog as? CloudTtsDialog.DeleteVoices
    AppAlertDialog(
        show = deleteVoices != null,
        onDismissRequest = { onIntent(CloudTtsIntent.DismissError) },
        title = stringResource(R.string.delete),
        text = deleteVoices?.let {
            stringResource(R.string.cloud_tts_delete_voices_message, it.count)
        },
        confirmText = stringResource(R.string.delete),
        onConfirm = { onIntent(CloudTtsIntent.ConfirmDeleteSelectedVoices) },
        dismissText = stringResource(R.string.cancel),
        onDismiss = { onIntent(CloudTtsIntent.DismissError) },
    )
    // 弹层一律「常驻组合 + data」：miuix 的窗口靠 show驱动退场动画，条件组合会直接丢动画
    AppModalBottomSheet(
        data = state.poolPicker,
        onDismissRequest = { onIntent(CloudTtsIntent.DismissPoolPicker) },
        title = stringResource(
            R.string.cloud_tts_add_selected_to_pool,
            state.poolPicker?.voiceIds?.size ?: 0,
        ),
    ) { picker ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (picker.voiceLabel.isNotBlank()) {
                    AppText(
                        text = picker.voiceLabel,
                        style = LegadoTheme.typography.bodyMedium,
                        color = LegadoTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (picker.pools.isEmpty()) {
                    AppText(
                        text = stringResource(R.string.cloud_tts_no_pools),
                        style = LegadoTheme.typography.bodyMedium,
                        color = LegadoTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 480.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(picker.pools, key = { "pool:${it.id}" }) { pool ->
                            TinyClickableSettingItem(
                                title = pool.name,
                                description = listOf(
                                    pool.groupName,
                                    stringResource(
                                        R.string.cloud_tts_pool_member_count,
                                        pool.memberCount,
                                    ),
                                ).filter(String::isNotBlank).joinToString(" · "),
                                onClick = { onIntent(CloudTtsIntent.ConfirmAddToPool(pool.id)) },
                            )
                        }
                    }
                }
            }
    }
    val defaultScope = state.activeDialog as? CloudTtsDialog.DefaultEngineScope
    AppAlertDialog(
        show = defaultScope != null,
        onDismissRequest = { onIntent(CloudTtsIntent.DismissError) },
        title = defaultScope?.title ?: stringResource(R.string.read_aloud_default_engine),
        text = stringResource(R.string.speak_engine_apply_scope),
        confirmText = stringResource(R.string.general),
        onConfirm = { onIntent(CloudTtsIntent.ApplyDefaultEngineGlobally) },
        dismissText = stringResource(R.string.book),
        onDismiss = { onIntent(CloudTtsIntent.ApplyDefaultEngineForBook) },
    )
    AppModalBottomSheet(
        data = state.activeDialog as? CloudTtsDialog.Error,
        onDismissRequest = { onIntent(CloudTtsIntent.DismissError) },
        title = stringResource(R.string.cloud_tts_error),
        startSheetAction = SheetAction(
            onClick = { onIntent(CloudTtsIntent.DismissError) },
            icon = Icons.Default.Close,
            contentDescription = stringResource(R.string.close),
        ),
        endSheetAction = SheetAction(
            onClick = { onIntent(CloudTtsIntent.CopyError) },
            icon = Icons.Default.ContentCopy,
            contentDescription = stringResource(R.string.cloud_tts_copy_error),
        ),
    ) { error ->
        AppText(
            text = error.message,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
}

@Composable
private fun EngineSectionTitle(titleRes: Int) {
    AppText(
        text = stringResource(titleRes),
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
        style = LegadoTheme.typography.labelMediumEmphasized
    )
}

@Composable
private fun HttpTtsEditorSheet(
    value: HttpTTS?,
    onIntent: (CloudTtsIntent) -> Unit,
) {
    var cachedSource by remember { mutableStateOf(value) }
    if (value != null) cachedSource = value
    val source = cachedSource ?: return
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember(source) { mutableStateOf(source.name) }
    var url by remember(source) { mutableStateOf(source.url) }
    var contentType by remember(source) { mutableStateOf(source.contentType.orEmpty()) }
    var concurrentRate by remember(source) { mutableStateOf(source.concurrentRate ?: "0") }
    var header by remember(source) { mutableStateOf(source.header.orEmpty()) }
    var loginUrl by remember(source) { mutableStateOf(source.loginUrl.orEmpty()) }
    var loginUi by remember(source) { mutableStateOf(source.loginUi.orEmpty()) }
    var loginCheckJs by remember(source) { mutableStateOf(source.loginCheckJs.orEmpty()) }
    var jsLib by remember(source) { mutableStateOf(source.jsLib.orEmpty()) }
    var speed by remember(source) { mutableFloatStateOf((source.speed ?: 5).toFloat()) }

    fun current() = source.copy(
        name = name,
        url = url,
        contentType = contentType.ifBlank { null },
        concurrentRate = concurrentRate,
        header = header.ifBlank { null },
        loginUrl = loginUrl.ifBlank { null },
        loginUi = loginUi.ifBlank { null },
        loginCheckJs = loginCheckJs.ifBlank { null },
        jsLib = jsLib.ifBlank { null },
        speed = speed.toInt(),
    )

    AppModalBottomSheet(
        show = value != null,
        onDismissRequest = { onIntent(CloudTtsIntent.DismissHttpTtsEditor) },
        title = stringResource(R.string.speak_engine),
        startSheetAction = SheetAction(
            icon = Icons.Default.MoreVert,
            contentDescription = stringResource(R.string.more_menu),
            menu = persistentListOf(
                SheetMenuAction(
                    id = "copy_text",
                    label = stringResource(R.string.copy_text),
                    onClick = {
                        scope.launch {
                            clipboard.setClipEntry(
                                ClipEntry(
                                    ClipData.newPlainText(
                                        "httpTTS",
                                        GSON.toJson(current())
                                    )
                                )
                            )
                        }
                    },
                ),
                SheetMenuAction(
                    id = "paste_source",
                    label = stringResource(R.string.paste_source),
                    onClick = {
                        scope.launch {
                            val text = clipboard.getClipEntry()?.clipData
                                ?.getItemAt(0)?.coerceToText(context)?.toString()
                                ?: return@launch
                            HttpTTS.fromJson(text).getOrNull()?.let { imported ->
                                name = imported.name; url = imported.url
                                contentType = imported.contentType.orEmpty()
                                concurrentRate = imported.concurrentRate ?: "0"
                                header = imported.header.orEmpty(); loginUrl =
                                imported.loginUrl.orEmpty()
                                loginUi = imported.loginUi.orEmpty(); loginCheckJs =
                                imported.loginCheckJs.orEmpty()
                                jsLib = imported.jsLib.orEmpty()
                                speed = (imported.speed ?: 5).toFloat()
                            }
                        }
                    },
                ),
            ),
        ),
        endSheetAction = SheetAction(
            onClick = { onIntent(CloudTtsIntent.SaveHttpTts(current())) },
            icon = Icons.Default.Save,
            contentDescription = stringResource(R.string.save),
        ),
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                AppTextField(
                    name,
                    { name = it },
                    label = stringResource(R.string.name),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            item {
                AppTextField(
                    url,
                    { url = it },
                    label = "URL",
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            item {
                TinySliderSettingItem(
                    title = stringResource(R.string.read_aloud_speed),
                    description = stringResource(R.string.tts_source_speed_summary),
                    value = speed,
                    valueRange = 0f..80f,
                    steps = 79,
                    onValueChange = { speed = it },
                )
            }
            item {
                AppTextField(
                    contentType,
                    { contentType = it },
                    label = "Content-Type",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            item {
                AppTextField(
                    concurrentRate,
                    { concurrentRate = it },
                    label = stringResource(R.string.concurrent_rate),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            item {
                AppTextField(
                    header,
                    { header = it },
                    label = stringResource(R.string.source_http_header),
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            item {
                AppTextField(
                    loginUrl,
                    { loginUrl = it },
                    label = stringResource(R.string.login_url),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            item {
                AppTextField(
                    loginUi,
                    { loginUi = it },
                    label = stringResource(R.string.login_ui),
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            item {
                AppTextField(
                    loginCheckJs,
                    { loginCheckJs = it },
                    label = stringResource(R.string.login_check_js),
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            item {
                AppTextField(
                    jsLib,
                    { jsLib = it },
                    label = "jsLib",
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun CloudTtsEngineEditorSheet(
    state: CloudTtsUiState,
    editor: CloudTtsEngineEditorUi?,
    onIntent: (CloudTtsIntent) -> Unit,
) {
    AppModalBottomSheet(
        data = editor,
        onDismissRequest = { onIntent(CloudTtsIntent.DismissEngineEditor) },
        title = stringResource(
            if (editor?.editingEngineId == null) R.string.cloud_tts_add_engine
            else R.string.cloud_tts_edit_engine
        ),
        startSheetAction = SheetAction(
            onClick = { onIntent(CloudTtsIntent.DismissEngineEditor) },
            icon = Icons.Default.Close,
            contentDescription = stringResource(R.string.cancel),
        ),
        endSheetAction = SheetAction(
            onClick = { onIntent(CloudTtsIntent.Save) },
            icon = Icons.Default.Check,
            enabled = !state.savingEngine,
            contentDescription = stringResource(R.string.save),
        ),
    ) { currentEditor ->
        CloudTtsEngineEditorContent(state, currentEditor, onIntent)
    }
}

@Composable
private fun CloudTtsEngineEditorContent(
    state: CloudTtsUiState,
    editor: CloudTtsEngineEditorUi,
    onIntent: (CloudTtsIntent) -> Unit,
) {
    var customRegion by remember(editor.provider, editor.editingEngineId) {
        val options = CloudTtsProviderType.entries.firstOrNull {
            it.storageValue == editor.provider
        }?.profile?.regionOptions.orEmpty()
        mutableStateOf(editor.region.isNotBlank() && editor.region !in options)
    }
    fun update(value: CloudTtsEngineEditorUi) = onIntent(CloudTtsIntent.UpdateEngineEditor(value))
    val provider = CloudTtsProviderType.entries.firstOrNull { it.storageValue == editor.provider }
        ?: CloudTtsProviderType.Mimo
    val profile = provider.profile
    LazyColumn {
        item {
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val providerChoices = remember {
                    CloudTtsProviderType.entries
                        .map { AppChoiceOption(it.storageValue, it.profile.displayName) }
                        .toImmutableList()
                }
                AppChoiceDropdown(
                    options = providerChoices,
                    selectedId = editor.provider,
                    onSelect = { providerValue ->
                        CloudTtsProviderType.entries
                            .firstOrNull { it.storageValue == providerValue }
                            ?.let { option ->
                                update(
                                    editor.copy(
                                        provider = option.storageValue,
                                        name = if (editor.name.isBlank() ||
                                            editor.name == profile.displayName
                                        ) {
                                            option.profile.displayName
                                        } else {
                                            editor.name
                                        },
                                        model = option.profile.defaultModel,
                                        region = option.profile.regionOptions.firstOrNull()
                                            .orEmpty(),
                                        customVoicesText = if ((option == CloudTtsProviderType.BreezeTts ||
                                            option == CloudTtsProviderType.FishAudio) &&
                                            editor.customVoicesText.isBlank()
                                        ) {
                                            BreezeCloudTtsOptions.formatCustomVoicesText(editor.optionsJson)
                                        } else {
                                            editor.customVoicesText
                                        },
                                    )
                                )
                            }
                    },
                    title = profile.displayName,
                    modifier = Modifier.fillMaxWidth(),
                    compact = true,
                    triggerShape = IconButtonDefaults.extraSmallRoundShape,
                ) {
                    MediumTonalButton(
                        onClick = null,
                        text = profile.displayName,
                        modifier = this.modifier.fillMaxWidth(),
                    )
                }
                Field(
                    editor.name,
                    { update(editor.copy(name = it)) },
                    stringResource(R.string.cloud_tts_engine_name)
                )
                Field(
                    editor.baseUrl,
                    { update(editor.copy(baseUrl = it)) },
                    stringResource(R.string.cloud_tts_custom_base_url)
                )
                Field(editor.apiKey, { update(editor.copy(apiKey = it)) }, profile.apiKeyLabel)
                if (provider == CloudTtsProviderType.AwsPolly) {
                    Field(
                        editor.secretKey,
                        { update(editor.copy(secretKey = it)) },
                        "Secret Access Key"
                    )
                }
                if (profile.regionOptions.isNotEmpty()) {
                    val regionTitle = stringResource(
                        R.string.cloud_tts_region_value,
                        editor.region.ifBlank { stringResource(R.string.cloud_tts_please_select) })
                    // 区域是「预设单选 + 自定义命令」的混合菜单，不是纯单选，
                    // 因此走 `AppActionMenu`（能同时承载 checked 项与命令项）。
                    AppActionMenu(
                        groups = persistentListOf(
                            AppActionGroup(
                                id = "cloud_tts_region",
                                actions = buildList {
                                    profile.regionOptions.forEach { region ->
                                        add(
                                            AppAction(
                                                id = "region_$region",
                                                label = region,
                                                checked = editor.region == region,
                                            )
                                        )
                                    }
                                    add(
                                        AppAction(
                                            id = "custom_region",
                                            label = stringResource(
                                                R.string.cloud_tts_custom_region_action
                                            ),
                                        )
                                    )
                                }.toImmutableList(),
                            ),
                        ),
                        onAction = { id ->
                            if (id == "custom_region") {
                                customRegion = true
                                update(editor.copy(region = ""))
                            } else {
                                customRegion = false
                                update(editor.copy(region = id.removePrefix("region_")))
                            }
                        },
                        anchor = AppMenuAnchor.Row,
                        title = regionTitle,
                    ) {
                        MediumTonalButton(
                            onClick = null,
                            text = regionTitle,
                            modifier = this.modifier.fillMaxWidth(),
                        )
                    }
                    if (customRegion) {
                        Field(
                            editor.region,
                            { update(editor.copy(region = it)) },
                            stringResource(R.string.cloud_tts_custom_region)
                        )
                    }
                }
                if (provider == CloudTtsProviderType.Volcengine) {
                    Field(editor.appId, { update(editor.copy(appId = it)) }, "App ID")
                }
                if (profile.modelOptions.isNotEmpty()) {
                    val modelTitle = stringResource(
                        R.string.cloud_tts_model_value,
                        editor.model.ifBlank { profile.defaultModel.ifBlank { "neural" } })
                    val modelChoices = profile.modelOptions
                        .map { model ->
                            AppChoiceOption(
                                model,
                                if (provider == CloudTtsProviderType.FishAudio && model == "s2.1-pro") {
                                    stringResource(R.string.cloud_tts_fish_paid_model, model)
                                } else model,
                            )
                        }
                        .toImmutableList()
                    AppChoiceDropdown(
                        options = modelChoices,
                        selectedId = editor.model,
                        onSelect = { model -> update(editor.copy(model = model)) },
                        title = modelTitle,
                        modifier = Modifier.fillMaxWidth(),
                        compact = true,
                        triggerShape = IconButtonDefaults.extraSmallRoundShape,
                        ) {
                        MediumTonalButton(
                            onClick = null,
                            text = modelTitle,
                            modifier = this.modifier.fillMaxWidth(),
                        )
                    }
                    if (provider == CloudTtsProviderType.FishAudio && editor.model == "s2.1-pro-free") {
                        AppText(
                            text = stringResource(R.string.cloud_tts_fish_retired_model_warning),
                            modifier = Modifier.padding(horizontal = 12.dp),
                        )
                    }
                } else if (profile.modelInputEnabled) {
                    Field(editor.model, { update(editor.copy(model = it)) }, profile.modelLabel)
                }
                Field(
                    editor.maxConcurrency,
                    { update(editor.copy(maxConcurrency = it.filter(Char::isDigit).take(2))) },
                    stringResource(R.string.cloud_tts_max_concurrency),
                )
                if (provider == CloudTtsProviderType.BreezeTts) {
                    AppTextField(
                        value = editor.customVoicesText,
                        onValueChange = { update(editor.copy(customVoicesText = it)) },
                        label = stringResource(R.string.cloud_tts_breeze_custom_voices),
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    AppText(
                        text = stringResource(R.string.cloud_tts_breeze_custom_voices_hint),
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                    Field(
                        editor.optionsJson,
                        { update(editor.copy(optionsJson = it)) },
                        stringResource(R.string.cloud_tts_breeze_options_json)
                    )
                }
                if (provider == CloudTtsProviderType.FishAudio) {
                    AppTextField(
                        value = editor.customVoicesText,
                        onValueChange = { update(editor.copy(customVoicesText = it)) },
                        label = stringResource(R.string.cloud_tts_fish_custom_voices),
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    AppText(
                        text = stringResource(R.string.cloud_tts_fish_custom_voices_hint),
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                    Field(
                        editor.optionsJson,
                        { update(editor.copy(optionsJson = it)) },
                        stringResource(R.string.cloud_tts_fish_options_json)
                    )
                }
                if (provider == CloudTtsProviderType.Volcengine) {
                    Field(
                        editor.optionsJson,
                        { update(editor.copy(optionsJson = it)) },
                        stringResource(R.string.cloud_tts_options_json)
                    )
                }
                MediumTonalButton(
                    onClick = { onIntent(CloudTtsIntent.TestEngine) },
                    enabled = !state.testing,
                    modifier = Modifier.fillMaxWidth(),
                    text = stringResource(if (state.testing) R.string.cloud_tts_testing else R.string.cloud_tts_connection_test),
                )
            }
        }
    }
}

@Composable
private fun TtsVoicePresetEditorSheet(
    state: CloudTtsUiState,
    editor: TtsVoicePresetEditorUi?,
    onIntent: (CloudTtsIntent) -> Unit,
) {
    AppModalBottomSheet(
        data = editor,
        onDismissRequest = { onIntent(CloudTtsIntent.DismissVoiceEditor) },
        title = stringResource(
            if (editor?.editingVoiceId == null) R.string.cloud_tts_add_voice
            else R.string.cloud_tts_edit_voice
        ),
        startSheetAction = SheetAction(
            onClick = { onIntent(CloudTtsIntent.DismissVoiceEditor) },
            icon = Icons.Default.Close,
            contentDescription = stringResource(R.string.cancel),
        ),
        endSheetAction = SheetAction(
            onClick = { onIntent(CloudTtsIntent.Save) },
            icon = Icons.Default.Check,
            enabled = !state.savingVoice && (
                editor?.voiceId?.isNotBlank() == true ||
                    editor?.selectedVoiceIds?.isNotEmpty() == true
            ),
            contentDescription = stringResource(R.string.save),
        ),
    ) { currentEditor ->
        TtsVoicePresetEditorContent(state, currentEditor, onIntent)
    }
}

@Composable
private fun TtsVoicePresetEditorContent(
    state: CloudTtsUiState,
    editor: TtsVoicePresetEditorUi,
    onIntent: (CloudTtsIntent) -> Unit,
) {
    var voiceQuery by remember(editor.engineType, editor.engineId) { mutableStateOf("") }
    var manualVoiceIdVisible by remember(editor.engineId) { mutableStateOf(false) }
    val selectedVoice = state.discoveredVoices.firstOrNull { it.id == editor.voiceId }
    val selectedEngine = state.availableEngines.firstOrNull {
        it.engineType == editor.engineType && it.engineId == editor.engineId
    }
    val remoteSearchMatches = state.remoteSearchQuery == voiceQuery.trim() && voiceQuery.isNotBlank()
    val filteredVoices = if (remoteSearchMatches) state.discoveredVoices else {
        state.discoveredVoices.filter { voice ->
            voiceQuery.isBlank() || voice.label.contains(voiceQuery, ignoreCase = true) ||
                voice.id.contains(voiceQuery, ignoreCase = true)
        }
    }
    fun update(value: TtsVoicePresetEditorUi) = onIntent(CloudTtsIntent.UpdateVoiceEditor(value))

    LazyColumn(
            Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (editor.engineId.isNotBlank()) {
                item {
                    EngineSectionTitle(R.string.cloud_tts_step_voice)
                    if (editor.editingVoiceId == null &&
                        (state.discoveredVoices.isNotEmpty() || selectedEngine?.remoteCatalog == true)
                    ) {
                        SearchBar(
                            query = voiceQuery,
                            onQueryChange = { voiceQuery = it },
                            placeholder = stringResource(R.string.cloud_tts_search_voice),
                            autoFocus = false,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                        )
                        if (selectedEngine?.remoteCatalog == true && voiceQuery.isNotBlank()) {
                            MediumTonalButton(
                                onClick = { onIntent(CloudTtsIntent.SearchVoices(voiceQuery)) },
                                enabled = !state.discovering,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                text = stringResource(
                                    R.string.cloud_tts_search_remote_voices,
                                    voiceQuery.trim(),
                                ),
                            )
                        }
                    }
                    if (state.discovering) {
                        AppText(stringResource(R.string.cloud_tts_loading_voices), Modifier.padding(24.dp, 12.dp))
                    } else if (editor.editingVoiceId == null && filteredVoices.isEmpty()) {
                        AppText(stringResource(R.string.cloud_tts_no_matching_voice), Modifier.padding(24.dp, 12.dp))
                    }
                }
                if (editor.editingVoiceId == null) {
                    // 同一引擎可以有多个同名音色（小米引擎的 Voice.name 就只有「zh」这种），
                    // 只用 id 当 key 会让 LazyColumn 直接崩溃
                    items(filteredVoices, key = { "${it.id}|${it.locale}" }) { voice ->
                        val titleText = voice.label.substringBefore(" · ")
                        val isBatchSelected = voice.id in editor.selectedVoiceIds
                        TinyClickableSettingItem(
                            title = titleText,
                            description = buildString {
                                voice.label.substringAfter(" · ", "").takeIf(String::isNotBlank)?.let(::append)
                                if (isNotEmpty()) append(" | ")
                                append(voice.id)
                                if (voice.id == editor.voiceId || isBatchSelected) {
                                    append(" | ")
                                    append(stringResource(R.string.cloud_tts_selected))
                                }
                            },
                            trailingContent = if (editor.engineType == ReadAloudVoice.ENGINE_CLOUD) {
                                {
                                    MediumTonalButton(
                                        onClick = {
                                            onIntent(CloudTtsIntent.ToggleDiscoveredVoiceSelection(voice.id))
                                        },
                                        modifier = Modifier.semantics { selected = isBatchSelected },
                                        selected = isBatchSelected,
                                        icon = Icons.Default.Check,
                                        contentDescription = stringResource(
                                            R.string.cloud_tts_batch_select_voice_a11y,
                                            titleText,
                                        ),
                                    )
                                }
                            } else null,
                            onClick = { onIntent(CloudTtsIntent.SelectVoice(voice.id)) },
                        )
                    }
                } else {
                    item {
                        TinyClickableSettingItem(
                            title = editor.voiceName.ifBlank { editor.voiceId },
                            description = "${editor.voiceId} | ${stringResource(R.string.cloud_tts_current_voice)}",
                            onClick = {},
                        )
                    }
                }
                item {
                    if (selectedEngine?.remoteCatalog == true) {
                        MediumTonalButton(
                            onClick = { onIntent(CloudTtsIntent.DiscoverVoices) },
                            enabled = !state.discovering,
                            modifier = Modifier.padding(horizontal = 12.dp),
                            text = stringResource(R.string.cloud_tts_refresh_catalog),
                        )
                    }
                    if (editor.editingVoiceId == null && editor.engineType == ReadAloudVoice.ENGINE_CLOUD) {
                        MediumTonalButton(
                            onClick = { manualVoiceIdVisible = !manualVoiceIdVisible },
                            modifier = Modifier.padding(horizontal = 12.dp),
                            text = stringResource(if (manualVoiceIdVisible) R.string.cloud_tts_hide_manual_voice else R.string.cloud_tts_manual_voice_action),
                        )
                    }
                    if (manualVoiceIdVisible && editor.editingVoiceId == null &&
                        editor.engineType == ReadAloudVoice.ENGINE_CLOUD) {
                        AppTextField(
                            value = editor.voiceId,
                            onValueChange = { update(editor.copy(voiceId = it)) },
                            label = stringResource(R.string.cloud_tts_native_voice_id),
                            singleLine = !editor.supportsMultiVoiceInput,
                            minLines = if (editor.supportsMultiVoiceInput) 2 else 1,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        AppText(
                            if (editor.supportsMultiVoiceInput) {
                                "${stringResource(R.string.cloud_tts_manual_voice_hint)}\n${stringResource(R.string.cloud_tts_manual_multi_voice_hint)}"
                            } else {
                                stringResource(R.string.cloud_tts_manual_voice_hint)
                            },
                            Modifier.padding(horizontal = 24.dp),
                        )
                    }
                    if (editor.selectedVoiceIds.size > 1) {
                        AppText(
                            stringResource(
                                R.string.cloud_tts_batch_selected_hint,
                                editor.selectedVoiceIds.size,
                            ),
                            Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                        )
                    }
                    EngineSectionTitle(R.string.cloud_tts_step_preset)
                    Field(editor.voiceName, { update(editor.copy(voiceName = it)) }, stringResource(R.string.cloud_tts_preset_name))
                    if (editor.engineType == ReadAloudVoice.ENGINE_CLOUD) {
                        if (!selectedVoice?.styles.isNullOrEmpty()) {
                            val defaultLabel = stringResource(R.string.cloud_tts_default)
                            val styleTitle = stringResource(
                                R.string.cloud_tts_style_value,
                                editor.style.ifBlank { defaultLabel },
                            )
                            val styleChoices = remember(selectedVoice, defaultLabel) {
                                buildList {
                                    add(AppChoiceOption("", defaultLabel))
                                    selectedVoice?.styles.orEmpty().forEach {
                                        add(AppChoiceOption(it, it))
                                    }
                                }.toImmutableList()
                            }
                            AppChoiceDropdown(
                                options = styleChoices,
                                selectedId = editor.style,
                                onSelect = { style -> update(editor.copy(style = style)) },
                                title = styleTitle,
                                modifier = Modifier.fillMaxWidth(),
                                compact = true,
                                triggerShape = IconButtonDefaults.extraSmallRoundShape,
                            ) {
                                MediumTonalButton(
                                    onClick = null,
                                    text = styleTitle,
                                    modifier = this.modifier.fillMaxWidth(),
                                )
                            }
                        }
                        if (!selectedVoice?.roles.isNullOrEmpty()) {
                            val defaultLabel = stringResource(R.string.cloud_tts_default)
                            val roleTitle = stringResource(
                                R.string.cloud_tts_role_value,
                                editor.role.ifBlank { defaultLabel },
                            )
                            val roleChoices = remember(selectedVoice, defaultLabel) {
                                buildList {
                                    add(AppChoiceOption("", defaultLabel))
                                    selectedVoice?.roles.orEmpty().forEach {
                                        add(AppChoiceOption(it, it))
                                    }
                                }.toImmutableList()
                            }
                            AppChoiceDropdown(
                                options = roleChoices,
                                selectedId = editor.role,
                                onSelect = { role -> update(editor.copy(role = role)) },
                                title = roleTitle,
                                modifier = Modifier.fillMaxWidth(),
                                compact = true,
                                triggerShape = IconButtonDefaults.extraSmallRoundShape,
                            ) {
                                MediumTonalButton(
                                    onClick = null,
                                    text = roleTitle,
                                    modifier = this.modifier.fillMaxWidth(),
                                )
                            }
                        }
                        if (editor.supportsInstructions) {
                            Field(editor.instructions, { update(editor.copy(instructions = it)) }, stringResource(R.string.cloud_tts_instructions))
                        }
                        TinySwitchSettingItem(
                            title = stringResource(R.string.cloud_tts_automatic_emotion),
                            description = stringResource(R.string.cloud_tts_automatic_emotion_summary),
                            checked = editor.automaticEmotion,
                            onCheckedChange = { update(editor.copy(automaticEmotion = it)) },
                        )
                        TinySwitchSettingItem(
                            title = stringResource(R.string.cloud_tts_character_personality),
                            description = stringResource(R.string.cloud_tts_character_personality_summary),
                            checked = editor.characterPersonality,
                            onCheckedChange = { update(editor.copy(characterPersonality = it)) },
                        )
                        TinySwitchSettingItem(
                            title = stringResource(R.string.cloud_tts_thought_performance),
                            description = stringResource(R.string.cloud_tts_thought_performance_summary),
                            checked = editor.thoughtPerformance,
                            onCheckedChange = { update(editor.copy(thoughtPerformance = it)) },
                        )
                        if (editor.supportsSpeed) {
                            Field(editor.speed, { update(editor.copy(speed = it)) }, stringResource(R.string.cloud_tts_speed))
                        }
                        if (editor.supportsPitch) {
                            Field(editor.pitch, { update(editor.copy(pitch = it)) }, stringResource(R.string.cloud_tts_pitch))
                        }
                        if (editor.supportsVolume) {
                            Field(editor.volume, { update(editor.copy(volume = it)) }, stringResource(R.string.cloud_tts_volume))
                        }
                        val formatTitle = stringResource(R.string.cloud_tts_audio_format, editor.format)
                        val formatChoices = remember(editor.formatOptions) {
                            editor.formatOptions
                                .map { AppChoiceOption(it, it) }
                                .toImmutableList()
                        }
                        AppChoiceDropdown(
                            options = formatChoices,
                            selectedId = editor.format,
                            onSelect = { format -> update(editor.copy(format = format)) },
                            title = formatTitle,
                            modifier = Modifier.fillMaxWidth(),
                            compact = true,
                            triggerShape = IconButtonDefaults.extraSmallRoundShape,
                        ) {
                            MediumTonalButton(
                                onClick = null,
                                text = formatTitle,
                                modifier = this.modifier.fillMaxWidth(),
                            )
                        }
                    } else if (editor.engineType == ReadAloudVoice.ENGINE_SYSTEM) {
                        AppText(stringResource(R.string.cloud_tts_system_defaults_hint))
                        Field(editor.speed, { update(editor.copy(speed = it)) }, stringResource(R.string.cloud_tts_speed_multiplier))
                        Field(editor.pitch, { update(editor.copy(pitch = it)) }, stringResource(R.string.cloud_tts_pitch_multiplier))
                    }
                    if (editor.engineType == ReadAloudVoice.ENGINE_HTTP) {
                        AppText(stringResource(R.string.cloud_tts_http_voice_hint))
                    } else {
                        MediumTonalButton(
                            onClick = { onIntent(CloudTtsIntent.Preview) },
                            enabled = editor.voiceId.isNotBlank() && !state.testing,
                            modifier = Modifier.fillMaxWidth(),
                            text = stringResource(if (state.testing) R.string.cloud_tts_preview_generating else R.string.cloud_tts_preview),
                        )
                    }
                }
            }
    }
}

@Composable
private fun Field(value: String, onValueChange: (String) -> Unit, label: String) {
    AppTextField(
        value = value,
        onValueChange = onValueChange,
        label = label,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
    )
}

@Composable
private fun VoiceEnginePickerSheet(
    show: Boolean,
    state: CloudTtsUiState,
    onIntent: (CloudTtsIntent) -> Unit,
) {
    AppModalBottomSheet(
        show = show,
        onDismissRequest = { onIntent(CloudTtsIntent.DismissVoiceEnginePicker) },
        title = stringResource(R.string.cloud_tts_select_engine),
        startSheetAction = SheetAction(
            onClick = { onIntent(CloudTtsIntent.DismissVoiceEnginePicker) },
            icon = Icons.Default.Close,
            contentDescription = stringResource(R.string.cancel),
        ),
    ) {
        LazyColumn(Modifier.fillMaxWidth()) {
            items(
                items = state.availableEngines,
                key = { "picker:${it.engineType}:${it.engineId}" },
            ) { engine ->
                TinyClickableSettingItem(
                    title = engine.title,
                    description = listOf(engine.summary, engine.catalogHint)
                        .filter(String::isNotBlank)
                        .joinToString(" | "),
                    onClick = {
                        onIntent(CloudTtsIntent.AddVoiceForEngine(engine.engineType, engine.engineId))
                    },
                )
            }
        }
    }
}

/**
 * 试听文本悬浮窗：输入框里是当前的默认试听文本，右下角「确定」保存并关闭，
 * 「试听」直接念输入框里的内容（不保存），方便一边改一边听。
 */
@Composable
private fun VoicePreviewTextDialog(
    voice: CloudTtsVoiceItemUi?,
    initialText: String,
    onDismiss: () -> Unit,
    onPreview: (CloudTtsVoiceItemUi, String) -> Unit,
    onConfirm: (String) -> Unit,
) {
    // 常驻组合：voice 置 null 后仍留在组合里，缓存最后一份只是为了退场期间标题不空掉
    var cached by remember { mutableStateOf(voice) }
    if (voice != null) cached = voice
    val current = cached ?: return
    var text by remember(current.id) { mutableStateOf(initialText) }
    AppAlertDialog(
        show = voice != null,
        onDismissRequest = onDismiss,
        title = current.title,
        text = stringResource(R.string.cloud_tts_preview_text_summary),
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AppTextField(
                    text,
                    { text = it },
                    label = stringResource(R.string.cloud_tts_preview_text_title),
                    minLines = 3,
                    // 弹层里的输入框用 onSheetContent 底色（半透明），与弹层底色分层
                    backgroundColor = LegadoTheme.colorScheme.onSheetContent,
                    modifier = Modifier.fillMaxWidth(),
                )
                MediumTonalButton(
                    onClick = { onPreview(current, text) },
                    text = stringResource(R.string.cloud_tts_preview),
                    icon = Icons.Default.PlayArrow,
                )
            }
        },
        confirmText = stringResource(R.string.ok),
        onConfirm = { onConfirm(text) },
        dismissText = stringResource(R.string.cancel),
        onDismiss = onDismiss,
    )
}
