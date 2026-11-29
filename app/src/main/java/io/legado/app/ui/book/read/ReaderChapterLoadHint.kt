package io.legado.app.ui.book.read

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.theme.LegadoTheme

/**
 * 正文装载明显偏慢或已经失败时的浮层：一句说明 +「重试」「换源」。
 *
 * 占位页仍在上方显示「正在加载第 N 章」或错误文案，这里补的是出口——书源挂起时不用干等超时，
 * 失败时也不用退出重进。位置与 [TranslationThinkingCapsule] 一致（底部居中、让开导航栏
 * 与底栏）；说明和按钮上下排，窄屏/大字号下也不会顶出屏幕。
 */
@Composable
fun ReaderChapterLoadHint(
    failed: Boolean,
    onRetry: () -> Unit,
    onChangeSource: () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 88.dp),
            shape = RoundedCornerShape(24.dp),
            color = LegadoTheme.colorScheme.surfaceContainer.copy(alpha = 0.92f),
            contentColor = LegadoTheme.colorScheme.onSurface,
            tonalElevation = 2.dp,
        ) {
            Column(
                modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(
                        if (failed) R.string.reader_chapter_load_failed
                        else R.string.reader_chapter_load_slow
                    ),
                    style = LegadoTheme.typography.labelLarge,
                    textAlign = TextAlign.Center,
                )
                Row(
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onRetry) {
                        Text(
                            text = stringResource(R.string.retry),
                            style = LegadoTheme.typography.labelLarge,
                        )
                    }
                    TextButton(onClick = onChangeSource) {
                        Text(
                            text = stringResource(R.string.change_origin),
                            style = LegadoTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
    }
}
