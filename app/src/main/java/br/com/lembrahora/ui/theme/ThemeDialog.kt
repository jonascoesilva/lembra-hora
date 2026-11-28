package br.com.lembrahora.ui.theme

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import br.com.lembrahora.R
import br.com.lembrahora.ui.editor.OptionRow
import br.com.lembrahora.util.ThemeDto

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemeDialog(
    theme: ThemeDto,
    onDismiss: () -> Unit,
    onPreview: (ThemeDto) -> Unit,
    onSave: (ThemeDto) -> Unit
) {
    var current by remember { mutableStateOf(theme) }
    var pickingColor by remember { mutableStateOf(false) }
    fun update(theme: ThemeDto) {
        current = theme
        onPreview(theme)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 0.dp,
        title = { Text(stringResource(R.string.theme)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf("LIGHT" to R.string.theme_light, "DARK" to R.string.theme_dark,
                        "SYSTEM" to R.string.theme_auto).forEachIndexed { index, (value, label) ->
                        SegmentedButton(
                            selected = current.mode == value,
                            onClick = { update(current.copy(mode = value)) },
                            shape = SegmentedButtonDefaults.itemShape(index, 3),
                            icon = {}
                        ) { Text(stringResource(label)) }
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    OptionRow(stringResource(R.string.dynamic_color), current.dynamic) { update(current.copy(dynamic = it)) }
                }
                Text(stringResource(R.string.accent), style = MaterialTheme.typography.titleMedium)
                AccentColorPicker(
                    selected = current.accent,
                    dynamic = current.dynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
                    onSelected = { update(current.copy(accent = it, dynamic = false)) },
                    onCustom = { pickingColor = true }
                )
                val dark = current.mode == "DARK" || (current.mode == "SYSTEM" && isSystemInDarkTheme())
                OptionRow(stringResource(R.string.amoled), current.amoled, enabled = dark) {
                    update(current.copy(amoled = it))
                }
            }
        },
        confirmButton = {
            TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                onSave(current)
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.cancel))
        } }
    )
    if (pickingColor) {
        CustomColorDialog(
            initialColor = if (current.dynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MaterialTheme.colorScheme.primary
            } else current.accentSeed(),
            onDismiss = { pickingColor = false },
            onChoose = {
                update(current.copy(accent = CUSTOM_ACCENT, customColor = it, dynamic = false))
                pickingColor = false
            }
        )
    }
}
