package io.legado.app.ui.config.backupConfig

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.ui.widget.components.modalBottomSheet.OptionCard
import io.legado.app.ui.widget.components.modalBottomSheet.OptionSheet

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupOptionSheet(
    show: Boolean,
    onDismissRequest: () -> Unit,
    onBackupToLocal: () -> Unit,
    onBackupToNetwork: () -> Unit,
    onBackupToLocalAndNetwork: () -> Unit,
) {
    OptionSheet(
        show = show,
        onDismissRequest = onDismissRequest,
        title = stringResource(R.string.backup),
    ) {
        OptionCard(
            icon = Icons.Default.PhoneAndroid,
            text = stringResource(R.string.backup_to_local),
            description = stringResource(R.string.backup_to_local_desc),
            onClick = onBackupToLocal,
        )
        OptionCard(
            icon = Icons.Default.Cloud,
            text = stringResource(R.string.backup_to_network),
            description = stringResource(R.string.backup_to_network_desc),
            onClick = onBackupToNetwork,
        )
        OptionCard(
            icon = Icons.Default.Lan,
            text = stringResource(R.string.backup_to_local_and_network),
            description = stringResource(R.string.backup_to_both_desc),
            onClick = onBackupToLocalAndNetwork,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RestoreOptionSheet(
    show: Boolean,
    onDismissRequest: () -> Unit,
    onRestoreFromLocal: () -> Unit,
    onRestoreFromNetwork: () -> Unit,
) {
    OptionSheet(
        show = show,
        onDismissRequest = onDismissRequest,
        modifier = Modifier.heightIn(min = 220.dp, max = 320.dp),
        title = stringResource(R.string.restore_choose_source),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            maxItemsInEachRow = 2,
        ) {
            OptionCard(
                Icons.Default.PhoneAndroid,
                stringResource(R.string.backup_source_local),
                description = stringResource(R.string.restore_source_local_desc),
                onClick = onRestoreFromLocal,
            )
            OptionCard(
                Icons.Default.Cloud,
                stringResource(R.string.restore_source_webdav),
                description = stringResource(R.string.restore_source_webdav_desc),
                onClick = onRestoreFromNetwork,
            )
        }
    }
}
