package io.legado.app.data.repository

import androidx.room.withTransaction
import java.io.File
import io.legado.app.data.AppDatabase
import io.legado.app.data.entities.BgmPoolEntity
import io.legado.app.data.entities.BgmPoolGroupEntity
import io.legado.app.data.entities.BgmPoolMember
import io.legado.app.data.entities.BgmTrackEntity
import io.legado.app.data.entities.BookVoiceBindingEntity
import io.legado.app.data.entities.CastCharacter
import io.legado.app.data.entities.CloudTtsEngineEntity
import io.legado.app.data.entities.ReadAloudAudioDownload
import io.legado.app.data.entities.ReadAloudVoiceEntity
import io.legado.app.data.entities.RegexCastGroup
import io.legado.app.data.entities.RegexCastRule
import io.legado.app.data.entities.VoiceEffectPreset
import io.legado.app.data.entities.VoicePoolEntity
import io.legado.app.data.entities.VoicePoolGroupEntity
import io.legado.app.data.entities.VoicePoolMember

/**
 * 朗读配置的备份快照。
 *
 * 这些表换机后无法重建：云引擎配置（凭据不入快照，恢复时沿用本机已有值）、配音角色、
 * 池的成员关系、正则与音效预设、已下载记录。
 * 章节级派生数据（`chapter_*`、`book_character_*`）刻意不进快照——它们能由重新解析再生，
 * 进备份只会让压缩包随书增长。
 */
data class ReadAloudBackup(
    val engines: List<CloudTtsEngineEntity> = emptyList(),
    val voices: List<ReadAloudVoiceEntity> = emptyList(),
    val bindings: List<BookVoiceBindingEntity> = emptyList(),
    val castCharacters: List<CastCharacter> = emptyList(),
    val voicePools: List<VoicePoolEntity> = emptyList(),
    val voicePoolGroups: List<VoicePoolGroupEntity> = emptyList(),
    val voicePoolMembers: List<VoicePoolMember> = emptyList(),
    val bgmTracks: List<BgmTrackEntity> = emptyList(),
    val bgmPools: List<BgmPoolEntity> = emptyList(),
    val bgmPoolGroups: List<BgmPoolGroupEntity> = emptyList(),
    val bgmPoolMembers: List<BgmPoolMember> = emptyList(),
    val regexRules: List<RegexCastRule> = emptyList(),
    val regexGroups: List<RegexCastGroup> = emptyList(),
    val voiceEffects: List<VoiceEffectPreset> = emptyList(),
    val downloads: List<ReadAloudAudioDownload> = emptyList(),
) {
    companion object {
        /** 文件名常量：写出端与恢复端引用同一份，改名时不会漏掉另一边。 */
        const val FILE_ENGINES = "cloudTtsEngines.json"
        const val FILE_VOICES = "readAloudVoices.json"
        const val FILE_BINDINGS = "bookVoiceBindings.json"
        const val FILE_CAST_CHARACTERS = "castCharacters.json"
        const val FILE_VOICE_POOLS = "voicePools.json"
        const val FILE_VOICE_POOL_GROUPS = "voicePoolGroups.json"
        const val FILE_VOICE_POOL_MEMBERS = "voicePoolMembers.json"
        const val FILE_BGM_TRACKS = "bgmTracks.json"
        const val FILE_BGM_POOLS = "bgmPools.json"
        const val FILE_BGM_POOL_GROUPS = "bgmPoolGroups.json"
        const val FILE_BGM_POOL_MEMBERS = "bgmPoolMembers.json"
        const val FILE_REGEX_RULES = "regexCastRules.json"
        const val FILE_REGEX_GROUPS = "regexCastGroups.json"
        const val FILE_VOICE_EFFECTS = "voiceEffectPresets.json"
        const val FILE_DOWNLOADS = "readAloudDownloads.json"

        /** 段评气泡包目录之外的其它备份成员，恢复侧据此判断"旧备份没有这张表"。 */
        val allFileNames: List<String> = listOf(
            FILE_ENGINES, FILE_VOICES, FILE_BINDINGS, FILE_CAST_CHARACTERS,
            FILE_VOICE_POOLS, FILE_VOICE_POOL_GROUPS, FILE_VOICE_POOL_MEMBERS,
            FILE_BGM_TRACKS, FILE_BGM_POOLS, FILE_BGM_POOL_GROUPS, FILE_BGM_POOL_MEMBERS,
            FILE_REGEX_RULES, FILE_REGEX_GROUPS, FILE_VOICE_EFFECTS, FILE_DOWNLOADS,
        )
    }
}

