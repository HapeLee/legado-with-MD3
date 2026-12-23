package io.legado.app.ui.book.read.sheet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.domain.model.readaloud.PronunciationLexicon
import io.legado.app.ui.widget.components.AppTextField
import io.legado.app.ui.widget.components.alert.AppAlertDialog
import io.legado.app.ui.widget.components.button.series.MediumTonalButton

/**
 * 纠音表编辑弹窗。
 *
 * 只维护「原词 → 读法」的集合，替换发生在送读副本上（见 [PronunciationLexicon]），
 * 所以读法可以比原词长，正文坐标不受影响。
 */
@Composable
fun PronunciationSheet(
    show: Boolean,
    entries: Set<String>,
    onDismiss: () -> Unit,
    onCommit: (Set<String>) -> Unit,
) {
    // 每次重新打开都从已保存的集合起手，弹窗里点「取消」不留半截草稿
    var draft by remember(show, entries) { mutableStateOf(entries) }
    var fromText by remember(show) { mutableStateOf("") }
    var toText by remember(show) { mutableStateOf("") }

    fun addRule() {
        val from = fromText.trim()
        if (from.isEmpty()) return
        // 同词只留最后一条：输入框里改完再点「添加」等价于覆盖
        draft = draft
            .filterNot { PronunciationLexicon.Rule.parse(it)?.from == from }
            .toSet() + PronunciationLexicon.Rule.encode(from, toText.trim())
        fromText = ""
        toText = ""
    }

    AppAlertDialog(
        show = show,
        onDismissRequest = onDismiss,
        title = stringResource(R.string.read_aloud_pronunciations),
        confirmText = stringResource(R.string.confirm),
        onConfirm = { onCommit(draft) },
        dismissText = stringResource(R.string.cancel),
        onDismiss = onDismiss,
        content = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                val rules = PronunciationLexicon.compile(draft)
                if (rules.isEmpty()) {
                    Text(
                        text = stringResource(R.string.read_aloud_pronunciations_empty),
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                } else {
                    rules.forEach { rule ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            val spoken = if (rule.to.isEmpty()) {
                                stringResource(R.string.read_aloud_pronunciation_mute)
                            } else {
                                rule.to
                            }
                            Text(
                                text = "${rule.from} → $spoken",
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = {
                                    draft = draft.filterNot {
                                        PronunciationLexicon.Rule.parse(it)?.from == rule.from
                                    }.toSet()
                                },
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = stringResource(R.string.delete),
                                )
                            }
                        }
                    }
                }
                AppTextField(
                    value = fromText,
                    onValueChange = { fromText = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    label = stringResource(R.string.read_aloud_pronunciation_from),
                    singleLine = true,
                )
                AppTextField(
                    value = toText,
                    onValueChange = { toText = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    label = stringResource(R.string.read_aloud_pronunciation_to),
                    singleLine = true,
                )
                MediumTonalButton(
                    onClick = { addRule() },
                    enabled = fromText.isNotBlank(),
                    text = stringResource(R.string.read_aloud_pronunciation_add),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                )
            }
        },
    )
}
