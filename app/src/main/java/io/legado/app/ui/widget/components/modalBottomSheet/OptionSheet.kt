package io.legado.app.ui.widget.components.modalBottomSheet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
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
    content: @Composable RowScope.() -> Unit
) {
    AppModalBottomSheet(
        show = show,
        title = title,
        modifier = modifier,
        onDismissRequest = onDismissRequest,
        // OptionSheet 自带 verticalScroll 容器；Mochi 的 Compact 会额外套 MochiSheetContent 垂直滚动，
        // 嵌套垂直滚动会触发无限高度约束崩溃，因此这里使用由调用方管理滚动的 HalfScreen 布局。
        mochiLayout = MochiSheetLayout.HalfScreen,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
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
    onClick: () -> Unit
) {
    NormalCard(
        onClick = onClick,
        modifier = Modifier
            .weight(1f)
            .height(if (description != null) 112.dp else 100.dp),
        cornerRadius = 12.dp,
        containerColor = LegadoTheme.colorScheme.onSheetContent
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            AppIcon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(32.dp),
                tint = LegadoTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(8.dp))
            AppText(
                text = text,
                style = LegadoTheme.typography.labelMedium,
                maxLines = 1
            )
            description?.let { value ->
                Spacer(modifier = Modifier.height(4.dp))
                AppText(
                    text = value,
                    style = LegadoTheme.typography.bodySmall,
                    color = LegadoTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
        }
    }
}
