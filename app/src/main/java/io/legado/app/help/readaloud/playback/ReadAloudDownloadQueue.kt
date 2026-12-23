package io.legado.app.help.readaloud.playback

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * 流式朗读的下载队列：容量与消费者数共用同一个源（见 [ReadAloudBackpressure]）。
 *
 * 从 `HttpReadAloudService.downloadAndPlayAudiosStream` 抽出，行为不变：
 * 消费者挂在调用方作用域上，下载任务取消时随作用域一起退出；单条下载失败只记日志，
 * 不拖垮同章其余句子。抽出的目的是让「有界、并发消费、取消释放」能在协程级被断言，
 * 而不是只在服务里靠人肉观察。
 */
internal object ReadAloudDownloadQueue {

    fun <T> open(
        scope: CoroutineScope,
        concurrency: Int,
        onError: (Exception) -> Unit,
        consume: suspend (T) -> Unit,
    ): Channel<T> {
        val channel = Channel<T>(capacity = ReadAloudBackpressure.queueCapacity(concurrency))
        repeat(ReadAloudBackpressure.consumerCount(concurrency)) {
            scope.launch {
                for (item in channel) {
                    try {
                        consume(item)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        onError(error)
                    }
                }
            }
        }
        return channel
    }
}