package io.legado.app.help.readaloud.playback

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 下载队列的服务级行为（切片 8 的测试落点）：
 * 有界容量、多消费者并发上限、取消时生产者与消费者一起退出、单条失败不拖垮整章。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReadAloudDownloadQueueTest {

    @Test fun `队列有界：容量加消费者在途数占满后生产者挂起`() = runTest(UnconfinedTestDispatcher()) {
        val concurrency = 2
        val gate = Channel<Unit>(concurrency)
        val processed = mutableListOf<Int>()
        val queue = ReadAloudDownloadQueue.open<Int>(
            scope = this,
            concurrency = concurrency,
            onError = { error(it) },
            consume = { gate.receive(); processed.add(it) },
        )
        // 容量 2×2=4，两个消费者各持一条在途：前 6 条不挂起
        repeat(6) { queue.send(it) }
        var sent = false
        val sender = launch { queue.send(6); sent = true }
        assertFalse("占满后第 7 条必须背压挂起", sent)

        repeat(6) { gate.send(Unit) }
        sender.join()
        assertTrue(sent)
        gate.send(Unit)
        queue.close()
        advanceUntilIdle()
        assertEquals((0..6).toList(), processed.sorted())
    }

    @Test fun `多消费者并发消费且不超过设定上限`() = runTest(UnconfinedTestDispatcher()) {
        val concurrency = 3
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val processed = mutableListOf<Int>()
        val gate = Channel<Unit>(9)
        val queue = ReadAloudDownloadQueue.open<Int>(
            scope = this,
            concurrency = concurrency,
            onError = { error(it) },
            consume = { item ->
                val now = active.incrementAndGet()
                peak.accumulateAndGet(now) { a, b -> maxOf(a, b) }
                gate.receive()
                active.decrementAndGet()
                synchronized(processed) { processed.add(item) }
            },
        )
        repeat(9) { queue.send(it) }
        // 放行前恰好 3 条在途，其余在队列里等
        assertEquals(concurrency, active.get())
        repeat(9) { gate.send(Unit) }
        queue.close()
        advanceUntilIdle()
        assertEquals((0..8).toList(), processed.sorted())
        assertEquals(concurrency, peak.get())
        assertEquals(0, active.get())
    }

    @Test fun `取消后阻塞的生产者与全部消费者都退出`() = runTest(UnconfinedTestDispatcher()) {
        val concurrency = 2
        val entered = Channel<Unit>(Channel.UNLIMITED)
        val release = Channel<Unit>(concurrency)
        val finished = AtomicInteger()
        val scope = CoroutineScope(coroutineContext + Job(coroutineContext[Job]))
        val queue = ReadAloudDownloadQueue.open<Int>(
            scope = scope,
            concurrency = concurrency,
            onError = { error(it) },
            consume = {
                entered.send(Unit)
                try {
                    release.receive()
                } finally {
                    finished.incrementAndGet()
                }
            },
        )
        // 2 条在途 + 4 条占满容量，下一条 send 必然挂起
        repeat(6) { queue.send(it) }
        repeat(concurrency) { entered.receive() }
        var sent = false
        val sender = scope.launch {
            try {
                queue.send(6)
                sent = true
            } catch (_: ClosedSendChannelException) {
            }
        }
        assertFalse(sent)

        scope.cancel()
        sender.join()
        assertTrue("阻塞中的生产者必须随取消退出", sender.isCancelled)
        assertEquals("每个消费者都要走 finally 退出", concurrency, finished.get())
        assertFalse(scope.isActive)
    }

    @Test fun `单条消费失败走错误回调且不中断后续条目`() = runTest(UnconfinedTestDispatcher()) {
        val errors = mutableListOf<Throwable>()
        val processed = mutableListOf<Int>()
        val queue = ReadAloudDownloadQueue.open<Int>(
            scope = this,
            concurrency = 1,
            onError = { errors.add(it) },
            consume = { item ->
                if (item == 1) error("合成失败")
                processed.add(item)
            },
        )
        repeat(4) { queue.send(it) }
        queue.close()
        advanceUntilIdle()
        assertEquals(listOf(0, 2, 3), processed)
        assertEquals(1, errors.size)
        assertEquals("合成失败", errors.single().message)
    }
}