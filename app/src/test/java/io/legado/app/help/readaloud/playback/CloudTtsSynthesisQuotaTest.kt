package io.legado.app.help.readaloud.playback

import io.legado.app.domain.model.readaloud.CloudTtsEngine
import io.legado.app.domain.model.readaloud.CloudTtsProviderType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class CloudTtsSynthesisQuotaTest {
    private fun engine(id: String, limit: Int) = CloudTtsEngine(
        id = id,
        name = id,
        provider = CloudTtsProviderType.OpenAiSpeech,
        maxConcurrency = limit,
    )

    @Test
    fun `limit 2 runs two tasks and holds the third`() = runTest {
        val target = engine("q1", 2)
        val gate = CompletableDeferred<Unit>()
        val started = mutableSetOf<Int>()
        val jobs = List(3) { index ->
            async {
                CloudTtsSynthesisQuota.with(target) {
                    started += index
                    gate.await()
                    index
                }
            }
        }
        runCurrent()
        assertEquals(2, started.size)
        gate.complete(Unit)
        assertEquals(listOf(0, 1, 2), jobs.awaitAll())
    }

    @Test
    fun `zero limit means unlimited and never queues`() = runTest {
        val target = engine("q2", 0)
        val jobs = List(8) { async { CloudTtsSynthesisQuota.with(target) { 1 } } }
        assertEquals(List(8) { 1 }, jobs.awaitAll())
    }

    @Test
    fun `limit above max is clamped to 16`() = runTest {
        val target = engine("q3", 99)
        val meter = PeakMeter()
        val jobs = List(24) {
            async {
                CloudTtsSynthesisQuota.with(target) {
                    meter.enter()
                    yield()
                    meter.exit()
                }
            }
        }
        jobs.awaitAll()
        assertTrue("peak=${meter.value}", meter.value <= HttpTtsSynthesisLimiter.MAX_CONCURRENCY)
        assertTrue("peak=${meter.value}", meter.value >= 2)
    }

    @Test
    fun `exception inside block releases the permit`() = runTest {
        val target = engine("q4", 1)
        runCatching { CloudTtsSynthesisQuota.with(target) { error("boom") } }
        assertEquals("ok", CloudTtsSynthesisQuota.with(target) { "ok" })
    }

    @Test
    fun `different engines hold independent quotas`() = runTest {
        val first = engine("q5", 1)
        val second = engine("q6", 1)
        val gate = CompletableDeferred<Unit>()
        val holding = async {
            CloudTtsSynthesisQuota.with(first) { gate.await() }
        }
        runCurrent()
        assertEquals("ok", CloudTtsSynthesisQuota.with(second) { "ok" })
        gate.complete(Unit)
        holding.await()
    }

    private class PeakMeter {
        private var active = 0
        var value = 0

        fun enter() {
            synchronized(this) {
                active++
                if (active > value) value = active
            }
        }

        fun exit() {
            synchronized(this) { active-- }
        }
    }
}
