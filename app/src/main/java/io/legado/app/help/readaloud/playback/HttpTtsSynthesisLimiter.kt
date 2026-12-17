package io.legado.app.help.readaloud.playback

import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/** 每个进程共用一份。配额持续到响应流被消费/关闭，不能在收到响应头时释放。 */
class HttpTtsSynthesisLimiter {
    private class Quota {
        var active = 0
        val changes = MutableStateFlow(0L)
    }

    private val quotas = mutableMapOf<String, Quota>()

    suspend fun acquire(sourceId: String, limit: Int): Closeable {
        val quota = synchronized(quotas) { quotas.getOrPut(sourceId) { Quota() } }
        while (true) {
            val version = synchronized(quota) {
                if (quota.active < limit.coerceIn(1, MAX_CONCURRENCY)) {
                    quota.active++
                    val released = AtomicBoolean()
                    return Closeable {
                        if (released.compareAndSet(false, true)) synchronized(quota) {
                            quota.active--
                            quota.changes.value++
                        }
                    }
                }
                quota.changes.value
            }
            quota.changes.first { it != version }
        }
    }

    companion object {
        /** 单个引擎的并发上限。8 路实测可跑满（MiMo），留一倍余量给用户手动调高。 */
        const val MAX_CONCURRENCY = 16

        val shared = HttpTtsSynthesisLimiter()
    }
}
