package io.legado.app.help.readaloud.playback

import io.legado.app.domain.model.readaloud.CloudTtsEngine

/**
 * 云合成并发配额。上限取自 `CloudTtsEngine.maxConcurrency`：0 表示不限，直接放行；
 * 配额覆盖到响应字节全部拿到，异常与取消由 `use` 释放。
 */
internal object CloudTtsSynthesisQuota {
    suspend fun <T> with(engine: CloudTtsEngine, block: suspend () -> T): T {
        val limit = engine.maxConcurrency
        if (limit <= 0) return block()
        return HttpTtsSynthesisLimiter.shared.acquire("cloud:${engine.id}", limit).use { block() }
    }
}
