package io.legado.app.help.readaloud.playback

import java.io.File
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SpeakFilePublisherTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun publisher(dir: File = folder.root) = SpeakFilePublisher { dir }

    @Test
    fun `每次创建的临时文件路径都不同`() {
        val publisher = publisher()
        val parts = (1..8).map { publisher.createPart() }
        assertTrue(parts.map { it.absolutePath }.distinct().size == 8)
        assertTrue(parts.all { it.parentFile == folder.root })
        assertTrue(parts.all { it.name.endsWith(".part") })
        assertTrue(parts.all { it.exists() })
    }

    @Test
    fun `目录不存在时会先建出来`() {
        val nested = File(folder.root, "httpTTS")
        val publisher = publisher(nested)
        val part = publisher.createPart()
        assertTrue(nested.isDirectory)
        assertTrue(part.exists())
    }

    @Test
    fun `零字节临时文件提交失败且不留正式名`() {
        val publisher = publisher()
        val name = "empty"
        val part = publisher.createPart()
        assertFalse(publisher.commit(name, part))
        assertFalse(publisher.target(name).exists())
        assertFalse(part.exists())
    }

    @Test
    fun `再次提交会完整替换已有正式文件`() {
        val publisher = publisher()
        val name = "replace"
        val first = publisher.createPart().apply { writeBytes(ByteArray(10) { 1 }) }
        assertTrue(publisher.commit(name, first))
        assertEquals(10L, publisher.target(name).length())
        val second = publisher.createPart().apply { writeBytes(ByteArray(20) { 2 }) }
        assertTrue(publisher.commit(name, second))
        assertEquals(20L, publisher.target(name).length())
        assertFalse(second.exists())
    }

    @Test
    fun `并发的多份内容提交后正式名只保留完整的一份`() = runBlocking {
        val publisher = publisher()
        val name = "concurrent"
        val sizes = listOf(64L, 128L, 256L, 512L)
        val observed = Collections.synchronizedSet(mutableSetOf<Long>())

        val sampler = launch(Dispatchers.IO) {
            withTimeoutOrNull(5_000L) {
                while (true) {
                    val target = publisher.target(name)
                    if (target.exists()) observed.add(target.length())
                    delay(1)
                }
            }
        }

        sizes.map { size ->
            async(Dispatchers.IO) {
                val part = publisher.createPart()
                part.writeBytes(ByteArray(size.toInt()) { (it % 251).toByte() })
                publisher.commit(name, part)
            }
        }.awaitAll()

        sampler.cancel()
        val target = publisher.target(name)
        assertTrue(target.isFile)
        assertTrue("最终长度应为某一份完整内容：${target.length()}", target.length() in sizes)
        val invalid = observed.filter { it !in sizes && it > 0L }.toSet()
        assertTrue("正式名下不应出现半截长度：$invalid", invalid.isEmpty())
        assertTrue(folder.root.listFiles()!!.count { it.name.endsWith(".mp3") } == 1)
        assertTrue(folder.root.listFiles()!!.count { it.name.endsWith(".part") } == 0)
    }

    @Test
    fun `同一句的锁串行执行`() = runBlocking {
        val publisher = publisher()
        val running = AtomicInteger()
        val peak = AtomicInteger()
        (1..16).map {
            async {
                publisher.withLock("same-cue") {
                    val now = running.incrementAndGet()
                    peak.updateAndGet { prev -> maxOf(prev, now) }
                    delay(5)
                    running.decrementAndGet()
                }
            }
        }.awaitAll()
        assertTrue("同一句应串行，实际峰值 ${peak.get()}", peak.get() == 1)
    }

    @Test
    fun `不同句不被同一把锁挡住`() = runBlocking {
        val publisher = publisher()
        val running = AtomicInteger()
        val peak = AtomicInteger()
        (1..8).map { index ->
            async {
                publisher.withLock("cue-$index") {
                    val now = running.incrementAndGet()
                    peak.updateAndGet { prev -> maxOf(prev, now) }
                    delay(20)
                    running.decrementAndGet()
                }
            }
        }.awaitAll()
        assertTrue("不同句应能并行，实际峰值 ${peak.get()}", peak.get() > 1)
    }
}
