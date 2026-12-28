package io.legado.app.ui.dict

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.legado.app.R
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.icon.AppIcon
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
import io.legado.app.ui.widget.components.text.AppText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 「应用辞典」弹层：列出设备上声明支持 ColorDict/GoldenDict 查词协议的辞典应用。
 * 选中后带着选区几何参数启动对应应用，由它自行把半屏窗口放在不遮挡选区的另一侧。
 */
@Composable
fun ExternalDictSheet(
    show: Boolean,
    word: String,
    gravity: Int?,
    height: Int?,
    width: Int?,
    onDismissRequest: () -> Unit,
) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf(emptyList<ColorDictApp>()) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(show) {
        if (show) {
            loaded = false
            apps = withContext(Dispatchers.IO) { ColorDictProtocol.queryApps(context) }
            loaded = true
        }
    }
    val geometry = if (gravity != null && height != null && width != null) {
        ColorDictGeometry(gravity, height, width)
    } else {
        null
    }

    AppModalBottomSheet(
        show = show,
        onDismissRequest = onDismissRequest,
        title = stringResource(R.string.external_dict),
    ) {
        if (!loaded) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        } else if (apps.isEmpty()) {
            AppText(
                text = stringResource(R.string.external_dict_empty),
                style = LegadoTheme.typography.bodyMedium,
                color = LegadoTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 8.dp),
            ) {
                apps.forEach { app ->
                    ExternalDictAppItem(
                        app = app,
                        onClick = {
                            val intent = ColorDictProtocol.buildSearchIntent(app, word, geometry)
                            runCatching {
                                context.startActivity(
                                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }.onFailure { error ->
                                Toast.makeText(
                                    context,
                                    error.localizedMessage
                                        ?: context.getString(R.string.external_dict_empty),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                            onDismissRequest()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ExternalDictAppItem(
    app: ColorDictApp,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (app.icon != null) {
            AsyncImage(
                model = app.icon,
                contentDescription = null,
                modifier = Modifier.size(24.dp),
            )
        } else {
            AppIcon(
                imageVector = Icons.AutoMirrored.Outlined.MenuBook,
                contentDescription = null,
                tint = LegadoTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp),
            )
        }
        AppText(
            text = app.label,
            style = LegadoTheme.typography.bodyLarge,
            maxLines = 1,
        )
    }
}
