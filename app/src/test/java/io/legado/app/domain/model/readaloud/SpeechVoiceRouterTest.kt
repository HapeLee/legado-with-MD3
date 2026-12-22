package io.legado.app.domain.model.readaloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechVoiceRouterTest {

    @Test
    fun `empty playback queue uses selected cloud engine and speaker`() {
        val routed = SpeechVoiceRouter.route(
            cue = null,
            supportedEngineTypes = setOf(ReadAloudVoice.ENGINE_HTTP, ReadAloudVoice.ENGINE_SYSTEM, ReadAloudVoice.ENGINE_CLOUD),
            defaultRoute = SpeechEngineRoute(ReadAloudVoice.ENGINE_CLOUD, "mimo-engine", "冰糖"),
        )

        assertEquals(ReadAloudVoice.ENGINE_CLOUD, routed.voice?.engineType)
        assertEquals("mimo-engine", routed.voice?.engineId)
        assertEquals("冰糖", routed.voice?.speakerId)
        assertTrue(routed.usedFallback)
    }

    @Test
    fun `missing source skips entire voice and chooses executable fallback`() {
        val missing = voice("missing-source", ReadAloudVoice.ENGINE_HTTP).copy(speakerId = "tone-A")
        val fallback = voice("existing-source", ReadAloudVoice.ENGINE_HTTP).copy(speakerId = "tone-B")
        val routed = SpeechVoiceRouter.route(
            cue = cue(missing, listOf(fallback)),
            supportedEngineTypes = setOf(ReadAloudVoice.ENGINE_HTTP),
            defaultRoute = SpeechEngineRoute(ReadAloudVoice.ENGINE_HTTP, "default"),
            isExecutable = { it.engineId != missing.engineId },
        )
        assertEquals(fallback, routed.voice)
        assertTrue(routed.usedFallback)
    }

    @Test
    fun `uses primary voice supported by backend`() {
        val primary = voice("http-primary", ReadAloudVoice.ENGINE_HTTP)
        val routed = SpeechVoiceRouter.route(
            cue = cue(primary),
            supportedEngineTypes = setOf(ReadAloudVoice.ENGINE_HTTP),
            defaultRoute = SpeechEngineRoute(ReadAloudVoice.ENGINE_HTTP, "default"),
        )

        assertEquals(primary, routed.voice)
        assertEquals(false, routed.usedFallback)
    }

    @Test
    fun `skips incompatible and unavailable voices before fallback`() {
        val system = voice("system", ReadAloudVoice.ENGINE_SYSTEM)
        val unavailable = voice("unavailable", ReadAloudVoice.ENGINE_HTTP).copy(available = false)
        val fallback = voice("fallback", ReadAloudVoice.ENGINE_HTTP)
        val routed = SpeechVoiceRouter.route(
            cue = cue(system, listOf(unavailable, fallback)),
            supportedEngineTypes = setOf(ReadAloudVoice.ENGINE_HTTP),
            defaultRoute = SpeechEngineRoute(ReadAloudVoice.ENGINE_HTTP, "default"),
        )

        assertEquals(fallback, routed.voice)
        assertTrue(routed.usedFallback)
    }

    @Test
    fun `creates runtime route when no configured voice is executable`() {
        val routed = SpeechVoiceRouter.route(
            cue = cue(null),
            supportedEngineTypes = setOf(ReadAloudVoice.ENGINE_HTTP),
            defaultRoute = SpeechEngineRoute(ReadAloudVoice.ENGINE_HTTP, "42"),
        )

        assertEquals(ReadAloudVoice.ENGINE_HTTP, routed.voice?.engineType)
        assertEquals("42", routed.voice?.engineId)
        assertTrue(routed.usedFallback)
    }

    @Test
    fun `keeps cloud voice on mixed engine playback coordinator`() {
        val cloud = voice("cloud", ReadAloudVoice.ENGINE_CLOUD)
        val routed = SpeechVoiceRouter.route(
            cue = cue(cloud),
            supportedEngineTypes = setOf(
                ReadAloudVoice.ENGINE_HTTP,
                ReadAloudVoice.ENGINE_SYSTEM,
                ReadAloudVoice.ENGINE_CLOUD,
            ),
            defaultRoute = SpeechEngineRoute(ReadAloudVoice.ENGINE_SYSTEM, "default"),
        )

        assertEquals(ReadAloudVoice.ENGINE_CLOUD, routed.voice?.engineType)
        assertEquals(cloud, routed.voice)
    }

    private fun voice(id: String, type: String) = ReadAloudVoice(
        id = id,
        engineType = type,
        engineId = id,
        speakerId = "",
        displayName = id,
    )

    private fun cue(
        voice: ReadAloudVoice?,
        fallbacks: List<ReadAloudVoice> = emptyList(),
    ) = ReadAloudPlaybackCue(
        text = "text",
        chapterStart = 0,
        chapterEnd = 4,
        paragraphIndex = 0,
        voice = voice,
        fallbackVoices = fallbacks,
        roleType = SpeechRoleType.Narrator,
        characterId = null,
    )
}
