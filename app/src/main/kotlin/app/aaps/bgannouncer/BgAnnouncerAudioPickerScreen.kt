package app.aaps.bgannouncer

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.Preferences

/**
 * 自定义播报音乐的选择屏：SAF 文件选择器（OpenDocument），选中后取持久化读权限并把
 * content URI 存入 [StringNonKey.BgAnnouncerAudioUri]。
 */
@Composable
fun BgAnnouncerAudioPickerScreen(
    preferences: Preferences,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    var currentUri by remember { mutableStateOf(preferences.get(StringNonKey.BgAnnouncerAudioUri)) }

    val pickLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) {
                // 个别 DocumentsProvider 不支持持久化授权：本次会话内仍可播，重启后失效，重选即可
            }
            preferences.put(StringNonKey.BgAnnouncerAudioUri, uri.toString())
            currentUri = uri.toString()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
            }
            Text(
                text = stringResource(R.string.bg_announcer_audio_picker_title),
                style = MaterialTheme.typography.titleLarge
            )
        }

        Button(
            onClick = { pickLauncher.launch(arrayOf("audio/*")) },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(stringResource(R.string.bg_announcer_pick_audio))
        }

        val uriText = currentUri
        if (uriText.isNullOrBlank()) {
            Text(stringResource(R.string.bg_announcer_audio_none), style = MaterialTheme.typography.bodyMedium)
        } else {
            val displayName = remember(uriText) { queryDisplayName(context, Uri.parse(uriText)) }
            Text(
                text = stringResource(R.string.bg_announcer_audio_selected, displayName ?: uriText),
                style = MaterialTheme.typography.bodyMedium
            )
            OutlinedButton(
                onClick = {
                    preferences.put(StringNonKey.BgAnnouncerAudioUri, "")
                    currentUri = ""
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.bg_announcer_audio_clear))
            }
        }
    }
}

private fun queryDisplayName(context: android.content.Context, uri: Uri): String? =
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }
