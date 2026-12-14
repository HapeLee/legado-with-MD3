package io.legado.app.ui.book.readaloud.cloudtts

import android.app.Application
import android.net.Uri
import android.util.Base64
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.R
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppPattern
import io.legado.app.data.appDb
import io.legado.app.data.entities.HttpTTS
import io.legado.app.data.repository.HttpTtsRepository
import io.legado.app.data.repository.UploadRepository
import io.legado.app.domain.gateway.CloudTtsEngineGateway
import io.legado.app.domain.gateway.HttpTtsEngineGateway
import io.legado.app.domain.gateway.ReadAloudSettingsGateway
import io.legado.app.domain.gateway.ReadAloudVoiceGateway
import io.legado.app.domain.model.readaloud.CloudTtsControlCapabilities
import io.legado.app.domain.model.readaloud.CloudTtsEngine
import io.legado.app.domain.model.readaloud.CloudTtsProviderType
import io.legado.app.domain.model.readaloud.CloudTtsSynthesisRequest
import io.legado.app.domain.model.readaloud.CloudTtsVoiceCatalogType
import io.legado.app.domain.model.readaloud.CloudTtsVoiceConfig
import io.legado.app.domain.model.readaloud.CloudTtsVoiceDescriptor
import io.legado.app.domain.model.readaloud.HttpTtsCatalogDraft
import io.legado.app.domain.model.readaloud.ReadAloudEngineSelection
import io.legado.app.domain.model.readaloud.ReadAloudVoice
import io.legado.app.domain.model.readaloud.SpeechIdentity
import io.legado.app.domain.model.readaloud.SystemTtsVoiceConfig
import io.legado.app.domain.model.readaloud.TtsEngineDescriptor
import io.legado.app.help.readaloud.speech.HttpTtsCatalogParser
import io.legado.app.domain.model.readaloud.profile
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.http.decompressed
import io.legado.app.help.http.newCallResponseBody
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.http.text
import io.legado.app.help.readaloud.cast.VoicePoolStore
import io.legado.app.help.readaloud.playback.BreezeCloudTtsOptions
import io.legado.app.help.readaloud.playback.BreezeCustomVoiceEntry
import io.legado.app.help.readaloud.playback.CloudTtsAudioSynthesizer
import io.legado.app.help.readaloud.playback.HttpTtsAudioSynthesizer
import io.legado.app.help.readaloud.playback.HttpTtsSynthesisLimiter
import io.legado.app.help.readaloud.playback.SystemTtsFileSynthesizer
import io.legado.app.help.readaloud.playback.SystemTtsVoiceCatalog
import io.legado.app.lib.dialogs.SelectItem
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.ui.widget.components.importComponents.BaseImportUiState
import io.legado.app.ui.widget.components.importComponents.ImportItemWrapper
import io.legado.app.ui.widget.components.importComponents.ImportStatus
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.isAbsUrl
import io.legado.app.utils.isDataUrl
import io.legado.app.utils.isJsonArray
import io.legado.app.utils.isJsonObject
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toPersistentSet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.uuid.Uuid

