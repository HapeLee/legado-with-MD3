package io.legado.app.ui.widget.components.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.icon.AppIcon
import io.legado.app.ui.widget.components.text.AppText

@Composable
fun ReaderMenuActionSquare(
    icon: ImageVector,
    text: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    hasMore: Boolean = false,
    onClick: () -> Unit,
    onMoreClick: (() -> Unit)? = null,
    enabled: Boolean = true,
) {
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .alpha(if (enabled) 1f else 0.38f)
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (selected) LegadoTheme.colorScheme.secondaryContainer
                else LegadoTheme.colorScheme.surfaceContainerLow
            ),
    ) {
        // 下方“更多”条按卡片边长等比缩放，平板大卡片下保持与手机模式一致的占比。
        val moreBarHeight = if (maxWidth.value.isFinite()) {
            (maxWidth * MORE_BUTTON_HEIGHT_RATIO).coerceAtLeast(16.dp)
        } else {
            16.dp
        }
        val moreIconSize = (moreBarHeight * 0.55f).coerceIn(12.dp, 20.dp)
        Box(modifier = Modifier.fillMaxSize()) {
            // 内容按整张卡片居中，底部“更多”条叠放在下方，避免有操作条的卡片文字被挤高。
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                AppIcon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.height(8.dp))
                AppText(
                    text = text,
                    style = LegadoTheme.typography.labelSmall,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
            if (hasMore && onMoreClick != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter),
                ) {
                    HorizontalDivider(color = LegadoTheme.colorScheme.surfaceContainer)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(moreBarHeight)
                            .clickable(enabled = enabled, role = Role.Button, onClick = onMoreClick),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.ExpandMore,
                            contentDescription = stringResource(R.string.more_actions),
                            modifier = Modifier.size(moreIconSize),
                        )
                    }
                }
            }
        }
    }
}

// 手机 360dp 宽、4 列布局下卡片边长约 76dp，原“更多”条为 16dp；按此比例延续到平板。
private const val MORE_BUTTON_HEIGHT_RATIO = 16f / 76f
