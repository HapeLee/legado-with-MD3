package io.legado.app.model.cache

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 正文装载的请求合并：同章只发一次，等待方各自超时。
 *
 * 这些用例锁的是「打开书卡 120s」那个问题的机制——预取先发了 120s 的请求，读者进来后
 * 只能排队等它。合并之后读者带自己的 30s，到点就返回，不再被预取的超时拖住。
 */
class ChapterLoadCoordinatorTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun tearDown() {
        scope.coroutineContext[Job]?.cancel()
    }

    @Test
    fun twoWaitersOnTheSameChapterShareOneRequest() = runBlocking {
        var fetchCount = 0
        val coordinator = ChapterLoadCoordinator(scope)

        val first = async { coordinator.load(7, 2_000) { fetchCount++; delay(80); "正文" } }
        val second = async { coordinator.load(7, 2_000) { fetchCount++; delay(80); "正文" } }

        assertTrue(first.await() is ChapterLoadResult.Success)
        assertTrue(second.await() is ChapterLoadResult.Success)
        assertEquals(1, fetchCount)
    }

    /** 先到期的那个返回 Timeout，慢的那个照样拿到正文；底层请求只发一次。 */
    @Test
    fun shortDeadlineTimesOutWithoutKillingTheSharedRequest() = runBlocking {
        var fetchCount = 0
        val coordinator = ChapterLoadCoordinator(scope)

        val impatient = async { coordinator.load(3, 30) { fetchCount++; delay(150); "正文" } }
        val patient = async { coordinator.load(3, 2_000) { fetchCount++; delay(150); "正文" } }

        assertTrue(impatient.await() is ChapterLoadResult.Timeout)
        assertTrue(patient.await() is ChapterLoadResult.Success)
        assertEquals(1, fetchCount)
    }

    /** 等待方被取消（如退出阅读页）不该掐掉共享请求，后来者仍能拿到同一份结果。 */
    @Test
    fun cancellingOneWaiterKeepsTheSharedRequestAlive() = runBlocking {
        var fetchCount = 0
        val coordinator = ChapterLoadCoordinator(scope)

        val leaving = launch { coordinator.load(9, 2_000) { fetchCount++; delay(120); "正文" } }
        delay(30)
        leaving.cancel()

        val later = coordinator.load(9, 2_000) { fetchCount++; delay(120); "正文" }

        assertTrue(later is ChapterLoadResult.Success)
        assertEquals(1, fetchCount)
    }

    /** 失败要能传到等待方；下一次调用必须重新发请求，不能拿到上一次的失败。 */
    @Test
    fun failureReachesWaitersAndNextCallFetchesAgain() = runBlocking {
        var fetchCount = 0
        val coordinator = ChapterLoadCoordinator(scope)

        val failed = coordinator.load(5, 2_000) {
            fetchCount++
            error("书源挂了")
        }
        assertTrue(failed is ChapterLoadResult.Error)

        val retried = coordinator.load(5, 2_000) {
            fetchCount++
            "正文"
        }
        assertTrue(retried is ChapterLoadResult.Success)
        assertEquals(2, fetchCount)
    }
}
