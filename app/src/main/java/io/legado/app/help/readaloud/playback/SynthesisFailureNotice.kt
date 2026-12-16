package io.legado.app.help.readaloud.playback

/**
 * 朗读失败的对外呈现。
 *
 * 合成失败时引擎会写一份静音占位顶住这一句，播放不中断，但用户听到的是「整句没了」。
 * 这里把失败变成可见的提示，并做两条防护：
 * - 同一章前几句逐句提示，之后不再刷屏；
 * - 章末给一条汇总，说明本章跳过了多少句。
 */
internal class SynthesisFailureNotice(
    private val notify: (String) -> Unit,
    private val perSentenceLimit: Int = 2,
) {
    private var failures = 0
    private var notified = 0

    @Synchronized
    fun onSentenceFailure(sentenceNumber: Int, reason: String) {
        failures++
        if (notified >= perSentenceLimit) return
        notified++
        notify("第 $sentenceNumber 句朗读失败，已跳过：$reason")
    }

    @Synchronized
    fun onChapterFinished(chapterTitle: String, totalCues: Int) {
        if (failures > notified) {
            notify("《$chapterTitle》共 ${failures} 句朗读失败（全章 $totalCues 句），已静音跳过")
        }
        failures = 0
        notified = 0
    }

    @Synchronized
    fun reset() {
        failures = 0
        notified = 0
    }
}
