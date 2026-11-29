package io.legado.app.model.cache

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeout

/**
 * 同章正文请求合并：同一个 key 只发一次，等待方各自带 deadline。
 *
 * 读者 30s 到期只结束自己这次等待（[ChapterLoadResult.Timeout]），底层请求继续为预取或朗读
 * 跑完；等它成功后读者点「重试」会直接命中缓存，不会重复联网。
 *
 * 请求必须挂在传入的 [scope] 上，不能用调用方的 scope——读者一超时就把它一起取消了。
 */
class ChapterLoadCoordinator(private val scope: CoroutineScope) {

    private val inFlight = hashMapOf<Int, Deferred<String>>()

    suspend fun load(
        key: Int,
        deadlineMs: Long,
        fetch: suspend () -> String,
    ): ChapterLoadResult {
        val job = synchronized(this) {
            inFlight.getOrPut(key) {
                scope.async {
                    try {
                        fetch()
                    } finally {
                        synchronized(this@ChapterLoadCoordinator) { inFlight.remove(key) }
                    }
                }
            }
        }
        return try {
            ChapterLoadResult.Success(withTimeout(deadlineMs) { job.await() })
        } catch (e: TimeoutCancellationException) {
            ChapterLoadResult.Timeout
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            ChapterLoadResult.Error(e)
        }
    }
}