/**
 * 朗读配置的备份写出与恢复。
 *
 * 写出与恢复必须成对：只写不读是死数据，只读不写是空导入。恢复整体落在一个事务里，
 * 中途失败回滚，不留"引擎导入了、音色没导入"的半截状态（N-07）。
 */
class ReadAloudBackupRepository(
    private val database: AppDatabase,
) {

    /**
     * 快照不携带云 TTS 凭据。
     *
     * `apiKey/secretKey` 在库里是 Android Keystore 加密的 `enc:v1:` 密文，密钥不可导出，
     * 换机后按密文写入只会得到一列无法解密的数据（读出来是空串）。明文写进备份 zip
     * 又会把密钥暴露给云端存储。所以导出时统一清空，恢复时保留本机已有凭据（同设备恢复
     * 密钥不受影响），新设备导入后引擎条目在、密钥需要用户重新填写。
     */
    suspend fun snapshot(): ReadAloudBackup = ReadAloudBackup(
        engines = database.cloudTtsEngineDao.getAll().map {
            it.copy(apiKey = "", secretKey = "")
        },
        voices = database.readAloudVoiceDao.getVoices(),
        bindings = database.readAloudVoiceDao.getAllBindings(),
        castCharacters = database.castCharacterDao.getAllGlobal(),
        voicePools = database.voicePoolDao.getAll(),
        voicePoolGroups = database.voicePoolDao.getGroups(),
        voicePoolMembers = database.voicePoolDao.getAllMembers(),
        bgmTracks = database.bgmPoolDao.getAll(),
        bgmPools = database.bgmPoolDao.getPools(),
        bgmPoolGroups = database.bgmPoolDao.getGroups(),
        bgmPoolMembers = database.bgmPoolDao.getAllMembers(),
        regexRules = database.regexCastRuleDao.all(),
        regexGroups = database.regexCastRuleDao.getGroups(),
        voiceEffects = database.voiceEffectDao.getAll(),
        downloads = database.readAloudAudioDownloadDao.all(),
    )

    /**
     * 写回快照。全部按主键忽略冲突，同一备份导入两次结果一致。
     *
     * 顺序有依赖：池与组先于成员，否则成员挂到不存在的池上。
     */
    suspend fun restore(bundle: ReadAloudBackup) = database.withTransaction {
        bundle.engines.forEach { engine ->
            // 凭据永远以本机库为准：快照里不携带凭据，旧备份里的密文（换机后无法解密）
            // 或旧版本遗留的明文都不能直接写进来。
            val local = database.cloudTtsEngineDao.get(engine.id)
            database.cloudTtsEngineDao.upsert(
                engine.copy(
                    apiKey = local?.apiKey.orEmpty(),
                    secretKey = local?.secretKey.orEmpty(),
                )
            )
        }
        if (bundle.voices.isNotEmpty()) {
            database.readAloudVoiceDao.upsertVoices(bundle.voices)
        }
        bundle.bindings.forEach { database.readAloudVoiceDao.upsertBinding(it) }
        bundle.castCharacters.forEach { database.castCharacterDao.insertIgnore(it) }

        bundle.voicePoolGroups.forEach { database.voicePoolDao.insertGroupIgnore(it) }
        bundle.voicePools.forEach { database.voicePoolDao.insertIgnore(it) }
        if (bundle.voicePoolMembers.isNotEmpty()) {
            database.voicePoolDao.insertMembers(bundle.voicePoolMembers)
        }

        bundle.bgmPoolGroups.forEach { database.bgmPoolDao.insertGroup(it) }
        bundle.bgmPools.forEach { database.bgmPoolDao.insertPool(it) }
        // 备份只带配乐元数据、不带音频文件；目标设备上文件不存在的曲目导进来也播不了，
        // 反而会在配乐库里留下点开就失败的条目。只恢复本地确有文件的曲目及其池成员。
        val localBgmTracks = bundle.bgmTracks.filter { File(it.path).isFile }
        val restoredBgmTrackIds = localBgmTracks.mapTo(mutableSetOf()) { it.id }
        localBgmTracks.forEach { database.bgmPoolDao.insert(it) }
        if (bundle.bgmPoolMembers.isNotEmpty()) {
            database.bgmPoolDao.insertMembers(
                bundle.bgmPoolMembers.filter { it.trackId in restoredBgmTrackIds }
            )
        }

        bundle.regexGroups.forEach { database.regexCastRuleDao.insertGroup(it) }
        bundle.regexRules.forEach { database.regexCastRuleDao.insert(it) }

        bundle.voiceEffects.forEach { database.voiceEffectDao.insertIgnore(it) }

        if (bundle.downloads.isNotEmpty()) {
            database.readAloudAudioDownloadDao.upsert(*bundle.downloads.toTypedArray())
        }
    }
}
