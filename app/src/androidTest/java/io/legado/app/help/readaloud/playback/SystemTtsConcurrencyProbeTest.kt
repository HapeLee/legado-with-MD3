package io.legado.app.help.readaloud.playback

import android.content.Context
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 切片 9 前置探针：真机并发验证，带断言，不再只写日志。
 *
 * 1. 同引擎双实例并行是否真有并发（对比顺序合成），产物必须是完整 WAV。
 * 2. **同实例双线程并发**：服务按引擎分槽，同一槽就是同一实例被并发调用，
 *    这才是锁粒度设计要回答的问题；两条都必须合成成功且互不串文件。
 * 3. 换音色后合成是否还成功：中文本地、外语本地各一次。
 * 4. 实例被一次失败污染后，切回正常音色能否恢复；不能恢复就说明槽需要重建策略。
 *
 * 环境缺失（无默认引擎/无音色表）用 Assume 显式跳过，不静默绿。
 * 执行：`adb shell am instrument -w -e class io.legado.app.help.readaloud.playback.SystemTtsConcurrencyProbeTest
 * io.legato.kazusa.debug/androidx.test.runner.AndroidJUnitRunner`，logcat 过滤 TtsProbe 留档。
 */
@RunWith(AndroidJUnit4::class)
class SystemTtsConcurrencyProbeTest {

    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val dir by lazy { File(context.cacheDir, "tts-probe").apply { mkdirs() } }

    /** 一个实例挂一个共享监听器，按 utteranceId 分发——同实例并发时不能互相覆盖监听器。 */
    private class ProbeListener : UtteranceProgressListener() {
        class Completion {
            val latch = CountDownLatch(1)

            @Volatile
            var done = false

            @Volatile
            var errorCode: Int? = null
        }

        private val completions = ConcurrentHashMap<String, Completion>()

        fun register(id: String): Completion = Completion().also { completions[id] = it }

        override fun onStart(id: String?) = Unit

