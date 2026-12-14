package io.legado.app.help.readaloud.playback

import android.content.Context
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * 切片 9 前置探针，不是回归测试。分三步，每步用新实例，避免上一步的状态污染下一步。
 *
 * 1. 同引擎双实例并行是否真有并发（对比顺序合成）。
 * 2. 换音色后合成是否还成功：中文本地音色、外语本地音色各一次，数据写日志。
 * 3. 实例被一次失败污染后，切回正常音色能否恢复；不能恢复就说明槽需要重建策略。
 *
 * 只写日志不做断言，原文抄进 `docs/实施/切片9-设计-锁粒度.md` 第八节。
 */
@RunWith(AndroidJUnit4::class)
class SystemTtsConcurrencyProbeTest {

    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val dir by lazy { File(context.cacheDir, "tts-probe").apply { mkdirs() } }

    @Test
    fun concurrency() {
        val t1 = create() ?: return skip("默认引擎初始化失败")
        val textA = "第一句测试文本，用来测量合成耗时。"
        val textB = "第二句测试文本，内容长度与第一句接近。"

        speak(t1, textA, "warm")
        val seq1 = speak(t1, textA, "seq1")
        val seq2 = speak(t1, textB, "seq2")

        val t2 = create()
        if (t2 == null) {
            skip("第二个实例建不起来，并发无从谈起")
            shutdown(t1)
            return
        }
        val start = SystemClock.elapsedRealtime()
        val threads = listOf(
            Thread { Log.i(TAG, "par1 ${speak(t1, textA, "par1")}ms") },
            Thread { Log.i(TAG, "par2 ${speak(t2, textB, "par2")}ms") },
        )
        threads.forEach { it.start() }
        threads.forEach { it.join(70_000) }
        val parallel = SystemClock.elapsedRealtime() - start
        Log.i(TAG, "并发: 顺序=$seq1+$seq2=${seq1 + seq2}ms 并行=$parallel ms")
        shutdown(t1)
        shutdown(t2)
        Log.i(TAG, "PHASE1_DONE")
    }

    @Test
    fun voiceSwitch() {
        val voices = voicesOf() ?: return skip("读不到音色表")
        val zhLocal = voices.firstOrNull { it.locale.language == "zh" && it.name.endsWith("-local") }
        val zhAny = voices.firstOrNull { it.locale.language == "zh" }
        val foreignLocal = voices.firstOrNull { it.locale.language == "en" && it.name.endsWith("-local") }
        Log.i(TAG, "中文本地=$zhLocal 中文任一=$zhAny 英文本地=$foreignLocal")

        val text = "切音色后的合成测试。"

        val a = create() ?: return skip("实例建不起来")
        Log.i(TAG, "A 默认音色 -> ${speak(a, text, "v-default")}ms")
        zhLocal?.let {
            val ok = a.setVoice(it)
            Log.i(TAG, "A setVoice(${it.name})=$ok -> ${speak(a, text, "v-zh-local")}ms")
        }
        foreignLocal?.let {
            val ok = a.setVoice(it)
            Log.i(TAG, "A setVoice(${it.name}) 外语=$ok -> ${speak(a, text, "v-en-local")}ms")
        }
        zhLocal?.let {
            val ok = a.setVoice(it)
            Log.i(TAG, "A 切回中文 local=$ok -> ${speak(a, text, "v-zh-back")}ms")
        }
        shutdown(a)

        // 新实例：先设 network 音色失败一次，再切回 local，验证实例是否被污染
        val b = create() ?: return skip("实例建不起来")
        val network = voices.firstOrNull { it.name.endsWith("-network") && it.locale.language == "zh" }
        if (network != null) {
            Log.i(TAG, "B setVoice(${network.name}) -> ${speak(b, text, "v-network")}ms")
            zhLocal?.let {
                val ok = b.setVoice(it)
                Log.i(TAG, "B 失败后切回 ${it.name}=$ok -> ${speak(b, text, "v-after-fail")}ms")
            }
        }
        shutdown(b)
        Log.i(TAG, "PHASE2_DONE")
    }

    private fun voicesOf(): List<Voice>? {
        val t = create() ?: return null
        val voices = runCatching { t.voices }.getOrNull()?.toList()
        Log.i(TAG, "音色总数=${voices?.size}")
        shutdown(t)
        return voices
    }

    private fun skip(reason: String) {
        Log.i(TAG, "PROBE_SKIP $reason")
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

    private fun speak(tts: TextToSpeech, text: String, tag: String): Long {
        val start = SystemClock.elapsedRealtime()
        val latch = CountDownLatch(1)
        val utteranceId = "probe-$tag-${System.nanoTime()}"
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit

            override fun onDone(id: String?) {
                if (id == utteranceId) latch.countDown()
            }

            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) {
                if (id == utteranceId) {
                    Log.i(TAG, "$tag onError(无码)")
                    latch.countDown()
                }
            }

            override fun onError(id: String?, errorCode: Int) {
                if (id == utteranceId) {
                    Log.i(TAG, "$tag onError($errorCode)")
                    latch.countDown()
                }
            }
        })
        val output = File(dir, "$tag.wav")
        output.delete()
        val result = tts.synthesizeToFile(text, null, output, utteranceId)
        val done = latch.await(30, TimeUnit.SECONDS)
        val cost = SystemClock.elapsedRealtime() - start
        Log.i(TAG, "$tag result=$result done=$done ${cost}ms ${output.length()}B")
        return cost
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
