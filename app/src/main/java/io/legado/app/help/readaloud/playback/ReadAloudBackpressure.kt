package io.legado.app.help.readaloud.playback

/**
 * 流式朗读的下载背压：队列容量与下载并发共用同一个源（预合成并发数），
 * 只调一个会把等待转移到另一侧。
 */
internal object ReadAloudBackpressure {
    const val MAX_CONCURRENCY = 8

    /** 下载并发：与预合成并发一致。 */
    fun consumerCount(concurrency: Int): Int = concurrency.coerceIn(1, MAX_CONCURRENCY)

    /** 队列容量：两批任务在途，保证下载协程不会空等、也不会堆积整章。 */
    fun queueCapacity(concurrency: Int): Int = consumerCount(concurrency) * 2
}
