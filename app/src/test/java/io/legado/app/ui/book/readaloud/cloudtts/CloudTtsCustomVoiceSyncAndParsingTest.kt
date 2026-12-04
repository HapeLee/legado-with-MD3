package io.legado.app.ui.book.readaloud.cloudtts

import io.legado.app.domain.gateway.ReadAloudVoiceGateway
import io.legado.app.domain.model.readaloud.BookVoiceBinding
import io.legado.app.domain.model.readaloud.CloudTtsEngine
import io.legado.app.domain.model.readaloud.CloudTtsProviderType
import io.legado.app.domain.model.readaloud.CloudTtsVoiceDescriptor
import io.legado.app.domain.model.readaloud.ReadAloudVoice
import io.legado.app.domain.model.readaloud.SpeechIdentity
import io.legado.app.help.readaloud.playback.BreezeCustomVoiceEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudTtsCustomVoiceSyncAndParsingTest {

    @Test
    fun `reconcileCustomEngineVoices inserts with cloud_custom_voices and preserves excluded flag`() = runBlocking {
        val engine = breezeEngine("engine-1")
        val excludedId = SpeechIdentity.voiceId(ReadAloudVoice.ENGINE_CLOUD, engine.id, "voc_excluded")
        val userId = SpeechIdentity.voiceId(ReadAloudVoice.ENGINE_CLOUD, engine.id, "voc_manual")
        val gateway = FakeVoiceGateway(
            mutableListOf(
                ReadAloudVoice(
                    id = excludedId,
                    engineType = ReadAloudVoice.ENGINE_CLOUD,
                    engineId = engine.id,
                    speakerId = "voc_excluded",
                    displayName = "voc_excluded",
                    managedBy = ReadAloudVoice.MANAGED_BY_CLOUD_CUSTOM_VOICES,
                    excluded = true,
                    available = true,
                ),
                ReadAloudVoice(
                    id = userId,
                    engineType = ReadAloudVoice.ENGINE_CLOUD,
                    engineId = engine.id,
                    speakerId = "voc_manual",
                    displayName = "用户自建",
                    managedBy = ReadAloudVoice.MANAGED_BY_USER,
                    excluded = false,
                ),
            ),
        )

        val result = reconcileCustomEngineVoices(
            engine = engine,
            customEntries = listOf(
                BreezeCustomVoiceEntry("voc_excluded", "新名字"),
                BreezeCustomVoiceEntry("voc_added", "新增音色"),
            ),
            resolved = listOf(
                CloudTtsVoiceDescriptor(id = "voc_excluded", displayName = "新名字"),
                CloudTtsVoiceDescriptor(id = "voc_added", displayName = "新增音色"),
            ),
            voiceGateway = gateway,
            now = 1_000L,
        )

        assertEquals(2, result.syncedCount)
        assertTrue(result.deletedVoices.isEmpty())

        val excludedAfter = gateway.voices.first { it.id == excludedId }
        assertTrue(excludedAfter.excluded)
        assertEquals("新名字", excludedAfter.displayName)

        val addedAfter = gateway.voices.first {
            it.id == SpeechIdentity.voiceId(ReadAloudVoice.ENGINE_CLOUD, engine.id, "voc_added")
        }
        assertEquals(ReadAloudVoice.MANAGED_BY_CLOUD_CUSTOM_VOICES, addedAfter.managedBy)
        assertFalse(addedAfter.excluded)

        val manualAfter = gateway.voices.first { it.id == userId }
        assertEquals(ReadAloudVoice.MANAGED_BY_USER, manualAfter.managedBy)
    }

    @Test
    fun `reconcileCustomEngineVoices removes stale synced voices without touching user or other engine voices`() = runBlocking {
        val engine1 = breezeEngine("engine-1")
        val engine2 = breezeEngine("engine-2")
        val staleSynced = ReadAloudVoice(
            id = SpeechIdentity.voiceId(ReadAloudVoice.ENGINE_CLOUD, engine1.id, "voc_old"),
            engineType = ReadAloudVoice.ENGINE_CLOUD,
            engineId = engine1.id,
            speakerId = "voc_old",
            displayName = "旧同步音色",
            managedBy = ReadAloudVoice.MANAGED_BY_CLOUD_CUSTOM_VOICES,
        )
        val keptUser = ReadAloudVoice(
            id = SpeechIdentity.voiceId(ReadAloudVoice.ENGINE_CLOUD, engine1.id, "voc_user"),
            engineType = ReadAloudVoice.ENGINE_CLOUD,
            engineId = engine1.id,
            speakerId = "voc_user",
            displayName = "手工预设",
            managedBy = ReadAloudVoice.MANAGED_BY_USER,
        )
        val otherEngineSynced = ReadAloudVoice(
            id = SpeechIdentity.voiceId(ReadAloudVoice.ENGINE_CLOUD, engine2.id, "voc_other"),
            engineType = ReadAloudVoice.ENGINE_CLOUD,
            engineId = engine2.id,
            speakerId = "voc_other",
            displayName = "其他引擎",
            managedBy = ReadAloudVoice.MANAGED_BY_CLOUD_CUSTOM_VOICES,
        )
        val gateway = FakeVoiceGateway(mutableListOf(staleSynced, keptUser, otherEngineSynced))

        val result = reconcileCustomEngineVoices(
            engine = engine1,
            customEntries = emptyList(),
            resolved = emptyList(),
            voiceGateway = gateway,
            now = 2_000L,
        )

        assertEquals(0, result.syncedCount)
        assertEquals(listOf(staleSynced.id), result.deletedVoices.map { it.id })
        assertEquals(setOf(keptUser.id, otherEngineSynced.id), gateway.voices.mapTo(mutableSetOf()) { it.id })
    }

    @Test
    fun `reconcileCustomEngineVoices does not count unchanged existing voices`() = runBlocking {
        val engine = breezeEngine("engine-1")
        val unchanged = ReadAloudVoice(
            id = SpeechIdentity.voiceId(ReadAloudVoice.ENGINE_CLOUD, engine.id, "voc_same"),
            engineType = ReadAloudVoice.ENGINE_CLOUD,
            engineId = engine.id,
            speakerId = "voc_same",
            displayName = "同名",
            managedBy = ReadAloudVoice.MANAGED_BY_CLOUD_CUSTOM_VOICES,
            revision = 3L,
        )
        val gateway = FakeVoiceGateway(mutableListOf(unchanged))

        val result = reconcileCustomEngineVoices(
            engine = engine,
            customEntries = listOf(BreezeCustomVoiceEntry("voc_same", "")),
            resolved = listOf(CloudTtsVoiceDescriptor(id = "voc_same", displayName = "同名")),
            voiceGateway = gateway,
            now = 3_000L,
        )

        assertEquals(0, result.syncedCount)
        assertEquals(3L, gateway.voices.single().revision)
    }

    @Test
    fun `isRemovable and isEditable include cloud_custom_voices`() {
        val synced = ReadAloudVoice(
            id = "v1",
            engineType = ReadAloudVoice.ENGINE_CLOUD,
            engineId = "e1",
            speakerId = "voc_1",
            displayName = "Synced",
            managedBy = ReadAloudVoice.MANAGED_BY_CLOUD_CUSTOM_VOICES,
        )
        assertTrue(isRemovable(synced))
        assertTrue(isEditable(synced))
    }

    @Test
    fun `non-Breeze non-Fish providers preserve voiceId punctuation without multi-voice truncation`() {
        val rawAzureStyleId = "zh-CN:XiaoxiaoNeural,v2=test;1"
        assertEquals(
            rawAzureStyleId,
            normalizeVoiceIdForProvider(rawAzureStyleId, CloudTtsProviderType.AzureSpeech),
        )
        assertEquals(
            rawAzureStyleId,
            resolvePreviewVoiceId(rawAzureStyleId, emptySet(), CloudTtsProviderType.AzureSpeech),
        )
        assertEquals(
            "alloy:1=2",
            resolvePreviewVoiceId("alloy:1=2", emptySet(), CloudTtsProviderType.OpenAiSpeech),
        )

        assertEquals(
            "voc_m4twhy7ms5kk",
            resolvePreviewVoiceId("旁白=voc_m4twhy7ms5kk,voc_other", emptySet(), CloudTtsProviderType.BreezeTts),
        )
        assertEquals(
            "ca3007f96ae7499ab87d27ea3599956a",
            normalizeVoiceIdForProvider(
                "https://fish.audio/m/ca3007f96ae7499ab87d27ea3599956a?ref=share",
                CloudTtsProviderType.FishAudio,
            ),
        )
    }

    @Test
    fun `filterNewVoiceIds counts skipped existing presets accurately`() {
        val existingId = SpeechIdentity.voiceId(ReadAloudVoice.ENGINE_CLOUD, "e1", "voc_1")
        val existingSet = setOf(existingId)

        val (allSkipped, skippedCount1) = filterNewVoiceIds(
            candidateIds = listOf("voc_1"),
            existingVoiceIds = existingSet,
            engineType = ReadAloudVoice.ENGINE_CLOUD,
            engineId = "e1",
        )
        assertTrue(allSkipped.isEmpty())
        assertEquals(1, skippedCount1)

        val (partialNew, skippedCount2) = filterNewVoiceIds(
            candidateIds = listOf("voc_1", "voc_2", "voc_3"),
            existingVoiceIds = existingSet,
            engineType = ReadAloudVoice.ENGINE_CLOUD,
            engineId = "e1",
        )
        assertEquals(listOf("voc_2", "voc_3"), partialNew)
        assertEquals(1, skippedCount2)
    }

    private fun breezeEngine(id: String) = CloudTtsEngine(
        id = id,
        name = "Breeze",
        provider = CloudTtsProviderType.BreezeTts,
        apiKey = "key",
    )
}

