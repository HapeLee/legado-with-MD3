package io.legado.app.service

import android.support.v4.media.session.PlaybackStateCompat
import io.legado.app.constant.IntentAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 系统媒体卡片发布内容的基线（issue #2604 的延续）：
 * 章节模式只给标准跳转动作，段落模式靠两条自定义动作补上 Android 13+ 不画的切句按钮。
 */
class ReadAloudMediaSessionActionsTest {

    @Test
    fun paragraphModePublishesSentenceCustomActions() {
        val actions = readAloudMediaSessionActions(navigateByChapter = false)

        assertTrue(actions.playbackActions.has(PlaybackStateCompat.ACTION_REWIND))
        assertTrue(actions.playbackActions.has(PlaybackStateCompat.ACTION_FAST_FORWARD))
        // 声明 SKIP_TO_* 会让卡片画成 ⏭/⏮ 却执行切句（issue #2604）。
        assertFalse(actions.playbackActions.has(PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS))
        assertFalse(actions.playbackActions.has(PlaybackStateCompat.ACTION_SKIP_TO_NEXT))

        assertEquals(
            listOf(ACTION_PREV_SENTENCE, ACTION_NEXT_SENTENCE),
            actions.customActions.map { it.mediaAction },
        )
        assertEquals(
            listOf(IntentAction.prevParagraph, IntentAction.nextParagraph),
            actions.customActions.map { it.intentAction },
        )
        // 自定义动作与通知动作是两套 ID，不能互相冒充。
        assertTrue(actions.customActions.none { it.mediaAction == it.intentAction })
    }

    @Test
    fun chapterModePublishesSkipActionsWithoutCustomButtons() {
        val actions = readAloudMediaSessionActions(navigateByChapter = true)

        assertTrue(actions.playbackActions.has(PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS))
        assertTrue(actions.playbackActions.has(PlaybackStateCompat.ACTION_SKIP_TO_NEXT))
        assertTrue(!actions.playbackActions.has(PlaybackStateCompat.ACTION_REWIND))
        assertTrue(!actions.playbackActions.has(PlaybackStateCompat.ACTION_FAST_FORWARD))
        assertTrue(actions.customActions.isEmpty())
    }

    @Test
    fun baseActionsStayAvailableInBothModes() {
        val required = PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_STOP or
            PlaybackStateCompat.ACTION_SEEK_TO
        listOf(false, true).forEach { navigateByChapter ->
            val actions = readAloudMediaSessionActions(navigateByChapter)
            assertEquals(required, actions.playbackActions and required)
        }
    }

    private fun Long.has(action: Long): Boolean = this and action != 0L
}
