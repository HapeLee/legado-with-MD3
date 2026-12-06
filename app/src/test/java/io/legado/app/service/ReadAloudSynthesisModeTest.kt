package io.legado.app.service

import io.legado.app.domain.model.readaloud.ReadAloudVoice
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadAloudSynthesisModeTest {
    @Test fun `cloud and system require files but HTTP can stream`() {
        assertTrue(needsFileSynthesis(listOf(ReadAloudVoice.ENGINE_CLOUD)))
        assertTrue(needsFileSynthesis(listOf(ReadAloudVoice.ENGINE_SYSTEM)))
        assertFalse(needsFileSynthesis(listOf(ReadAloudVoice.ENGINE_HTTP)))
        assertTrue(needsFileSynthesis(listOf(ReadAloudVoice.ENGINE_HTTP, ReadAloudVoice.ENGINE_CLOUD)))
    }
}