        override fun onDone(id: String?) {
            id?.let { completions[it] }?.let {
                it.done = true
                it.latch.countDown()
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onError(id: String?) {
            id?.let { completions[it] }?.let {
                it.errorCode = -1
                it.latch.countDown()
            }
        }

        override fun onError(id: String?, errorCode: Int) {
            id?.let { completions[it] }?.let {
                it.errorCode = errorCode
                it.latch.countDown()
            }
        }
    }

    private data class SpeakResult(
        val done: Boolean,
        val errorCode: Int?,
        val bytes: Long,
        val riff: Boolean,
        val costMs: Long,
    )

    @Test
    fun concurrency() {
        val t1 = create()
        assumeTrue("默认引擎初始化失败，无法探针", t1 != null)
        t1!!
        val listener1 = ProbeListener()
        t1.setOnUtteranceProgressListener(listener1)
        try {
            val textA = "第一句测试文本，用来测量合成耗时。"
            val textB = "第二句测试文本，内容长度与第一句接近。"

            assertSynthesized(speak(t1, listener1, textA, "warm"), "warm")
            val seq1 = speak(t1, listener1, textA, "seq1")
            val seq2 = speak(t1, listener1, textB, "seq2")
            assertSynthesized(seq1, "seq1")
            assertSynthesized(seq2, "seq2")

            val t2 = create()
            assumeTrue("第二个实例建不起来，双实例并发无从谈起", t2 != null)
            t2!!
            val listener2 = ProbeListener()
            t2.setOnUtteranceProgressListener(listener2)
            try {
                val results = arrayOfNulls<SpeakResult>(2)
                val start = SystemClock.elapsedRealtime()
                val threads = listOf(
                    Thread { results[0] = speak(t1, listener1, textA, "par1") },
                    Thread { results[1] = speak(t2, listener2, textB, "par2") },
                )
                threads.forEach { it.start() }
                threads.forEach { it.join(70_000) }
                val parallel = SystemClock.elapsedRealtime() - start
                assertSynthesized(results[0]!!, "par1")
                assertSynthesized(results[1]!!, "par2")
                Log.i(
                    TAG,
                    "双实例并发: 顺序=${seq1.costMs}+${seq2.costMs}=${seq1.costMs + seq2.costMs}ms 并行=$parallel ms",
                )
            } finally {
                shutdown(t2)
            }

            // 同实例双线程：服务按引擎分槽后的真实形态。断言两条都成功、文件互不串。
            val sameResults = arrayOfNulls<SpeakResult>(2)
            val sameStart = SystemClock.elapsedRealtime()
            val sameThreads = listOf(
                Thread { sameResults[0] = speak(t1, listener1, textA, "same1") },
                Thread { sameResults[1] = speak(t1, listener1, textB, "same2") },
            )
            sameThreads.forEach { it.start() }
            sameThreads.forEach { it.join(70_000) }
            val sameCost = SystemClock.elapsedRealtime() - sameStart
            assertSynthesized(sameResults[0]!!, "same1")
            assertSynthesized(sameResults[1]!!, "same2")
            Log.i(TAG, "同实例并发: 两条均成功 总耗时=$sameCost ms")
            Log.i(TAG, "PHASE1_DONE")
        } finally {
            shutdown(t1)
        }
    }

    @Test
    fun voiceSwitch() {
        val voices = voicesOf()
        assumeTrue("读不到音色表，无法探针", voices != null)
        voices!!
        val zhLocal = voices.firstOrNull { it.locale.language == "zh" && it.name.endsWith("-local") }
        val zhAny = voices.firstOrNull { it.locale.language == "zh" }
        val foreignLocal = voices.firstOrNull { it.locale.language == "en" && it.name.endsWith("-local") }
        Log.i(TAG, "中文本地=$zhLocal 中文任一=$zhAny 英文本地=$foreignLocal")

        val text = "切音色后的合成测试。"

        val a = create()
        assumeTrue("实例建不起来", a != null)
        a!!
        val listenerA = ProbeListener()
        a.setOnUtteranceProgressListener(listenerA)
        try {
            assertSynthesized(speak(a, listenerA, text, "v-default"), "v-default")
            zhLocal?.let {
                val ok = a.setVoice(it)
                Log.i(TAG, "A setVoice(${it.name})=$ok")
                assertSynthesized(speak(a, listenerA, text, "v-zh-local"), "v-zh-local")
            }
            foreignLocal?.let {
                val ok = a.setVoice(it)
                Log.i(TAG, "A setVoice(${it.name}) 外语=$ok")
                assertSynthesized(speak(a, listenerA, text, "v-en-local"), "v-en-local")
            }
            zhLocal?.let {
                val ok = a.setVoice(it)
                Log.i(TAG, "A 切回中文 local=$ok")
                assertSynthesized(speak(a, listenerA, text, "v-zh-back"), "v-zh-back")
            }
        } finally {
            shutdown(a)
        }

        // 新实例：先设 network 音色（可能失败），再切回 local，验证实例是否被污染
        val b = create()
        assumeTrue("实例建不起来", b != null)
        b!!
        val listenerB = ProbeListener()
        b.setOnUtteranceProgressListener(listenerB)
        try {
            val network = voices.firstOrNull { it.name.endsWith("-network") && it.locale.language == "zh" }
            if (network != null) {
                b.setVoice(network)
                val networkResult = speak(b, listenerB, text, "v-network")
                Log.i(
                    TAG,
                    "B network 音色合成 done=${networkResult.done} err=${networkResult.errorCode} bytes=${networkResult.bytes}",
                )
                zhLocal?.let {
                    val ok = b.setVoice(it)
                    Log.i(TAG, "B 失败后切回 ${it.name}=$ok")
                    assertSynthesized(speak(b, listenerB, text, "v-after-fail"), "v-after-fail(污染恢复)")
                }
            } else {
                Log.i(TAG, "无中文 network 音色，跳过污染恢复阶段")
            }
            Log.i(TAG, "PHASE2_DONE")
        } finally {
            shutdown(b)
        }
    }

    private fun assertSynthesized(result: SpeakResult, tag: String) {
        assertTrue("$tag 未在超时内完成", result.done)
        assertNull("$tag onError(${result.errorCode})", result.errorCode)
        assertTrue("$tag 产物过小(${result.bytes}B)，不是有效音频", result.bytes > 44)
        assertTrue("$tag 产物不是 RIFF/WAV 头", result.riff)
    }

    private fun voicesOf(): List<Voice>? {
        val t = create() ?: return null
        val voices = runCatching { t.voices }.getOrNull()?.toList()
        Log.i(TAG, "音色总数=${voices?.size}")
        shutdown(t)
        return voices
    }

    private fun create(): TextToSpeech? = runBlocking {
        withTimeoutOrNull(15_000) {
            withContext(Dispatchers.Main.immediate) {
                suspendCancellableCoroutine { continuation ->
                    lateinit var created: TextToSpeech
                    val listener = TextToSpeech.OnInitListener { status ->
                        if (!continuation.isActive) return@OnInitListener
                        if (status == TextToSpeech.SUCCESS) {
                            continuation.resume(created)
                        } else {
                            runCatching { created.shutdown() }
                            continuation.resume(null)
                        }
                    }
                    created = TextToSpeech(context, listener)
                }
            }
        }
    }

    private fun speak(tts: TextToSpeech, listener: ProbeListener, text: String, tag: String): SpeakResult {
        val start = SystemClock.elapsedRealtime()
        val utteranceId = "probe-$tag-${System.nanoTime()}"
        val completion = listener.register(utteranceId)
        val output = File(dir, "$tag.wav")
        output.delete()
        val result = tts.synthesizeToFile(text, null, output, utteranceId)
        val awaited = completion.latch.await(30, TimeUnit.SECONDS)
        val cost = SystemClock.elapsedRealtime() - start
        val bytes = output.length()
        val riff = output.exists() && output.inputStream().use { stream ->
            val head = ByteArray(4)
            stream.read(head) == 4 && head.toString(Charsets.US_ASCII) == "RIFF"
        }
        Log.i(
            TAG,
            "$tag result=$result done=${completion.done} err=${completion.errorCode} ${cost}ms ${bytes}B riff=$riff",
        )
        return SpeakResult(
            done = awaited && completion.done,
            errorCode = completion.errorCode,
            bytes = bytes,
            riff = riff,
            costMs = cost,
        )
    }

    private fun shutdown(tts: TextToSpeech) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            tts.stop()
            tts.shutdown()
        }
    }

    companion object {
        private const val TAG = "TtsProbe"
    }
}