class CloudTtsViewModel(
    private val application: Application,
    private val engineGateway: CloudTtsEngineGateway,
    private val httpTtsEngineGateway: HttpTtsEngineGateway,
    private val voiceGateway: ReadAloudVoiceGateway,
    private val readAloudSettingsGateway: ReadAloudSettingsGateway,
    private val uploadRepository: UploadRepository,
    private val httpTtsRepository: HttpTtsRepository,
) : ViewModel() {

    /** 最近一次解析出的源 → 源自带目录，按源 id 索引，保存导入时取用。 */
    private var httpTtsImportCatalogs: Map<Long, HttpTtsCatalogDraft> = emptyMap()
    private val _uiState = MutableStateFlow(CloudTtsUiState())
    val uiState = _uiState.asStateFlow()
    private val _effects = MutableSharedFlow<CloudTtsEffect>(extraBufferCapacity = 16)
    val effects = _effects.asSharedFlow()
    private val httpSynthesizer = HttpTtsAudioSynthesizer(httpTtsRepository)
    private val synthesizer = CloudTtsAudioSynthesizer(engineGateway)
    private val systemCatalog = SystemTtsVoiceCatalog(application)
    private val systemSynthesizer = SystemTtsFileSynthesizer(application)
    private var engines = emptyList<CloudTtsEngine>()
    private var voices = emptyList<ReadAloudVoice>()
    private var savedVoices = emptyList<ReadAloudVoice>()
    private var systemEngines = emptyList<TtsEngineDescriptor>()
    private var httpEngines = emptyList<TtsEngineDescriptor>()
    private var bookUrl: String? = null
    private var bookEngineValue: String? = null
    private var savingEngineInFlight = false
    private var savingVoiceInFlight = false
    private var catalogJob: Job? = null
    private var catalogGeneration = 0L

    init {
        viewModelScope.launch {
            httpTtsRepository.pruneOrphanedVoices()
            combine(
                engineGateway.observeAll(),
                httpTtsEngineGateway.observeAll(),
                voiceGateway.observeVoices(),
            ) { allEngines, allHttpEngines, allVoices ->
                Triple(allEngines, allHttpEngines, allVoices.filter { voice ->
                    voice.engineType in setOf(
                        ReadAloudVoice.ENGINE_CLOUD,
                        ReadAloudVoice.ENGINE_SYSTEM,
                        ReadAloudVoice.ENGINE_HTTP,
                    )
                })
            }.collect { (allEngines, allHttpEngines, allSavedVoices) ->
                engines = allEngines
                httpEngines = allHttpEngines
                savedVoices = allSavedVoices
                pruneAndPublish()
            }
        }
        viewModelScope.launch {
            // 系统引擎列表要等 TextToSpeech 初始化完才有，它到货前不判系统音色的孤儿
            systemEngines = systemCatalog.getEngines()
            _uiState.update {
                it.copy(
                    availableEngines = engineOptions(),
                    systemEngines = systemEngineItems(),
                )
            }
            pruneAndPublish()
        }
    }

    /**
     * 先删掉「引擎已经没了、音色却还挂在列表里」的孤儿，再把这一屏发出去。
     *
     * 卸载一个 TTS 软件后引擎那一侧自然消失了，它的音色行却会一直留着：目录同步
     * （[io.legado.app.domain.usecase.SyncReadAloudVoicesUseCase]）对消失的系统引擎音色
     * 只标 `available = false`、从不删行，手动「发现音色」加进来的那些更没人管。
     * 这里按引擎表反查：所属引擎在表里查不到的音色就是孤儿，整行删掉。
     * 系统引擎列表为空时不判系统音色——初始化失败不等于所有引擎都被卸载了。
     */
    private suspend fun pruneAndPublish() {
        val systemEngineIds = systemEngines.flatMapTo(mutableSetOf()) {
            listOf(it.id, it.sourceId)
        }
        val cloudEngineIds = engines.mapTo(mutableSetOf()) { it.id }
        val orphaned = savedVoices.filter { voice ->
            voice.engineId.isNotBlank() && when (voice.engineType) {
                // HTTP 孤儿由数据层按真实源表清理，不使用 combine 的过渡快照删行。
                ReadAloudVoice.ENGINE_HTTP -> false

                ReadAloudVoice.ENGINE_CLOUD -> voice.engineId !in cloudEngineIds
                ReadAloudVoice.ENGINE_SYSTEM ->
                    systemEngineIds.isNotEmpty() && voice.engineId !in systemEngineIds

                else -> false
            }
        }
        if (orphaned.isNotEmpty()) {
            orphaned.forEach { voiceGateway.deleteVoice(it) }
            val dropped = orphaned.toSet()
            savedVoices = savedVoices.filterNot { it in dropped }
        }
        voices = savedVoices
        // 列表本身已经滤掉排除项，这个数要从全量里数，用来决定要不要给「恢复」入口
        val excludedCount = voiceGateway.countExcludedVoices()
        _uiState.update { state ->
            state.copy(
                selectedVoiceIds = state.selectedVoiceIds.intersect(
                    voices.filter(::isRemovable).mapTo(mutableSetOf()) { it.id }
                ).toPersistentSet(),
                loading = false,
                excludedVoiceCount = excludedCount,
                previewText = previewText(defaultPreviewText()),
                engines = engines.map { engine ->
                    CloudTtsEngineItemUi(
                        engine.id,
                        engine.name,
                        engine.provider.profile.displayName,
                        isDefaultEngine(ReadAloudVoice.ENGINE_CLOUD, engine.id),
                    )
                }.toImmutableList(),
                systemEngines = systemEngineItems(),
                httpEngines = httpEngines.map { engine ->
                    TtsManagedEngineItemUi(
                        engineType = ReadAloudVoice.ENGINE_HTTP,
                        engineId = engine.sourceId,
                        title = engine.displayName,
                        summary = engine.providerName,
                        selected = isDefaultEngine(ReadAloudVoice.ENGINE_HTTP, engine.sourceId),
                        loginUrl = engine.loginUrl,
                    )
                }.toImmutableList(),
                voices = voices.map { voice ->
                    CloudTtsVoiceItemUi(
                        voice.id,
                        voice.displayName,
                        buildString {
                            append(engineName(voice.engineType, voice.engineId))
                            if (voice.managedBy != ReadAloudVoice.MANAGED_BY_USER) append(application.getString(R.string.cloud_tts_auto_synced_suffix))
                            if (!voice.available) append(application.getString(R.string.cloud_tts_unavailable_suffix))
                        },
                        deletable = isRemovable(voice),
                        editable = isEditable(voice),
                    )
                }.toImmutableList(),
                availableEngines = engineOptions(),
            )
        }
    }

    fun onIntent(intent: CloudTtsIntent) {
        when (intent) {
            is CloudTtsIntent.SelectTab -> _uiState.update { it.copy(selectedTab = intent.tab) }
            is CloudTtsIntent.SetBookContext -> setBookContext(intent.bookUrl)
            CloudTtsIntent.AddEngine -> {
                val provider = CloudTtsProviderType.Mimo
                _uiState.update { it.copy(
                    engineEditor = CloudTtsEngineEditorUi(
                        name = provider.profile.displayName,
                        provider = provider.storageValue,
                        model = provider.profile.defaultModel,
                    ),
                    savingEngine = false,
                ) }
            }
            is CloudTtsIntent.AddVoice -> _uiState.update { it.copy(showVoiceEnginePicker = true) }
            is CloudTtsIntent.AddVoiceForEngine -> {
                _uiState.update { it.copy(showVoiceEnginePicker = false) }
                addVoice(intent.engineType, intent.engineId)
            }
            is CloudTtsIntent.EditEngine -> editEngine(intent.id)
            is CloudTtsIntent.DeleteEngine -> deleteEngine(intent.id)
            is CloudTtsIntent.SetDefaultEngine -> setDefaultEngine(intent.engineType, intent.engineId)
            CloudTtsIntent.ApplyDefaultEngineGlobally -> applyPendingDefaultEngine(forBook = false)
            CloudTtsIntent.ApplyDefaultEngineForBook -> applyPendingDefaultEngine(forBook = true)
            is CloudTtsIntent.EditHttpTts -> editHttpTts(intent.engineId)
            is CloudTtsIntent.SaveHttpTts -> saveHttpTts(intent.value)
            is CloudTtsIntent.DeleteHttpTts -> deleteHttpTts(intent.engineId)
            is CloudTtsIntent.OpenHttpTtsLogin -> intent.engineId.toLongOrNull()?.let {
                _effects.tryEmit(CloudTtsEffect.OpenHttpTtsLogin(it))
            }
            CloudTtsIntent.DismissHttpTtsEditor -> _uiState.update { it.copy(httpTtsEditor = null) }
            is CloudTtsIntent.ImportHttpTtsSource -> importHttpTtsSource(intent.text)
            CloudTtsIntent.ImportHttpTtsFile -> _effects.tryEmit(CloudTtsEffect.OpenHttpTtsImportPicker)
            is CloudTtsIntent.ImportHttpTtsFileSelected -> importHttpTtsFile(intent.uri)
            CloudTtsIntent.CancelHttpTtsImport -> _uiState.update { it.copy(httpTtsImportState = BaseImportUiState.Idle) }
            is CloudTtsIntent.ToggleHttpTtsImportSelection -> toggleHttpTtsImportSelection(intent.index)
            is CloudTtsIntent.ToggleHttpTtsImportAll -> toggleHttpTtsImportAll(intent.selected)
            is CloudTtsIntent.UpdateHttpTtsImportItem -> updateHttpTtsImportItem(intent.index, intent.value)
            CloudTtsIntent.SaveImportedHttpTts -> saveImportedHttpTts()
            CloudTtsIntent.ExportHttpTtsFile -> _effects.tryEmit(CloudTtsEffect.OpenHttpTtsExportPicker)
            is CloudTtsIntent.ExportHttpTtsFileSelected -> exportHttpTtsFile(intent.uri)
            CloudTtsIntent.ExportHttpTtsUrl -> exportHttpTtsUrl()
            CloudTtsIntent.ClearTtsCache -> {
                io.legado.app.utils.TTSCacheUtils.clearTtsCache()
                toast(application.getString(R.string.clear_cache_success))
            }
            is CloudTtsIntent.RequestDeleteVoice -> requestDeleteVoice(intent.id)
            CloudTtsIntent.ConfirmDeleteVoice -> confirmDeleteVoice()
            CloudTtsIntent.ToggleVoiceBatchMode -> _uiState.update {
                it.copy(voiceBatchMode = !it.voiceBatchMode, selectedVoiceIds = persistentSetOf())
            }
            is CloudTtsIntent.ToggleVoiceSelection -> _uiState.update {
                val picked = it.selectedVoiceIds.toMutableSet()
                if (voices.none { voice -> voice.id == intent.id && isRemovable(voice) }) return@update it
                if (!picked.remove(intent.id)) picked += intent.id
                it.copy(selectedVoiceIds = picked.toPersistentSet())
            }
            CloudTtsIntent.ToggleSelectAllVoices -> _uiState.update {
                toggleAllRemovableVoices(voices, it.selectedVoiceIds).let { picked ->
                    it.copy(selectedVoiceIds = picked.toPersistentSet())
                }
            }
            CloudTtsIntent.RequestDeleteSelectedVoices -> {
                val ids = _uiState.value.selectedVoiceIds.toList()
                if (ids.isNotEmpty()) _uiState.update {
                    it.copy(activeDialog = CloudTtsDialog.DeleteVoices(ids.toImmutableList(), ids.size))
                }
            }
            CloudTtsIntent.ConfirmDeleteSelectedVoices -> deleteVoices(
                (_uiState.value.activeDialog as? CloudTtsDialog.DeleteVoices)?.ids.orEmpty()
            )
            CloudTtsIntent.RestoreExcludedVoices -> restoreExcludedVoices()
            is CloudTtsIntent.RequestAddToPool -> openPoolPicker(intent.ids)
            CloudTtsIntent.DismissPoolPicker -> _uiState.update { it.copy(poolPicker = null) }
            is CloudTtsIntent.ConfirmAddToPool -> addVoicesToPool(intent.poolId)
            is CloudTtsIntent.EditVoice -> editVoice(intent.id)
            is CloudTtsIntent.UpdateEngineEditor -> _uiState.update { it.copy(engineEditor = intent.editor) }
            is CloudTtsIntent.UpdateVoiceEditor -> _uiState.update { it.copy(voiceEditor = intent.editor) }
            CloudTtsIntent.DismissEngineEditor -> _uiState.update { it.copy(engineEditor = null) }
            CloudTtsIntent.DismissVoiceEditor -> {
                invalidateCatalogRequest()
                _uiState.update { it.copy(voiceEditor = null, discoveredVoices = persistentListOf(), remoteSearchQuery = null) }
            }
            CloudTtsIntent.DismissVoiceEnginePicker -> _uiState.update { it.copy(showVoiceEnginePicker = false) }
            is CloudTtsIntent.SelectEngine -> selectEngine(intent.engineType, intent.engineId)
            CloudTtsIntent.DiscoverVoices -> discoverVoices()
            is CloudTtsIntent.SearchVoices -> searchVoices(intent.query)
            is CloudTtsIntent.SelectVoice -> selectVoice(intent.id)
            is CloudTtsIntent.ToggleDiscoveredVoiceSelection -> toggleDiscoveredVoiceSelection(intent.id)
            CloudTtsIntent.TestEngine -> testEngine()
            CloudTtsIntent.Preview -> preview()
            is CloudTtsIntent.PreviewVoice -> previewVoice(intent.id, intent.text)
            is CloudTtsIntent.SavePreviewText -> savePreviewText(intent.text)
            CloudTtsIntent.Save -> if (_uiState.value.engineEditor != null) saveEngine() else saveVoice()
            CloudTtsIntent.DismissError -> _uiState.update { it.copy(activeDialog = null) }
            CloudTtsIntent.CopyError -> copyError()
            is CloudTtsIntent.ReportError -> showError(intent.message)
        }
    }

    private fun editEngine(id: String) {
        val engine = engines.firstOrNull { it.id == id } ?: return
        _uiState.update { it.copy(
            engineEditor = CloudTtsEngineEditorUi(
                editingEngineId = engine.id,
                name = engine.name,
                provider = engine.provider.storageValue,
                baseUrl = engine.baseUrl,
                apiKey = engine.apiKey,
                secretKey = engine.secretKey,
                region = engine.region,
                appId = engine.appId,
                model = engine.model,
                optionsJson = engine.optionsJson,
                customVoicesText = if (engine.provider in CUSTOM_VOICE_SYNC_PROVIDERS) {
                    BreezeCloudTtsOptions.formatCustomVoicesText(engine.optionsJson)
                } else {
                    ""
                },
                maxConcurrency = engine.maxConcurrency.takeIf { it > 0 }?.toString().orEmpty(),
            ),
        ) }
    }

    private fun addVoice(engineType: String = "", engineId: String = "") {
        invalidateCatalogRequest()
        if (_uiState.value.availableEngines.isEmpty()) {
            return toast(application.getString(R.string.cloud_tts_no_available_engine))
        }
        val engine = _uiState.value.availableEngines.firstOrNull {
            it.engineType == engineType && it.engineId == engineId
        }
        val provider = engine?.let { cloudProviderOf(it.engineType, it.engineId) }
        val controls = controlsOf(provider)
        _uiState.update { state -> state.copy(
            voiceEditor = TtsVoicePresetEditorUi(
                engineType = engine?.engineType.orEmpty(),
                engineId = engine?.engineId.orEmpty(),
                engineName = engine?.title.orEmpty(),
                speed = if (engine?.engineType == ReadAloudVoice.ENGINE_SYSTEM) "" else "1.0",
                pitch = if (engine?.engineType == ReadAloudVoice.ENGINE_SYSTEM) "" else "1.0",
                format = engine?.let { defaultFormat(it.engineType, it.engineId) }.orEmpty(),
                formatOptions = engine?.let { formatOptions(it.engineType, it.engineId) }
                    ?: persistentListOf(),
                supportsInstructions = controls.instructions,
                supportsSpeed = controls.speed,
                supportsPitch = controls.pitch,
                supportsVolume = controls.volume,
                supportsMultiVoiceInput = supportsCustomVoiceParsing(provider),
            ),
            discoveredVoices = persistentListOf(),
            remoteSearchQuery = null,
        ) }
        if (engine != null) discoverVoices()
    }

    private fun editVoice(id: String) {
        invalidateCatalogRequest()
        val voice = voices.firstOrNull {
            it.id == id && isEditable(it)
        } ?: return
        val engine = _uiState.value.availableEngines.firstOrNull {
            it.engineType == voice.engineType && it.engineId == voice.engineId
        } ?: return toast(application.getString(R.string.cloud_tts_voice_engine_unavailable))
        _uiState.update { state -> state.copy(
            voiceEditor = voiceEditorOf(voice, engine.title),
            discoveredVoices = persistentListOf(),
            remoteSearchQuery = null,
        ) }
        discoverVoices()
    }
    /** 音色行 → 编辑器模型。行内试听和编辑弹窗要的是同一套参数，不另算一份。 */
    private fun voiceEditorOf(
        voice: ReadAloudVoice,
        engineTitle: String,
    ): TtsVoicePresetEditorUi {
        val cloudConfig = if (voice.engineType == ReadAloudVoice.ENGINE_CLOUD) {
            runCatching {
                GSON.fromJson(voice.traitsJson, CloudTtsVoiceConfig::class.java)
            }.getOrNull()
        } else null
        val systemConfig = if (voice.engineType == ReadAloudVoice.ENGINE_SYSTEM) {
            runCatching {
                GSON.fromJson(voice.traitsJson, SystemTtsVoiceConfig::class.java)
            }.getOrNull()
        } else null
        val provider = cloudProviderOf(voice.engineType, voice.engineId)
        val controls = controlsOf(provider)
        val editorFormats = formatOptions(voice.engineType, voice.engineId)
        return TtsVoicePresetEditorUi(
            editingVoiceId = voice.id,
            engineType = voice.engineType,
            engineId = voice.engineId,
            engineName = engineTitle,
            voiceId = voice.speakerId.ifBlank {
                if (voice.engineType == ReadAloudVoice.ENGINE_HTTP) DEFAULT_ENGINE_VOICE_ID else ""
            },
            voiceName = voice.displayName,
            locale = cloudConfig?.locale.orEmpty(),
            style = cloudConfig?.style.orEmpty(),
            role = cloudConfig?.role.orEmpty(),
            instructions = cloudConfig?.instructions.orEmpty(),
            automaticEmotion = cloudConfig?.automaticEmotion != false,
            characterPersonality = cloudConfig?.characterPersonality != false,
            thoughtPerformance = cloudConfig?.thoughtPerformance != false,
            speed = when {
                cloudConfig != null -> cloudConfig.speed.toString()
                systemConfig?.speechRate != null -> systemConfig.speechRate.toString()
                else -> ""
            },
            pitch = when {
                cloudConfig != null -> cloudConfig.pitch.toString()
                systemConfig?.pitch != null -> systemConfig.pitch.toString()
                else -> ""
            },
            volume = cloudConfig?.volume?.toString() ?: "1.0",
            // 历史配置可能留着 provider 已经不认的格式，界面上不显示这个非法值
            format = cloudConfig?.format?.takeIf { it.lowercase() in editorFormats }
                ?: editorFormats.firstOrNull().orEmpty().ifBlank {
                    defaultFormat(voice.engineType, voice.engineId)
                },
            formatOptions = editorFormats,
            supportsInstructions = controls.instructions,
            supportsSpeed = controls.speed,
            supportsPitch = controls.pitch,
            supportsVolume = controls.volume,
            supportsMultiVoiceInput = supportsCustomVoiceParsing(provider),
        )
    }

    private fun selectEngine(engineType: String, engineId: String) {
        invalidateCatalogRequest()
        if (_uiState.value.voiceEditor?.editingVoiceId != null) {
            return toast(application.getString(R.string.cloud_tts_cannot_change_engine))
        }
        val engine = _uiState.value.availableEngines.firstOrNull {
            it.engineType == engineType && it.engineId == engineId
        } ?: return
        val provider = cloudProviderOf(engine.engineType, engine.engineId)
        val controls = controlsOf(provider)
        _uiState.update { state -> state.copy(
            voiceEditor = state.voiceEditor?.copy(
                engineType = engine.engineType,
                engineId = engine.engineId,
                engineName = engine.title,
                voiceId = "",
                voiceName = "",
                selectedVoiceIds = persistentSetOf(),
                locale = "",
                style = "",
                role = "",
                instructions = "",
                speed = if (engine.engineType == ReadAloudVoice.ENGINE_SYSTEM) "" else "1.0",
                pitch = if (engine.engineType == ReadAloudVoice.ENGINE_SYSTEM) "" else "1.0",
                format = defaultFormat(engine.engineType, engine.engineId),
                formatOptions = formatOptions(engine.engineType, engine.engineId),
                supportsInstructions = controls.instructions,
                supportsSpeed = controls.speed,
                supportsPitch = controls.pitch,
                supportsVolume = controls.volume,
                supportsMultiVoiceInput = supportsCustomVoiceParsing(provider),
            ),
            discoveredVoices = persistentListOf(),
            remoteSearchQuery = null,
        ) }
        discoverVoices()
    }

    private fun invalidateCatalogRequest() {
        catalogGeneration++
        catalogJob?.cancel()
        catalogJob = null
    }

    private fun isCurrentCatalogRequest(
        editor: TtsVoicePresetEditorUi,
        generation: Long,
    ): Boolean = catalogGeneration == generation && _uiState.value.voiceEditor?.let {
        it.engineType == editor.engineType && it.engineId == editor.engineId
    } == true

    private fun discoverVoices() {
        val editor = _uiState.value.voiceEditor ?: return
        invalidateCatalogRequest()
        val generation = catalogGeneration
        val sessionEditor = editor
        catalogJob = viewModelScope.launch {
            _uiState.update {
                if (isCurrentCatalogRequest(sessionEditor, generation)) {
                    it.copy(discovering = true, remoteSearchQuery = null)
                } else it
            }
            try {
                val catalog = if (sessionEditor.engineType == ReadAloudVoice.ENGINE_SYSTEM) {
                    systemCatalog.getVoices(sessionEditor.engineId).map { voice ->
                        CloudTtsDiscoveredVoiceUi(
                            id = voice.id,
                            label = listOf(voice.displayName, voice.locale)
                                .filter(String::isNotBlank).joinToString(" · "),
                            locale = voice.locale,
                            styles = persistentListOf(),
                            roles = persistentListOf(),
                        )
                    }
                } else if (sessionEditor.engineType == ReadAloudVoice.ENGINE_CLOUD) {
                    val engine = engines.firstOrNull { it.id == sessionEditor.engineId }
                        ?: error(application.getString(R.string.cloud_tts_engine_missing))
                    synthesizer.fetchVoices(engine).map { voice ->
                        CloudTtsDiscoveredVoiceUi(
                            voice.id,
                            listOf(voice.displayName, voice.locale, voice.gender)
                                .filter(String::isNotBlank).joinToString(" · "),
                            voice.locale,
                            voice.styles.toImmutableList(),
                            voice.roles.toImmutableList(),
                        )
                    }
                } else {
                    listOf(CloudTtsDiscoveredVoiceUi(
                        id = DEFAULT_ENGINE_VOICE_ID,
                        label = application.getString(R.string.cloud_tts_engine_default_voice),
                        locale = "",
                        styles = persistentListOf(),
                        roles = persistentListOf(),
                    ))
                }
                if (!isCurrentCatalogRequest(sessionEditor, generation)) return@launch
                _uiState.update { state ->
                    val defaultVoice = catalog.singleOrNull()
                        ?.takeIf { sessionEditor.engineType == ReadAloudVoice.ENGINE_HTTP }
                    state.copy(
                        discoveredVoices = catalog.toImmutableList(),
                        remoteSearchQuery = null,
                        voiceEditor = if (defaultVoice == null) state.voiceEditor else {
                            state.voiceEditor?.copy(
                                voiceId = defaultVoice.id,
                                voiceName = sessionEditor.engineName,
                            )
                        },
                    )
                }
                toast(application.getString(R.string.cloud_tts_voice_count, catalog.size))
            } catch (error: Throwable) {
                if (error is CancellationException) return@launch
                if (isCurrentCatalogRequest(sessionEditor, generation)) showError(formatError(error))
            } finally {
                if (isCurrentCatalogRequest(sessionEditor, generation)) {
                    _uiState.update { it.copy(discovering = false) }
                }
            }
        }
    }

    private fun selectVoice(id: String) {
        if (_uiState.value.voiceEditor?.editingVoiceId != null) {
            return toast(application.getString(R.string.cloud_tts_cannot_change_native_voice))
        }
        val voice = _uiState.value.discoveredVoices.firstOrNull { it.id == id } ?: return
        _uiState.update { state -> state.copy(voiceEditor = state.voiceEditor?.copy(
            voiceId = voice.id,
            voiceName = voice.label.substringBefore(" · "),
            selectedVoiceIds = persistentSetOf(),
            locale = voice.locale,
            style = "",
            role = "",
        )) }
    }

    private fun toggleDiscoveredVoiceSelection(id: String) {
        val currentEditor = _uiState.value.voiceEditor ?: return
        if (currentEditor.editingVoiceId != null) return
        val voice = _uiState.value.discoveredVoices.firstOrNull { it.id == id } ?: return
        val picked = currentEditor.selectedVoiceIds.toMutableSet()
        val added = picked.add(id)
        if (!added) picked.remove(id)
        val primaryId = when {
            added -> id
            currentEditor.voiceId == id -> picked.lastOrNull().orEmpty()
            else -> currentEditor.voiceId
        }
        val primaryVoice = _uiState.value.discoveredVoices.firstOrNull { it.id == primaryId }
        _uiState.update { state ->
            state.copy(
                voiceEditor = state.voiceEditor?.copy(
                    voiceId = primaryId,
                    voiceName = primaryVoice?.label?.substringBefore(" · ").orEmpty(),
                    selectedVoiceIds = picked.toPersistentSet(),
                    locale = primaryVoice?.locale.orEmpty(),
                    style = "",
                    role = "",
                ),
            )
        }
    }

    private fun searchVoices(query: String) {
        val editor = _uiState.value.voiceEditor ?: return
        if (editor.engineType != ReadAloudVoice.ENGINE_CLOUD) return
        val engine = engines.firstOrNull { it.id == editor.engineId }
            ?: return toast(application.getString(R.string.cloud_tts_engine_missing))
        val trimmedQuery = query.trim()
        if (trimmedQuery.isBlank()) return
        invalidateCatalogRequest()
        val generation = catalogGeneration
        val sessionEditor = editor
        catalogJob = viewModelScope.launch {
            _uiState.update {
                if (isCurrentCatalogRequest(sessionEditor, generation)) it.copy(discovering = true)
                else it
            }
            try {
                val results = synthesizer.searchVoices(engine, trimmedQuery).map { voice ->
                    CloudTtsDiscoveredVoiceUi(
                        voice.id,
                        listOf(voice.displayName, voice.locale, voice.gender)
                            .filter(String::isNotBlank).joinToString(" · "),
                        voice.locale,
                        voice.styles.toImmutableList(),
                        voice.roles.toImmutableList(),
                    )
                }
                if (!isCurrentCatalogRequest(sessionEditor, generation)) return@launch
                _uiState.update { state ->
                    val keptSelected = state.discoveredVoices.filter {
                        it.id in (state.voiceEditor?.selectedVoiceIds ?: persistentSetOf())
                    }
                    val merged = (results + keptSelected).distinctBy { it.id }.toImmutableList()
                    state.copy(discoveredVoices = merged, remoteSearchQuery = trimmedQuery)
                }
                toast(application.getString(R.string.cloud_tts_voice_count, results.size))
            } catch (error: Throwable) {
                if (error is CancellationException) return@launch
                if (isCurrentCatalogRequest(sessionEditor, generation)) showError(formatError(error))
            } finally {
                if (isCurrentCatalogRequest(sessionEditor, generation)) {
                    _uiState.update { it.copy(discovering = false) }
                }
            }
        }
    }

    private fun saveEngine() {
        synchronized(this) {
            if (savingEngineInFlight) return
            savingEngineInFlight = true
            _uiState.update { it.copy(savingEngine = true) }
        }
        viewModelScope.launch {
            try {
                val engine = buildEngine() ?: return@launch
                engineGateway.upsert(engine)
                val syncResult = syncCustomEngineVoices(engine)
                clearDefaultEngineIfMatched(syncResult.deletedVoices)
                _uiState.update { it.copy(engineEditor = null) }
                if (syncResult.syncedCount > 0) {
                    toast(application.getString(R.string.cloud_tts_engine_saved_with_voices, syncResult.syncedCount))
                } else {
                    toast(application.getString(R.string.cloud_tts_engine_saved))
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                showError(formatError(error))
            } finally {
                synchronized(this@CloudTtsViewModel) { savingEngineInFlight = false }
                _uiState.update { it.copy(savingEngine = false) }
            }
        }
    }

    private suspend fun syncCustomEngineVoices(engine: CloudTtsEngine): CustomEngineVoiceSyncResult {
        if (engine.provider !in CUSTOM_VOICE_SYNC_PROVIDERS) {
            return CustomEngineVoiceSyncResult(0, emptyList())
        }
        val customEntries = BreezeCloudTtsOptions.parseCustomVoices(engine.optionsJson)
        val resolved = if (customEntries.isEmpty()) {
            emptyList()
        } else {
            runCatching {
                synthesizer.resolveCustomVoices(engine, customEntries)
            }.getOrElse {
                customEntries.map { entry ->
                    CloudTtsVoiceDescriptor(
                        id = entry.id,
                        displayName = entry.name.ifBlank { entry.id },
                    )
                }
            }
        }
        return reconcileCustomEngineVoices(
            engine = engine,
            customEntries = customEntries,
            resolved = resolved,
            voiceGateway = voiceGateway,
        )
    }

    private fun saveVoice() {
        synchronized(this) {
            if (savingVoiceInFlight) return
            savingVoiceInFlight = true
            _uiState.update { it.copy(savingVoice = true) }
        }
        viewModelScope.launch {
            try {
                val buildResult = buildVoices() ?: return@launch
                if (buildResult.voicesToSave.isEmpty() && buildResult.skippedExistingCount > 0) {
                    toast(
                        application.getString(
                            R.string.cloud_tts_voices_all_existing_skipped,
                            buildResult.skippedExistingCount,
                        )
                    )
                    return@launch
                }
                buildResult.voicesToSave.forEach { voice -> voiceGateway.upsertVoice(voice) }
                val singleVoice = buildResult.voicesToSave.singleOrNull()
                if (singleVoice != null) {
                    _uiState.value.voiceEditor?.editingVoiceId
                        ?.takeIf { it != singleVoice.id }
                        ?.let { oldId -> voices.firstOrNull { it.id == oldId } }
                        ?.let { oldVoice -> voiceGateway.deleteVoice(oldVoice) }
                }
                _uiState.update {
                    it.copy(
                        voiceEditor = null,
                        discoveredVoices = persistentListOf(),
                        remoteSearchQuery = null,
                    )
                }
                when {
                    buildResult.skippedExistingCount > 0 -> toast(
                        application.getString(
                            R.string.cloud_tts_voices_saved_with_skipped,
                            buildResult.voicesToSave.size,
                            buildResult.skippedExistingCount,
                        )
                    )
                    buildResult.voicesToSave.size > 1 -> toast(
                        application.getString(R.string.cloud_tts_voices_saved_count, buildResult.voicesToSave.size)
                    )
                    else -> toast(application.getString(R.string.cloud_tts_voice_saved))
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                showError(formatError(error))
            } finally {
                synchronized(this@CloudTtsViewModel) { savingVoiceInFlight = false }
                _uiState.update { it.copy(savingVoice = false) }
            }
        }
    }

    private fun testEngine() = viewModelScope.launch {
        val engine = buildEngine() ?: return@launch
        _uiState.update { it.copy(testing = true) }
        runCatching {
            val voice = synthesizer.fetchVoices(engine).firstOrNull()
                ?: error(application.getString(R.string.cloud_tts_no_test_voice))
            val file = File(application.cacheDir, "cloud_tts_preview/${engine.id.hashCode()}.audio")
            val request = CloudTtsSynthesisRequest(
                text = application.getString(R.string.cloud_tts_connection_test_text),
                voiceId = voice.id,
            )
            check(synthesizer.synthesize(engine, request, file)) {
                application.getString(R.string.cloud_tts_no_audio)
            }
        }.onSuccess { toast(application.getString(R.string.cloud_tts_connection_success)) }
            .onFailure { if (it is CancellationException) throw it else showError(formatError(it)) }
        _uiState.update { it.copy(testing = false) }
    }

    private fun preview() {
        val editor = _uiState.value.voiceEditor ?: return
        previewWith(editor)
    }

    /** 列表行上的试听按钮：拿这一行音色自己的参数合成一句，不碰编辑弹窗。 */
    private fun previewVoice(id: String, text: String? = null) {
        val voice = voices.firstOrNull { it.id == id } ?: return
        val engine = _uiState.value.availableEngines.firstOrNull {
            it.engineType == voice.engineType && it.engineId == voice.engineId
        } ?: return toast(application.getString(R.string.cloud_tts_voice_engine_unavailable))
        previewWith(voiceEditorOf(voice, engine.title), text)
    }

    private fun previewWith(editor: TtsVoicePresetEditorUi, textOverride: String? = null) =
        viewModelScope.launch {
        if (editor.voiceId.isBlank()) {
            return@launch toast(application.getString(R.string.cloud_tts_select_voice_first))
        }
        _uiState.update { it.copy(testing = true) }
        val draft = textOverride?.takeIf { it.isNotBlank() }
        try {
            runCatching {
                val file = File(application.cacheDir, "cloud_tts_preview/${editor.engineId.hashCode()}.audio")
                if (editor.engineType == ReadAloudVoice.ENGINE_SYSTEM) {
                    check(systemSynthesizer.synthesize(
                        engine = editor.engineId,
                        voiceName = editor.voiceId,
                        text = draft ?: previewText(
                            application.getString(R.string.system_tts_preview_text)
                        ),
                        output = file,
                        speechRate = editor.speed.toFloatOrNull() ?: 1f,
                    )) { application.getString(R.string.system_tts_preview_failed) }
                } else if (editor.engineType == ReadAloudVoice.ENGINE_HTTP) {
                    val original = voices.firstOrNull { it.id == editor.editingVoiceId }
                    val tone = editor.voiceId.takeUnless { it == DEFAULT_ENGINE_VOICE_ID }.orEmpty()
                    val voice = original?.copy(speakerId = tone, displayName = editor.voiceName) ?: ReadAloudVoice(
                        id = "http-preview:${editor.engineId}:${editor.voiceId}",
                        engineType = ReadAloudVoice.ENGINE_HTTP,
                        engineId = editor.engineId,
                        speakerId = tone,
                        displayName = editor.voiceName,
                    )
                    check(httpSynthesizer.synthesize(voice, draft ?: previewText(defaultPreviewText()), file)) {
                        application.getString(R.string.cloud_tts_no_audio)
                    }
                } else {
                    val engine = engines.firstOrNull { it.id == editor.engineId }
                        ?: error(application.getString(R.string.cloud_tts_engine_missing))
                    val targetVoiceId = resolvePreviewVoiceId(
                        rawVoiceId = editor.voiceId,
                        selectedVoiceIds = editor.selectedVoiceIds,
                        provider = engine.provider,
                    )
                    val request = buildRequest(
                        editor,
                        targetVoiceId,
                        draft ?: previewText(defaultPreviewText()),
                    ) ?: return@launch
                    check(synthesizer.synthesize(engine, request, file)) {
                        application.getString(R.string.cloud_tts_no_audio)
                    }
                }
                file
            }.onSuccess { _effects.tryEmit(CloudTtsEffect.PlayPreview(it.absolutePath)) }
                .onFailure { if (it is CancellationException) throw it else showError(formatError(it)) }
        } finally {
            _uiState.update { it.copy(testing = false) }
        }
    }

    /** 试听文本：用户自定义过就用他的，没改过沿用各引擎原本的内置默认，不动官方行为。 */
    private fun previewText(default: String): String =
        readAloudSettingsGateway.currentSettings.voicePreviewText
            ?.takeIf { it.isNotBlank() }
            ?: default

    private fun savePreviewText(text: String) = viewModelScope.launch {
        val value = text.trim()
        readAloudSettingsGateway.update { it.copy(voicePreviewText = value.ifBlank { null }) }
        _uiState.update {
            it.copy(previewText = previewText(defaultPreviewText()))
        }
        toast(application.getString(R.string.cloud_tts_preview_text_saved))
    }

    private fun defaultPreviewText() =
        application.getString(R.string.cloud_tts_voice_preview_text)

    private fun buildEngine(): CloudTtsEngine? {
        val editor = _uiState.value.engineEditor ?: return null
        val provider = CloudTtsProviderType.entries.firstOrNull {
            it.storageValue == editor.provider
        } ?: return null.also { toast(application.getString(R.string.cloud_tts_select_provider)) }
        if (editor.name.isBlank()) return null.also { toast(application.getString(R.string.cloud_tts_engine_name_required)) }
        if (editor.apiKey.isBlank()) return null.also { toast(application.getString(R.string.cloud_tts_api_key_required)) }
        if (provider == CloudTtsProviderType.AwsPolly && editor.secretKey.isBlank()) {
            return null.also { toast(application.getString(R.string.cloud_tts_aws_secret_required)) }
        }
        if (provider in setOf(CloudTtsProviderType.AzureSpeech, CloudTtsProviderType.AwsPolly) &&
            editor.region.isBlank() && editor.baseUrl.isBlank()
        ) return null.also { toast(application.getString(R.string.cloud_tts_region_or_url_required)) }
        if (provider == CloudTtsProviderType.Volcengine && editor.appId.isBlank()) {
            return null.also { toast(application.getString(R.string.cloud_tts_volc_app_id_required)) }
        }
        val old = editor.editingEngineId?.let { id -> engines.firstOrNull { it.id == id } }
        val now = System.currentTimeMillis()
        val resolvedOptionsJson = if (provider in CUSTOM_VOICE_SYNC_PROVIDERS) {
            BreezeCloudTtsOptions.updateCustomVoices(
                optionsJson = editor.optionsJson.trim().ifBlank { "{}" },
                customVoicesText = editor.customVoicesText,
            )
        } else {
            editor.optionsJson.trim().ifBlank { "{}" }
        }
        return CloudTtsEngine(
            id = old?.id ?: Uuid.random().toString(),
            name = editor.name.trim(),
            provider = provider,
            baseUrl = editor.baseUrl.trim(),
            apiKey = editor.apiKey.trim(),
            secretKey = editor.secretKey.trim(),
            region = editor.region.trim(),
            appId = editor.appId.trim(),
            model = editor.model.trim(),
            optionsJson = resolvedOptionsJson,
            // 空串 / 非数字 / 越界一律按不限与上限夹断，不再沿用旧值，避免表单与库内不一致
            maxConcurrency = editor.maxConcurrency.trim().toIntOrNull()
                ?.coerceIn(0, HttpTtsSynthesisLimiter.MAX_CONCURRENCY) ?: 0,
            createdAt = old?.createdAt ?: now,
            updatedAt = now,
        )
    }

    private fun buildVoices(): VoiceBuildResult? {
        val editor = _uiState.value.voiceEditor ?: return null
        val provider = cloudProviderOf(editor.engineType, editor.engineId)
        val existingVoiceIds = voices.mapTo(mutableSetOf()) { it.id }
        if (editor.editingVoiceId == null && editor.engineType == ReadAloudVoice.ENGINE_CLOUD) {
            val selectedIds = editor.selectedVoiceIds
                .map { normalizeVoiceIdForProvider(it, provider) }
                .filter(String::isNotBlank)
                .distinct()
            if (selectedIds.size > 1) {
                val (newIds, skippedCount) = filterNewVoiceIds(
                    candidateIds = selectedIds,
                    existingVoiceIds = existingVoiceIds,
                    engineType = editor.engineType,
                    engineId = editor.engineId,
                )
                if (newIds.isEmpty()) return VoiceBuildResult(emptyList(), skippedExistingCount = skippedCount)
                val baseRequest = buildRequest(editor, newIds.first()) ?: return null
                val now = System.currentTimeMillis()
                val built = newIds.map { selectedId ->
                    buildBatchCloudVoice(
                        editor = editor,
                        provider = provider,
                        speakerId = selectedId,
                        explicitName = "",
                        baseRequest = baseRequest,
                        now = now,
                    )
                }
                return VoiceBuildResult(built, skippedExistingCount = skippedCount)
            }
            if (supportsCustomVoiceParsing(provider)) {
                val manualEntries = BreezeCloudTtsOptions.parseVoiceEntriesText(editor.voiceId)
                if (manualEntries.size > 1 || (manualEntries.size == 1 && manualEntries.single().name.isNotBlank())) {
                    val normalizedEntries = manualEntries
                        .map { it.copy(id = normalizeVoiceIdForProvider(it.id, provider)) }
                        .filter { it.id.isNotBlank() }
                        .distinctBy { it.id }
                    val (newIdList, skippedCount) = filterNewVoiceIds(
                        candidateIds = normalizedEntries.map { it.id },
                        existingVoiceIds = existingVoiceIds,
                        engineType = editor.engineType,
                        engineId = editor.engineId,
                    )
                    val newIdSet = newIdList.toSet()
                    val newEntries = normalizedEntries.filter { it.id in newIdSet }
                    if (newEntries.isEmpty()) return VoiceBuildResult(emptyList(), skippedExistingCount = skippedCount)
                    val baseRequest = buildRequest(editor, newEntries.first().id) ?: return null
                    val now = System.currentTimeMillis()
                    val built = newEntries.map { entry ->
                        buildBatchCloudVoice(
                            editor = editor,
                            provider = provider,
                            speakerId = entry.id,
                            explicitName = entry.name,
                            baseRequest = baseRequest,
                            now = now,
                        )
                    }
                    return VoiceBuildResult(built, skippedExistingCount = skippedCount)
                }
            }
        }
        return buildVoice()?.let { VoiceBuildResult(listOf(it)) }
    }

    private fun buildBatchCloudVoice(
        editor: TtsVoicePresetEditorUi,
        provider: CloudTtsProviderType?,
        speakerId: String,
        explicitName: String,
        baseRequest: CloudTtsSynthesisRequest,
        now: Long,
    ): ReadAloudVoice {
        val discovered = _uiState.value.discoveredVoices.firstOrNull {
            normalizeVoiceIdForProvider(it.id, provider) == speakerId
        }
        val id = SpeechIdentity.voiceId(editor.engineType, editor.engineId, speakerId)
        val displayName = explicitName.ifBlank {
            discovered?.label?.substringBefore(" · ").orEmpty().ifBlank { speakerId }
        }
        return ReadAloudVoice(
            id = id,
            engineType = editor.engineType,
            engineId = editor.engineId,
            speakerId = speakerId,
            displayName = displayName,
            traitsJson = GSON.toJson(CloudTtsVoiceConfig(
                locale = discovered?.locale ?: baseRequest.locale,
                instructions = baseRequest.instructions,
                automaticEmotion = editor.automaticEmotion,
                characterPersonality = editor.characterPersonality,
                thoughtPerformance = editor.thoughtPerformance,
                speed = baseRequest.speed,
                pitch = baseRequest.pitch,
                volume = baseRequest.volume,
                format = baseRequest.format,
            )),
            emotionCatalogJson = GSON.toJson(discovered?.styles.orEmpty()),
            createdAt = now,
            revision = 1L,
            updatedAt = now,
        )
    }

    private fun buildVoice(): ReadAloudVoice? {
        val editor = _uiState.value.voiceEditor ?: return null
        if (editor.voiceId.isBlank()) return null.also {
            toast(application.getString(R.string.cloud_tts_select_voice_first))
        }
        val provider = cloudProviderOf(editor.engineType, editor.engineId)
        val rawSpeakerId = editor.voiceId.takeUnless { it == DEFAULT_ENGINE_VOICE_ID }.orEmpty()
        val speakerId = normalizeVoiceIdForProvider(rawSpeakerId, provider)
        val request = if (editor.engineType == ReadAloudVoice.ENGINE_CLOUD) {
            buildRequest(editor, speakerId) ?: return null
        } else null
        val systemConfig = if (editor.engineType == ReadAloudVoice.ENGINE_SYSTEM) {
            val speechRate = editor.speed.takeIf(String::isNotBlank)?.toFloatOrNull()
            val pitch = editor.pitch.takeIf(String::isNotBlank)?.toFloatOrNull()
            if (editor.speed.isNotBlank() && speechRate == null ||
                editor.pitch.isNotBlank() && pitch == null
            ) return null.also { toast(application.getString(R.string.cloud_tts_system_params_numeric)) }
            if (speechRate != null && (!speechRate.isFinite() || speechRate !in 0.1f..4f) ||
                pitch != null && (!pitch.isFinite() || pitch !in 0.1f..4f)
            ) return null.also { toast(application.getString(R.string.cloud_tts_system_params_range)) }
            SystemTtsVoiceConfig(speechRate = speechRate, pitch = pitch)
        } else null
        val now = System.currentTimeMillis()
        val id = SpeechIdentity.voiceId(editor.engineType, editor.engineId, speakerId)
        val old = editor.editingVoiceId?.let { editingId -> voices.firstOrNull { it.id == editingId } }
            ?: voices.firstOrNull { it.id == id }
        return ReadAloudVoice(
            id = id,
            engineType = editor.engineType,
            engineId = editor.engineId,
            speakerId = speakerId.trim(),
            displayName = editor.voiceName.trim().ifBlank { engineName(editor.engineType, editor.engineId) },
            traitsJson = request?.let { value -> GSON.toJson(CloudTtsVoiceConfig(
                locale = value.locale,
                style = value.style,
                role = value.role,
                instructions = value.instructions,
                automaticEmotion = editor.automaticEmotion,
                characterPersonality = editor.characterPersonality,
                thoughtPerformance = editor.thoughtPerformance,
                speed = value.speed,
                pitch = value.pitch,
                volume = value.volume,
                format = value.format,
            )) } ?: systemConfig?.let(GSON::toJson) ?: "{}",
            emotionCatalogJson = GSON.toJson(
                _uiState.value.discoveredVoices.firstOrNull {
                    normalizeVoiceIdForProvider(it.id, provider) == speakerId
                }?.styles.orEmpty()
            ),
            managedBy = old?.managedBy ?: ReadAloudVoice.MANAGED_BY_USER,
            enabled = old?.enabled ?: true,
            available = old?.available ?: true,
            excluded = old?.excluded ?: false,
            createdAt = old?.createdAt ?: now,
            revision = (old?.revision ?: 0L) + 1L,
            updatedAt = now,
        )
    }

    private fun buildRequest(
        editor: TtsVoicePresetEditorUi,
        voiceId: String,
        text: String = previewText(defaultPreviewText()),
    ): CloudTtsSynthesisRequest? {
        val speed = editor.speed.toFloatOrNull()
        val pitch = editor.pitch.toFloatOrNull()
        val volume = editor.volume.toFloatOrNull()
        if (speed == null || pitch == null || volume == null) {
            toast(application.getString(R.string.cloud_tts_numeric_voice_parameters))
            return null
        }
        val provider = cloudProviderOf(editor.engineType, editor.engineId)
        return CloudTtsSynthesisRequest(
            text = text,
            voiceId = normalizeVoiceIdForProvider(voiceId, provider),
            locale = editor.locale,
            style = editor.style,
            role = editor.role,
            instructions = editor.instructions,
            speed = speed,
            pitch = pitch,
            volume = volume,
            format = editor.format.ifBlank { "mp3" },
        )
    }

    private fun cloudProviderOf(engineType: String, engineId: String): CloudTtsProviderType? =
        if (engineType == ReadAloudVoice.ENGINE_CLOUD) {
            engines.firstOrNull { it.id == engineId }?.provider
        } else {
            null
        }

    private fun engineOptions(): kotlinx.collections.immutable.ImmutableList<TtsEngineOptionUi> =
        buildList {
            addAll(systemEngines.map { engine ->
                TtsEngineOptionUi(
                    engineType = ReadAloudVoice.ENGINE_SYSTEM,
                    engineId = engine.sourceId,
                    title = engine.displayName,
                    summary = application.getString(R.string.cloud_tts_system_engine_summary, engine.providerName),
                    catalogHint = application.getString(R.string.cloud_tts_system_catalog_hint),
                )
            })
            addAll(engines.map { engine ->
                TtsEngineOptionUi(
                    engineType = ReadAloudVoice.ENGINE_CLOUD,
                    engineId = engine.id,
                    title = engine.name,
                    summary = application.getString(R.string.cloud_tts_cloud_engine_summary, engine.provider.profile.displayName),
                    catalogHint = when (engine.provider.profile.voiceCatalogType) {
                        CloudTtsVoiceCatalogType.BuiltIn -> application.getString(R.string.cloud_tts_builtin_catalog)
                        CloudTtsVoiceCatalogType.Remote -> application.getString(R.string.cloud_tts_remote_catalog)
                        CloudTtsVoiceCatalogType.Partial -> application.getString(R.string.cloud_tts_partial_catalog)
                    },
                    remoteCatalog = engine.provider.profile.voiceCatalogType ==
                        CloudTtsVoiceCatalogType.Remote,
                )
            })
            addAll(httpEngines.map { engine ->
                TtsEngineOptionUi(
                    engineType = ReadAloudVoice.ENGINE_HTTP,
                    engineId = engine.sourceId,
                    title = engine.displayName,
                    summary = application.getString(R.string.cloud_tts_http_engine_summary),
                    catalogHint = application.getString(R.string.cloud_tts_http_catalog_hint),
                )
            })
        }.toImmutableList()

    private fun engineName(engineType: String, engineId: String): String = when (engineType) {
        // 系统音色的 engineId 有两种写法：目录同步存裸包名，「发现音色」存 system:包名
        ReadAloudVoice.ENGINE_SYSTEM -> systemEngines.firstOrNull {
            it.sourceId == engineId || it.id == engineId
        }?.displayName ?: engineId
        ReadAloudVoice.ENGINE_CLOUD -> engines.firstOrNull { it.id == engineId }?.name ?: engineId
        ReadAloudVoice.ENGINE_HTTP -> httpEngines.firstOrNull {
            it.sourceId == engineId
        }?.displayName ?: engineId
        else -> engineId
    }

    private fun defaultFormat(engineType: String, engineId: String): String =
        if (engineType == ReadAloudVoice.ENGINE_CLOUD) {
            engines.firstOrNull { it.id == engineId }
                ?.provider?.profile?.audioFormats?.firstOrNull().orEmpty().ifBlank { "mp3" }
        } else {
            ""
        }

    private fun formatOptions(
        engineType: String,
        engineId: String,
    ): kotlinx.collections.immutable.ImmutableList<String> =
        if (engineType == ReadAloudVoice.ENGINE_CLOUD) {
            engines.firstOrNull { it.id == engineId }
                ?.provider?.profile?.audioFormats.orEmpty().toImmutableList()
        } else {
            persistentListOf()
        }

    private fun systemEngineItems() = buildList {
        add(
            TtsManagedEngineItemUi(
                engineType = ReadAloudVoice.ENGINE_SYSTEM,
                engineId = "",
                title = application.getString(R.string.system_tts),
                selected = isDefaultEngine(ReadAloudVoice.ENGINE_SYSTEM, ""),
            )
        )
        addAll(systemEngines.map { engine ->
            TtsManagedEngineItemUi(
                engineType = ReadAloudVoice.ENGINE_SYSTEM,
                engineId = engine.sourceId,
                title = engine.displayName,
                summary = engine.providerName,
                selected = isDefaultEngine(ReadAloudVoice.ENGINE_SYSTEM, engine.sourceId),
            )
        })
    }.toImmutableList()

    private fun isDefaultEngine(engineType: String, engineId: String): Boolean {
        val value = bookEngineValue ?: readAloudSettingsGateway.currentSettings.ttsEngine
        return when (engineType) {
            ReadAloudVoice.ENGINE_HTTP -> value == engineId
            ReadAloudVoice.ENGINE_CLOUD -> GSON.fromJsonObject<ReadAloudEngineSelection>(value)
                .getOrNull()?.let { it.engineType == engineType && it.engineId == engineId } == true

            ReadAloudVoice.ENGINE_SYSTEM -> if (engineId.isBlank()) {
                value.isNullOrBlank()
            } else {
                GSON.fromJsonObject<SelectItem<String>>(value).getOrNull()?.value == engineId
            }

            else -> false
        }
    }

    private fun refreshEngineSelection() {
        _uiState.update { state ->
            state.copy(
                engines = engines.map { engine ->
                    CloudTtsEngineItemUi(
                        engine.id,
                        engine.name,
                        engine.provider.profile.displayName,
                        isDefaultEngine(ReadAloudVoice.ENGINE_CLOUD, engine.id),
                    )
                }.toImmutableList(),
                systemEngines = systemEngineItems(),
                httpEngines = httpEngines.map { engine ->
                    TtsManagedEngineItemUi(
                        engineType = ReadAloudVoice.ENGINE_HTTP,
                        engineId = engine.sourceId,
                        title = engine.displayName,
                        summary = engine.providerName,
                        selected = isDefaultEngine(ReadAloudVoice.ENGINE_HTTP, engine.sourceId),
                        loginUrl = engine.loginUrl,
                    )
                }.toImmutableList(),
            )
        }
    }

    private fun setDefaultEngine(engineType: String, engineId: String) = viewModelScope.launch {
        val (value, title) = when (engineType) {
            ReadAloudVoice.ENGINE_SYSTEM -> if (engineId.isBlank()) {
                null to application.getString(R.string.system_tts)
            } else {
                val name =
                    systemEngines.firstOrNull { it.sourceId == engineId }?.displayName ?: engineId
                GSON.toJson(SelectItem(name, engineId)) to name
            }

            ReadAloudVoice.ENGINE_HTTP -> engineId to
                    (httpEngines.firstOrNull { it.sourceId == engineId }?.displayName ?: engineId)

            ReadAloudVoice.ENGINE_CLOUD -> {
                val voice = voices.firstOrNull {
                    it.engineType == engineType && it.engineId == engineId && it.enabled && it.available
                }
                    ?: return@launch toast(application.getString(R.string.cloud_tts_default_requires_voice))
                val name = engines.firstOrNull { it.id == engineId }?.name ?: engineId
                GSON.toJson(
                    ReadAloudEngineSelection(
                        engineType = engineType,
                        engineId = engineId,
                        speakerId = voice.speakerId,
                        displayName = name,
                    )
                ) to name
            }

            else -> return@launch
        }
        if (bookUrl != null) {
            _uiState.update {
                it.copy(
                    activeDialog = CloudTtsDialog.DefaultEngineScope(
                        value,
                        title
                    )
                )
            }
        } else {
            applyDefaultEngine(value, forBook = false)
        }
    }

    private fun setBookContext(value: String?) = viewModelScope.launch {
        bookUrl = value
        bookEngineValue = withContext(Dispatchers.IO) {
            value?.let(appDb.bookDao::getBook)?.getTtsEngine()
        }
        refreshEngineSelection()
    }

    private fun applyPendingDefaultEngine(forBook: Boolean) = viewModelScope.launch {
        val dialog =
            _uiState.value.activeDialog as? CloudTtsDialog.DefaultEngineScope ?: return@launch
        applyDefaultEngine(dialog.value, forBook)
    }

    private suspend fun applyDefaultEngine(value: String?, forBook: Boolean) {
        if (forBook && bookUrl != null) {
            ReadBook.book?.takeIf { it.bookUrl == bookUrl }?.setTtsEngine(value)
            withContext(Dispatchers.IO) {
                appDb.bookDao.getBook(bookUrl!!)?.let { book ->
                    book.setTtsEngine(value)
                    appDb.bookDao.update(book)
                }
            }
            bookEngineValue = value
        } else {
            ReadBook.book?.takeIf { it.bookUrl == bookUrl }?.setTtsEngine(null)
            bookUrl?.let { url ->
                withContext(Dispatchers.IO) {
                    appDb.bookDao.getBook(url)?.let { book ->
                        book.setTtsEngine(null)
                        appDb.bookDao.update(book)
                    }
                }
            }
            readAloudSettingsGateway.update { it.copy(ttsEngine = value) }
            bookEngineValue = null
        }
        ReadAloud.upReadAloudClass()
        _uiState.update { it.copy(activeDialog = null) }
        refreshEngineSelection()
        toast(application.getString(R.string.read_aloud_default_engine_updated))
    }

    private fun editHttpTts(engineId: String?) = viewModelScope.launch {
        val value = withContext(Dispatchers.IO) {
            engineId?.toLongOrNull()?.let { httpTtsRepository.findById(it) } ?: HttpTTS()
        }
        _uiState.update { it.copy(httpTtsEditor = value) }
    }

    private fun saveHttpTts(value: HttpTTS) = viewModelScope.launch {
        httpTtsRepository.insert(value)
        _uiState.update { it.copy(httpTtsEditor = null) }
        toast(application.getString(R.string.success))
    }

    private fun deleteHttpTts(engineId: String) = viewModelScope.launch {
        val id = engineId.toLongOrNull() ?: return@launch
        httpTtsRepository.deleteById(id)
        if (isDefaultEngine(ReadAloudVoice.ENGINE_HTTP, engineId)) {
            readAloudSettingsGateway.update { it.copy(ttsEngine = null) }
            ReadAloud.upReadAloudClass()
        }
    }

    private fun importHttpTtsFile(uri: Uri) = viewModelScope.launch {
        val text = withContext(Dispatchers.IO) {
            application.contentResolver.openInputStream(uri)?.bufferedReader()
                ?.use { it.readText() }
        }
        if (!text.isNullOrBlank()) importHttpTtsSource(text)
    }

    private fun importHttpTtsSource(text: String) = viewModelScope.launch {
        _uiState.update { it.copy(httpTtsImportState = BaseImportUiState.Loading) }
        runCatching {
            val source = text.trim()
            val entries = withContext(Dispatchers.IO) { parseHttpTtsSource(source) }
            httpTtsImportCatalogs = entries.associate { it.source.id to it.catalog }
            val list = entries.map { it.source }
            val items = withContext(Dispatchers.IO) {
                list.map { value ->
                    val old = httpTtsRepository.findById(value.id)
                    val status = when {
                        old == null -> ImportStatus.New
                        value.lastUpdateTime > old.lastUpdateTime -> ImportStatus.Update
                        else -> ImportStatus.Existing
                    }
                    ImportItemWrapper(
                        data = value,
                        oldData = old,
                        isSelected = status != ImportStatus.Existing,
                        status = status,
                    )
                }
            }
            if (items.isEmpty()) throw NoStackTraceException(application.getString(R.string.wrong_format))
            BaseImportUiState.Success(source, items)
        }.onSuccess { result -> _uiState.update { it.copy(httpTtsImportState = result) } }
            .onFailure { error ->
                _uiState.update {
                    it.copy(
                        httpTtsImportState = BaseImportUiState.Error(
                            error.localizedMessage ?: application.getString(R.string.wrong_format)
                        )
                    )
                }
            }
    }

    /** 解析出来的源 + 它自带的目录。目录只在导入这一次流程里用，不写回源行。 */
    private data class HttpTtsImportEntry(
        val source: HttpTTS,
        val catalog: HttpTtsCatalogDraft,
    )

    private suspend fun parseHttpTtsSource(text: String): List<HttpTtsImportEntry> = when {
        text.isHttpTtsImportUri() -> Uri.parse(text).getQueryParameter("src")
            ?.let { parseHttpTtsSource(it) }
            ?: throw NoStackTraceException(application.getString(R.string.wrong_format))

        text.isJsonObject() -> listOf(
            HttpTtsImportEntry(
                source = HttpTTS.fromJson(text).getOrThrow(),
                catalog = HttpTtsCatalogParser.parse(text),
            )
        )

        text.isJsonArray() -> {
            val sources = HttpTTS.fromJsonArray(text).getOrThrow()
            val drafts = HttpTtsCatalogParser.parseList(text)
            sources.mapIndexed { index, source ->
                HttpTtsImportEntry(
                    source = source,
                    catalog = drafts.getOrElse(index) { HttpTtsCatalogDraft() },
                )
            }
        }

        text.isDataUrl() -> {
            val data = AppPattern.dataUriRegex.find(text)?.groupValues?.getOrNull(1)
                ?: throw NoStackTraceException(application.getString(R.string.wrong_format))
            parseHttpTtsSource(Base64.decode(data, Base64.DEFAULT).toString(Charsets.UTF_8))
        }

        text.isAbsUrl() -> parseHttpTtsSource(okHttpClient.newCallResponseBody {
            if (text.endsWith("#requestWithoutUA")) {
                url(text.substringBeforeLast("#requestWithoutUA")); header(AppConst.UA_NAME, "null")
            } else url(text)
        }.decompressed().text())

        else -> throw NoStackTraceException(application.getString(R.string.wrong_format))
    }

    private fun toggleHttpTtsImportSelection(index: Int) {
        val state =
            _uiState.value.httpTtsImportState as? BaseImportUiState.Success<HttpTTS> ?: return
        if (index !in state.items.indices) return
        val items = state.items.toMutableList()
        items[index] = items[index].copy(isSelected = !items[index].isSelected)
        _uiState.update { it.copy(httpTtsImportState = state.copy(items = items)) }
    }

    private fun toggleHttpTtsImportAll(selected: Boolean) {
        val state =
            _uiState.value.httpTtsImportState as? BaseImportUiState.Success<HttpTTS> ?: return
        _uiState.update {
            it.copy(
                httpTtsImportState = state.copy(
                items = state.items.map { item -> item.copy(isSelected = selected) }
            ))
        }
    }

    private fun updateHttpTtsImportItem(index: Int, value: HttpTTS) {
        val state =
            _uiState.value.httpTtsImportState as? BaseImportUiState.Success<HttpTTS> ?: return
        if (index !in state.items.indices) return
        val items = state.items.toMutableList()
        items[index] = items[index].copy(data = value)
        _uiState.update {
            it.copy(
                httpTtsImportState = state.copy(
                    items = items,
                    version = state.version + 1
                )
            )
        }
    }

    private fun saveImportedHttpTts() = viewModelScope.launch {
        val state = _uiState.value.httpTtsImportState as? BaseImportUiState.Success<HttpTTS>
            ?: return@launch
        val selected = state.items.filter { it.isSelected }.map { it.data }
        if (selected.isEmpty()) return@launch
        httpTtsRepository.importWithCatalogs(selected.map { source ->
            source to (httpTtsImportCatalogs[source.id] ?: HttpTtsCatalogDraft())
        })
        _uiState.update { it.copy(httpTtsImportState = BaseImportUiState.Idle) }
        toast(application.getString(R.string.success))
    }

    private fun exportHttpTtsFile(uri: Uri) = viewModelScope.launch {
        withContext(Dispatchers.IO) {
            val json = httpTtsRepository.exportJson()
            application.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) }
        }
        toast(application.getString(R.string.export_success))
    }

    private fun exportHttpTtsUrl() = viewModelScope.launch {
        val url = withContext(Dispatchers.IO) {
            uploadRepository.upload(
                "httpTTS.json",
                httpTtsRepository.exportJson(),
                "application/json"
            )
        }
        _effects.tryEmit(CloudTtsEffect.CopyText(url, application.getString(R.string.copy_url)))
    }

    private fun deleteEngine(id: String) = viewModelScope.launch {
        voices.filter { it.engineId == id }.forEach { voiceGateway.deleteVoice(it) }
        engines.firstOrNull { it.id == id }?.let { engineGateway.delete(it) }
        if (isDefaultEngine(ReadAloudVoice.ENGINE_CLOUD, id)) {
            readAloudSettingsGateway.update { it.copy(ttsEngine = null) }
            ReadAloud.upReadAloudClass()
        }
    }

    private fun requestDeleteVoice(id: String) {
        val voice = voices.firstOrNull { it.id == id && isRemovable(it) } ?: return
        _uiState.update {
            it.copy(
                activeDialog = CloudTtsDialog.DeleteVoice(
                    voice.id,
                    voice.displayName
                )
            )
        }
    }

    private fun confirmDeleteVoice() = viewModelScope.launch {
        val id = (_uiState.value.activeDialog as? CloudTtsDialog.DeleteVoice)?.id
            ?: return@launch
        deleteVoices(listOf(id))
    }

    /** 移走音色（单个与批量同一条路）：正被当作默认引擎的要一并清掉设置。 */
    private fun deleteVoices(ids: List<String>) = viewModelScope.launch {
        val doomed = voices.filter { it.id in ids && isRemovable(it) }
        val now = System.currentTimeMillis()
        // 源自带目录的音色不能真删行：删了下次导入同一个源它就又回来了。
        // 标记成「用户排除」，行留着，同步时这个标记会被保留。
        val (deleted, excluded) = doomed.partition {
            it.managedBy == ReadAloudVoice.MANAGED_BY_USER
        }
        deleted.forEach { voiceGateway.deleteVoice(it) }
        excluded.forEach { voiceGateway.upsertVoice(it.copy(excluded = true, updatedAt = now)) }
        clearDefaultEngineIfMatched(doomed)
        _uiState.update {
            it.copy(
                activeDialog = null,
                voiceBatchMode = false,
                selectedVoiceIds = persistentSetOf(),
            )
        }
    }

    private suspend fun clearDefaultEngineIfMatched(removedVoices: List<ReadAloudVoice>) {
        if (removedVoices.isEmpty()) return
        val selection = GSON.fromJsonObject<ReadAloudEngineSelection>(
            readAloudSettingsGateway.currentSettings.ttsEngine
        ).getOrNull() ?: return
        if (removedVoices.any { voice ->
                selection.engineType == voice.engineType &&
                    selection.engineId == voice.engineId &&
                    selection.speakerId == voice.speakerId
            }
        ) {
            readAloudSettingsGateway.update { it.copy(ttsEngine = null) }
            ReadAloud.upReadAloudClass()
            refreshEngineSelection()
        }
    }

    /** 把排除掉的音色放回来。行一直留着，所以能原样恢复。 */
    private fun restoreExcludedVoices() = viewModelScope.launch {
        val restored = withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val excluded = voiceGateway.getVoices().filter { it.excluded }
            excluded.forEach { voiceGateway.upsertVoice(it.copy(excluded = false, updatedAt = now)) }
            excluded.size
        }
        toast(
            if (restored == 0) {
                application.getString(R.string.cloud_tts_no_excluded_voices)
            } else {
                application.getString(R.string.cloud_tts_restored_voices, restored)
            }
        )
    }

    /**
     * 打开「添加到声音池」弹层。池列表要现读：本页不认识声音池那套缓存，
     * 顺带 ensureSeeded 一次，否则新设备上弹层里一个池都没有。
     */
    private fun openPoolPicker(ids: List<String>) = viewModelScope.launch {
        val candidates = voices.filter(::isRemovable).mapTo(mutableSetOf()) { it.id }
        val picked = ids.ifEmpty { _uiState.value.selectedVoiceIds.toList() }.filter { it in candidates }
        if (picked.isEmpty()) return@launch
        val pools = withContext(Dispatchers.IO) {
            VoicePoolStore.ensureSeeded()
            VoicePoolStore.listPools().map {
                VoicePoolOptionUi(it.id, it.name, it.groupName, it.total)
            }
        }
        _uiState.update {
            it.copy(
                poolPicker = VoicePoolPickerUi(
                    voiceIds = picked.toImmutableList(),
                    voiceLabel = voices.firstOrNull { voice ->
                        voice.id == picked.singleOrNull()
                    }?.displayName.orEmpty(),
                    pools = pools.toImmutableList(),
                )
            )
        }
    }

    /** 把弹层里那批音色加进选中的池：已有的成员不动，只报真正新增的条数。 */
    private fun addVoicesToPool(poolId: String) = viewModelScope.launch {
        val picker = _uiState.value.poolPicker ?: return@launch
        val added = withContext(Dispatchers.IO) {
            VoicePoolStore.addMembers(poolId, picker.voiceIds.toSet())
        }
        _uiState.update {
            it.copy(
                poolPicker = null,
                voiceBatchMode = false,
                selectedVoiceIds = persistentSetOf(),
            )
        }
        toast(
            if (added == 0) {
                application.getString(R.string.cloud_tts_add_to_pool_none)
            } else {
                application.getString(
                    R.string.cloud_tts_added_to_pool,
                    added,
                    picker.pools.firstOrNull { it.id == poolId }?.name.orEmpty(),
                )
            }
        )
    }

    private fun toast(message: String) { _effects.tryEmit(CloudTtsEffect.ShowToast(message)) }    private fun showError(message: String) { _uiState.update { it.copy(activeDialog = CloudTtsDialog.Error(message)) } }
    private fun copyError() {
        val message = (_uiState.value.activeDialog as? CloudTtsDialog.Error)?.message ?: return
        _effects.tryEmit(
            CloudTtsEffect.CopyText(
                message,
                application.getString(R.string.cloud_tts_error_copied),
            )
        )
    }
    private fun formatError(error: Throwable): String = buildString {
        append(application.getString(R.string.cloud_tts_request_failed))
        generateSequence(error) { it.cause }.mapNotNull { cause ->
            cause.localizedMessage?.takeIf(String::isNotBlank)?.let {
                "${cause::class.java.simpleName}: $it"
            }
        }.distinct().toList().takeIf { it.isNotEmpty() }?.let {
            append("\n\n").append(it.joinToString("\nCaused by: "))
        }
    }
}

