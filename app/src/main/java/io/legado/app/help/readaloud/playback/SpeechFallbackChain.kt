package io.legado.app.help.readaloud.playback

import io.legado.app.domain.model.readaloud.ReadAloudVoice

/**
 * 跨引擎回落候选。
 *
 * 原来的回落只在 cue 自己的 `fallbackVoices` 里找，且 [io.legado.app.domain.model.readaloud.SpeechVoiceRouter]
 * 只认同一 `engineType`。结果是当前引擎整体不可用时（密钥失效、额度耗尽、源挂了），
 * 这一句只能变成静音占位，整段朗读靠用户手动换引擎才能继续。
 *
 * 这里只回答「下一个该用哪个音色」，不碰合成、不碰网络。
 */
object SpeechFallbackChain {

    /** 一个引擎的身份：换个音色没用，要换的是这个键。 */
    fun engineKey(voice: ReadAloudVoice): String = "${voice.engineType}:${voice.engineId}"

    /**
     * @param failedEngineKeys 本次失败已经试过的引擎键，不会再选它们
     * @param candidates 可选音色，顺序即优先级
     */
    fun next(
        failedEngineKeys: Set<String>,
        candidates: List<ReadAloudVoice>,
        isExecutable: (ReadAloudVoice) -> Boolean = { true },
    ): ReadAloudVoice? = candidates.asSequence()
        .filter { it.enabled && it.available && !it.excluded }
        .filter { engineKey(it) !in failedEngineKeys }
        .filter(isExecutable)
        .distinctBy { engineKey(it) }
        .firstOrNull()
}
