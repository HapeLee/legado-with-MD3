package io.legado.app.help.readaloud.playback

import io.legado.app.domain.model.readaloud.ReadAloudVoice

/**
 * 音色可用性过滤。
 *
 * 引擎被卸载、停用或删除后，`read_aloud_voices` 里保存的音色仍然在，界面上也还能选，
 * 用户点一次失败一次。这里按「引擎此刻是否可用」过滤展示，但不删记录——引擎重装后
 * 音色应当恢复可用，删记录是不可逆的。
 */
internal object ReadAloudVoiceAvailability {
    const val SYSTEM_ENGINE_PREFIX = "system:"

    fun filter(
        voices: List<ReadAloudVoice>,
        cloudEngineIds: Set<String>,
        httpSourceIds: Set<String>,
        systemEngineAvailable: (String) -> Boolean,
    ): List<ReadAloudVoice> = voices.filter { voice ->
        when (voice.engineType) {
            ReadAloudVoice.ENGINE_CLOUD -> voice.engineId in cloudEngineIds
            ReadAloudVoice.ENGINE_SYSTEM -> {
                // 空包名代表系统默认引擎（ReadAloudDelegate/ReadAloudPlayerCoordinator 登记的
                // 就是 engineId=""），不是真实包名，不能拿去做 getApplicationInfo 查询。
                val pkg = voice.engineId.removePrefix(SYSTEM_ENGINE_PREFIX)
                pkg.isBlank() || systemEngineAvailable(pkg)
            }
            else -> voice.engineId in httpSourceIds
        }
    }
}