private fun String.isHttpTtsImportUri(): Boolean {
    val uri = runCatching { Uri.parse(this) }.getOrNull() ?: return false
    return uri.scheme in setOf("legado", "yuedu") &&
            uri.host == "import" && uri.path.equals("/httpTTS", ignoreCase = true)
}

private const val DEFAULT_ENGINE_VOICE_ID = "__engine_default__"
private val CUSTOM_VOICE_SYNC_PROVIDERS = setOf(
    CloudTtsProviderType.BreezeTts,
    CloudTtsProviderType.FishAudio,
)

internal data class VoiceBuildResult(
    val voicesToSave: List<ReadAloudVoice>,
    val skippedExistingCount: Int = 0,
)

internal data class CustomEngineVoiceSyncResult(
    val syncedCount: Int,
    val deletedVoices: List<ReadAloudVoice>,
)

internal fun supportsCustomVoiceParsing(provider: CloudTtsProviderType?): Boolean =
    provider in CUSTOM_VOICE_SYNC_PROVIDERS

/**
 * 能力位唯一出口：provider 声明什么，界面就渲染什么。
 * 供给端（CloudTtsAudioSynthesizer）用的是同一份声明，两边不会漂。
 * provider 为空（系统引擎、HTTP 引擎）时沿用全开放，保持原有界面。
 */
