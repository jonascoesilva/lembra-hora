package br.com.lembrahora.ui.editor

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import br.com.lembrahora.R
import br.com.lembrahora.data.SoundType
import br.com.lembrahora.ui.theme.panelBorder

internal fun soundLabel(context: Context, type: SoundType, uri: String): String = when (type) {
    SoundType.APP -> context.getString(R.string.sound_app_default)
    SoundType.SYSTEM -> {
        val name = uri.takeIf(String::isNotEmpty)?.let {
            runCatching { RingtoneManager.getRingtone(context, Uri.parse(it))?.getTitle(context) }.getOrNull()
        }
        name ?: context.getString(R.string.sound_system)
    }
    SoundType.CUSTOM -> {
        val name = uri.takeIf(String::isNotEmpty)?.let {
            val parsed = runCatching { Uri.parse(it) }.getOrNull()
            when (parsed?.scheme) {
                "file" -> parsed.path?.let { path -> java.io.File(path).name.takeIf(String::isNotEmpty) }
                null -> null
                else -> runCatching {
                    context.contentResolver.query(parsed, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                }.getOrNull()
            }
        }
        name ?: context.getString(R.string.audio_selected)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SoundPickerSheet(
    soundType: SoundType,
    soundUri: String,
    onDismiss: () -> Unit,
    onSoundChange: (SoundType, String) -> Unit
) {
    val context = LocalContext.current
    var preview by remember { mutableStateOf<MediaPlayer?>(null) }
    var error by remember { mutableStateOf(false) }
    fun stopPreview() {
        preview?.release()
        preview = null
    }
    fun closeSheet() {
        stopPreview()
        onDismiss()
    }
    fun togglePreview() {
        if (preview != null) {
            stopPreview()
            return
        }
        val uri = soundUri.takeIf(String::isNotEmpty)?.let(Uri::parse)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        val player = MediaPlayer()
        runCatching {
            player.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
            player.setDataSource(context, uri)
            player.setOnPreparedListener { if (preview === it) it.start() }
            player.setOnCompletionListener { if (preview === it) stopPreview() }
            player.setOnErrorListener { source, _, _ ->
                if (preview === source) {
                    stopPreview()
                    error = true
                }
                true
            }
            preview = player
            error = false
            player.prepareAsync()
        }.onFailure {
            if (preview === player) stopPreview() else player.release()
            error = true
        }
    }
    DisposableEffect(Unit) { onDispose { stopPreview() } }

    val documents = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            .onSuccess { stopPreview(); error = false; onSoundChange(SoundType.CUSTOM, uri.toString()) }
            .onFailure { error = true }
    }
    val ringtones = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val uri = if (Build.VERSION.SDK_INT >= 33) {
            result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            result.data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
        }
        stopPreview()
        error = false
        onSoundChange(SoundType.SYSTEM, uri?.toString().orEmpty())
    }

    val selectedName = remember(context, soundType, soundUri) {
        when (soundType) {
            SoundType.APP -> null
            SoundType.CUSTOM -> soundLabel(context, soundType, soundUri)
            SoundType.SYSTEM -> soundLabel(context, soundType, soundUri).let { label ->
                if (label == context.getString(R.string.sound_system)) context.getString(R.string.sound_system_default)
                else label
            }
        }
    }
    val colors = MaterialTheme.colorScheme

    ModalBottomSheet(
        onDismissRequest = ::closeSheet,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        windowInsets = WindowInsets.safeDrawing,
        containerColor = colors.surfaceContainerHigh,
        contentColor = colors.onSurface
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(stringResource(R.string.sound), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = colors.surfaceContainerLow,
                border = panelBorder
            ) {
                Column(Modifier.selectableGroup()) {
                    SoundOption(
                        label = stringResource(R.string.sound_app_default),
                        selected = soundType == SoundType.APP,
                        previewActive = preview != null,
                        onPreview = ::togglePreview
                    ) {
                        stopPreview()
                        error = false
                        onSoundChange(SoundType.APP, "")
                    }
                    HorizontalDivider(color = colors.outlineVariant)
                    SoundOption(
                        label = stringResource(R.string.sound_system),
                        selected = soundType == SoundType.SYSTEM,
                        audioName = selectedName.takeIf { soundType == SoundType.SYSTEM },
                        opensPicker = true,
                        previewActive = preview != null,
                        onPreview = ::togglePreview
                    ) {
                        stopPreview()
                        val picker = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                            if (soundType == SoundType.SYSTEM && soundUri.isNotEmpty()) {
                                putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(soundUri))
                            }
                        }
                        runCatching { ringtones.launch(picker) }.onFailure { error = true }
                    }
                    HorizontalDivider(color = colors.outlineVariant)
                    SoundOption(
                        label = stringResource(R.string.choose_audio),
                        selected = soundType == SoundType.CUSTOM,
                        audioName = selectedName.takeIf { soundType == SoundType.CUSTOM },
                        opensPicker = true,
                        previewActive = preview != null,
                        onPreview = ::togglePreview
                    ) {
                        stopPreview()
                        documents.launch(arrayOf("audio/*"))
                    }
                }
            }
            if (error) Text(stringResource(R.string.sound_error), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = colors.error)
            TextButton(onClick = ::closeSheet, modifier = Modifier.heightIn(min = 48.dp).align(Alignment.End)) {
                Text(stringResource(R.string.confirm))
            }
        }
    }
}

@Composable
private fun SoundOption(
    label: String,
    selected: Boolean,
    previewActive: Boolean,
    onPreview: () -> Unit,
    audioName: String? = null,
    opensPicker: Boolean = false,
    onClick: () -> Unit
) {
    val secondaryColor = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ListItem(
            headlineContent = { Text(label) },
            supportingContent = audioName?.let {
                {
                    Text(it, color = secondaryColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            },
            leadingContent = { RadioButton(selected, onClick = null) },
            trailingContent = if (opensPicker) {
                { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = secondaryColor) }
            } else null,
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier.weight(1f).selectable(selected, role = Role.RadioButton, onClick = onClick)
        )
        if (selected) {
            IconButton(onClick = onPreview, modifier = Modifier.padding(end = 8.dp).sizeIn(
                minWidth = 48.dp, minHeight = 48.dp
            )) {
                Icon(
                    if (previewActive) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                    contentDescription = stringResource(if (previewActive) R.string.stop else R.string.preview),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}
