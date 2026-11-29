package io.legado.app.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 换源时的章内位置换算。
 *
 * 只锁数学部分：长度从哪里来（目录字数 / 已缓存正文）由调用方决定，取不到就不换算。
 */
class ChangeSourceProgressMappingTest {

    @Test
    fun sameRatioLandsAtTheSameRelativePosition() {
        assertEquals(840, remapChapterPosition(oldPos = 800, oldLen = 4000, newLen = 4200))
    }

    @Test
    fun positionBeyondOldLengthClampsToChapterEnd() {
        assertEquals(4199, remapChapterPosition(oldPos = 9999, oldLen = 4000, newLen = 4200))
    }

    @Test
    fun zeroPositionStaysAtChapterStart() {
        assertEquals(0, remapChapterPosition(oldPos = 0, oldLen = 4000, newLen = 4200))
    }

    @Test
    fun negativePositionIsTreatedAsStart() {
        assertEquals(0, remapChapterPosition(oldPos = -20, oldLen = 4000, newLen = 4200))
    }

    /** 长度拿不到时不能猜：返回 null，调用方保留原值。 */
    @Test
    fun unknownLengthReturnsNull() {
        assertNull(remapChapterPosition(oldPos = 800, oldLen = 0, newLen = 4200))
        assertNull(remapChapterPosition(oldPos = 800, oldLen = 4000, newLen = 0))
        assertNull(remapChapterPosition(oldPos = 800, oldLen = -1, newLen = 4200))
    }

    @Test
    fun emptyNewChapterCollapsesToStart() {
        assertNull(remapChapterPosition(oldPos = 9999, oldLen = 4000, newLen = 0))
    }
}