private class FakeVoiceGateway(
    val voices: MutableList<ReadAloudVoice> = mutableListOf(),
) : ReadAloudVoiceGateway {
    override suspend fun <T> withTransaction(block: suspend () -> T): T = block()
    override suspend fun countExcludedVoices(): Int = voices.count { it.excluded }
    override fun observeVoices(): Flow<List<ReadAloudVoice>> = flowOf(voices)
    override suspend fun getVoices(): List<ReadAloudVoice> = voices.toList()
    override suspend fun getEnabledVoices(): List<ReadAloudVoice> =
        voices.filter { it.enabled && it.available && !it.excluded }
    override suspend fun getVoice(id: String): ReadAloudVoice? = voices.firstOrNull { it.id == id }
    override suspend fun upsertVoice(voice: ReadAloudVoice) {
        voices.removeAll { it.id == voice.id }
        voices += voice
    }
    override suspend fun deleteVoice(voice: ReadAloudVoice) {
        voices.removeAll { it.id == voice.id }
    }
    override fun observeBindings(bookUrl: String): Flow<List<BookVoiceBinding>> = flowOf(emptyList())
    override suspend fun getBindings(bookUrl: String): List<BookVoiceBinding> = emptyList()
    override suspend fun getBinding(
        bookUrl: String,
        subjectType: String,
        subjectId: String,
    ): BookVoiceBinding? = null
    override suspend fun upsertBinding(binding: BookVoiceBinding) = Unit
    override suspend fun deleteBinding(binding: BookVoiceBinding) = Unit
}