internal fun controlsOf(provider: CloudTtsProviderType?): CloudTtsControlCapabilities =
    provider?.profile?.controls ?: CloudTtsControlCapabilities(
        speed = true,
        pitch = true,
        volume = true,
        instructions = true,
    )

internal fun normalizeVoiceIdForProvider(
    rawVoiceId: String,
    provider: CloudTtsProviderType?,
): String = if (supportsCustomVoiceParsing(provider)) {
    BreezeCloudTtsOptions.normalizeVoiceIdToken(rawVoiceId)
} else {
    rawVoiceId.trim()
}

internal fun resolvePreviewVoiceId(
    rawVoiceId: String,
    selectedVoiceIds: Set<String>,
    provider: CloudTtsProviderType?,
): String = if (supportsCustomVoiceParsing(provider)) {
    BreezeCloudTtsOptions.parseVoiceEntriesText(rawVoiceId)
        .firstOrNull()?.id
        ?: selectedVoiceIds.firstOrNull()?.let(BreezeCloudTtsOptions::normalizeVoiceIdToken)
        ?: BreezeCloudTtsOptions.normalizeVoiceIdToken(rawVoiceId)
} else {
    rawVoiceId.trim().ifBlank { selectedVoiceIds.firstOrNull().orEmpty().trim() }
}

