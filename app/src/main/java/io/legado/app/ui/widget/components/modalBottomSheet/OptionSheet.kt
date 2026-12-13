package io.legado.app.ui.widget.components.modalBottomSheet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.card.NormalCard
import io.legado.app.ui.widget.components.icon.AppIcon
import io.legado.app.ui.widget.components.text.AppText

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OptionSheet(
    show: Boolean,
    onDismissRequest: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    /**
     * 为 true 时由本容器接管垂直滚动，并在 Mochi 引擎切到 [MochiSheetLayout.HalfScreen]
     * 避免与 Compact 默认的 MochiSheetContent 发生嵌套滚动冲突。
     * 默认保持 false + [MochiSheetLayout.Compact]，不影响现有调用方布局与行为。
     */
    scrollable: Boolean = false,
    content: @Composable RowScope.() -> Unit
) {
    AppModalBottomSheet(
        show = show,
        title = title,
        modifier = modifier,
        onDismissRequest = onDismissRequest,
        mochiLayout = if (scrollable) MochiSheetLayout.HalfScreen else MochiSheetLayout.Compact,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (scrollable) Modifier.verticalScroll(rememberScrollState())
                    else Modifier
                ),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                maxItemsInEachRow = 2
            ) {
                content()
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
fun RowScope.OptionCard(
    icon: ImageVector,
    text: String,
    description: String? = null,
    /** 非 null 时作为可选项暴露无障碍 selected 语义并呈现选中态容器色。 */
    selected: Boolean? = null,
    onClick: () -> Unit
) {
    val isSelected = selected == true
    val cardModifier = Modifier
        .weight(1f)
        .then(
            if (selected != null) {
                Modifier.semantics { this.selected = selected }
            } else {
                Modifier
            }
        )
    NormalCard(
        onClick = onClick,
        modifier = cardModifier,
        cornerRadius = 12.dp,
        containerColor = if (isSelected) {
            LegadoTheme.colorScheme.secondaryContainer
        } else {
            LegadoTheme.colorScheme.onSheetContent
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = if (description != null) 112.dp else 100.dp)
                .padding(horizontal = 8.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            AppIcon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(32.dp),
                tint = if (isSelected) {
                    LegadoTheme.colorScheme.onSecondaryContainer
                } else {
                    LegadoTheme.colorScheme.primary
                }
            )
            Spacer(modifier = Modifier.height(8.dp))
            AppText(
                text = text,
                style = LegadoTheme.typography.labelMedium,
                color = if (isSelected) {
                    LegadoTheme.colorScheme.onSecondaryContainer
                } else {
                    LegadoTheme.colorScheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            description?.let { value ->
                Spacer(modifier = Modifier.height(4.dp))
                AppText(
                    text = value,
                    style = LegadoTheme.typography.bodySmall,
                    color = if (isSelected) {
                        LegadoTheme.colorScheme.onSecondaryContainer
                    } else {
                        LegadoTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
