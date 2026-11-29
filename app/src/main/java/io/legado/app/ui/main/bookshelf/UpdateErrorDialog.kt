package io.legado.app.ui.main.bookshelf

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.theme.LegadoTheme

/**
 * 点书架封面上的「更新失败」角标后的说明与出口。
 *
 * 之前这个标记只写进 `Book.type`，没有任何界面消费：用户只知道"这本书好像没更新"，
 * 既看不到原因，也没有就地重试的入口。这里补两件事——一句最近的失败日志，和「重新更新」。
 */
@Composable
fun UpdateErrorDialog(
    bookName: String,
    reason: String?,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = LegadoTheme.colorScheme.surfaceContainer,
        title = { Text(stringResource(R.string.update_book_fail)) },
        text = {
            Column {
                Text(text = bookName, style = LegadoTheme.typography.titleSmall)
                Spacer(Modifier.height(8.dp))
                Text(
                    text = reason ?: stringResource(R.string.update_book_fail_hint),
                    style = LegadoTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onRetry) {
                Text(stringResource(R.string.retry))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}