internal fun filterNewVoiceIds(
    candidateIds: List<String>,
    existingVoiceIds: Set<String>,
    engineType: String,
    engineId: String,
): Pair<List<String>, Int> {
    val newIds = candidateIds.filter { candidateId ->
        SpeechIdentity.voiceId(engineType, engineId, candidateId) !in existingVoiceIds
    }
    return newIds to (candidateIds.size - newIds.size)
}

internal suspend fun reconcileCustomEngineVoices(
    engine: CloudTtsEngine,
    customEntries: List<BreezeCustomVoiceEntry>,
    resolved: List<CloudTtsVoiceDescriptor>,
    voiceGateway: ReadAloudVoiceGateway,
    now: Long = System.currentTimeMillis(),
): CustomEngineVoiceSyncResult = voiceGateway.withTransaction {
    val existingVoices = voiceGateway.getVoices()
    val existingById = existingVoices.associateBy(ReadAloudVoice::id)
    val explicitNames = customEntries.associate { it.id to it.name }
    val defaultAudioFormat = engine.provider.profile.audioFormats.firstOrNull().orEmpty().ifBlank { "mp3" }
    val incomingIds = mutableSetOf<String>()
    // 只统计真正写入的条目；`resolved.size` 会把已存在且无变化的音色也算进去，
    // 保存引擎时就会出现「同步 N 个音色」但实际什么都没改的误报。
    var changedCount = 0

    resolved.forEach { descriptor ->
        val normalizedId = BreezeCloudTtsOptions.normalizeVoiceIdToken(descriptor.id)
        val id = SpeechIdentity.voiceId(ReadAloudVoice.ENGINE_CLOUD, engine.id, normalizedId)
        incomingIds += id
        val old = existingById[id]
        val explicitName = explicitNames[descriptor.id].orEmpty()
        if (old == null) {
            voiceGateway.upsertVoice(
                ReadAloudVoice(
                    id = id,
                    engineType = ReadAloudVoice.ENGINE_CLOUD,
                    engineId = engine.id,
                    speakerId = normalizedId,
                    displayName = descriptor.displayName.ifBlank { normalizedId },
                    traitsJson = GSON.toJson(
                        CloudTtsVoiceConfig(
                            locale = descriptor.locale,
                            format = defaultAudioFormat,
                        )
                    ),
                    emotionCatalogJson = GSON.toJson(descriptor.styles),
                    managedBy = ReadAloudVoice.MANAGED_BY_CLOUD_CUSTOM_VOICES,
                    excluded = false,
                    revision = 1L,
                    createdAt = now,
                    updatedAt = now,
                )
            )
            changedCount++
        } else {
            val updatedName = when {
                explicitName.isNotBlank() -> explicitName
                old.displayName == old.speakerId && descriptor.displayName.isNotBlank() -> descriptor.displayName
                else -> old.displayName
            }
            if (updatedName != old.displayName || !old.available) {
                voiceGateway.upsertVoice(
                    old.copy(
                        displayName = updatedName,
                        available = true,
                        revision = old.revision + 1L,
                        updatedAt = now,
                    )
                )
                changedCount++
            }
        }
    }

    val staleVoices = existingVoices.filter { voice ->
        voice.engineType == ReadAloudVoice.ENGINE_CLOUD &&
            voice.engineId == engine.id &&
            voice.managedBy == ReadAloudVoice.MANAGED_BY_CLOUD_CUSTOM_VOICES &&
            voice.id !in incomingIds
    }
    staleVoices.forEach { voiceGateway.deleteVoice(it) }
    CustomEngineVoiceSyncResult(
        syncedCount = changedCount,
        deletedVoices = staleVoices,
    )
}

/** 用户音色可删除，外部/自定义同步目录音色可排除；其他自动目录由同步维护。 */
internal fun isRemovable(voice: ReadAloudVoice): Boolean =
    voice.managedBy == ReadAloudVoice.MANAGED_BY_USER ||
        voice.managedBy == ReadAloudVoice.MANAGED_BY_HTTP_SOURCE_CATALOG ||
        voice.managedBy == ReadAloudVoice.MANAGED_BY_CLOUD_CUSTOM_VOICES

internal fun isEditable(voice: ReadAloudVoice): Boolean =
    voice.managedBy == ReadAloudVoice.MANAGED_BY_USER ||
        voice.managedBy == ReadAloudVoice.MANAGED_BY_CLOUD_CUSTOM_VOICES

internal fun toggleAllRemovableVoices(voices: List<ReadAloudVoice>, selected: Set<String>): Set<String> {
    val candidates = voices.filter(::isRemovable).mapTo(mutableSetOf()) { it.id }
    return if (selected.containsAll(candidates)) emptySet() else candidates
}
