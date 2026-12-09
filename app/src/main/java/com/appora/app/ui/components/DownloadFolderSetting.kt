package com.appora.app.ui.components

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.appora.app.R
import com.appora.app.data.plist.string
import com.appora.app.data.repo.DownloadFolderInfo
import kotlinx.coroutines.launch

/**
 * The download folder, with the actions to change it. "Choose folder" opens
 * the Android folder picker; the picked folder is handed to [onPicked], which
 * keeps access to it. While a custom folder is in use, the device's Download
 * folder can be restored with [onReset].
 *
 * A folder whose access was revoked or that was deleted is reported as
 * unusable: downloads then go to the Download folder again, and this says so
 * instead of showing a location that is not used.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloadFolderSetting(
    folder: DownloadFolderInfo,
    onPicked: (Uri) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier
) {
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri -> if (uri != null) onPicked(uri) }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Outlined.FolderOpen,
                contentDescription = null,
                tint = if (folder.isCustom && !folder.isUsable) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                },
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResourceCompat(R.string.settings_download_folder),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val free = folder.freeBytes?.let { formatFileSize(it) }
                val location = when {
                    // The repository names the exact default location
                    // (Download/Appora or the Download folder itself).
                    !folder.isCustom -> folder.name.ifBlank {
                        stringResourceCompat(R.string.settings_download_folder_default)
                    }
                    folder.isUsable -> folder.name.ifBlank {
                        stringResourceCompat(R.string.settings_download_folder_default)
                    }
                    else -> folder.name
                }
                val subtitle = if (free != null) {
                    stringResourceCompat(R.string.downloads_folder_free, location, free)
                } else {
                    location
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (folder.isCustom && !folder.isUsable) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (folder.isCustom && !folder.isUsable) {
            Text(
                text = stringResourceCompat(R.string.downloads_folder_unavailable),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 4.dp),
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
        }
        // The two actions wrap onto a second line on a narrow screen instead
        // of squeezing each other.
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(start = 4.dp)
        ) {
            TextButton(onClick = { picker.launch(null) }) {
                Text(stringResourceCompat(R.string.downloads_folder_choose), maxLines = 1)
            }
            if (folder.isCustom) {
                TextButton(onClick = onReset) {
                    Text(
                        text = stringResourceCompat(R.string.downloads_folder_use_default),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
