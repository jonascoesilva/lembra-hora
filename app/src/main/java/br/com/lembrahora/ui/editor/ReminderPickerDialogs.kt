package br.com.lembrahora.ui.editor

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessTime
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DisplayMode
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import br.com.lembrahora.R
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReminderTimeDialog(hour: Int, minute: Int, onDismiss: () -> Unit, onConfirm: (Int, Int) -> Unit) {
    val state = rememberTimePickerState(hour, minute, DateFormat.is24HourFormat(LocalContext.current))
    val config = LocalConfiguration.current
    val compact = config.screenHeightDp < 520 || config.screenWidthDp < 360 || LocalDensity.current.fontScale > 1.3f
    var keyboard by rememberSaveable { mutableStateOf(compact) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.widthIn(max = 400.dp).fillMaxWidth().padding(horizontal = 12.dp),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.time), Modifier.align(Alignment.Start),
                    style = MaterialTheme.typography.titleMedium)
                if (keyboard) TimeInput(state) else TimePicker(state)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (!compact) IconButton(onClick = { keyboard = !keyboard }) {
                        Icon(if (keyboard) Icons.Rounded.AccessTime else Icons.Rounded.Keyboard,
                            stringResource(if (keyboard) R.string.show_clock else R.string.show_keyboard))
                    }
                    PickerActions(onDismiss, true) { onConfirm(state.hour, state.minute) }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReminderDateDialog(date: LocalDate, onDismiss: () -> Unit, onConfirm: (LocalDate) -> Unit) {
    val initialUtc = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    val config = LocalConfiguration.current
    val compact = config.screenHeightDp < 600 || config.screenWidthDp < 384 ||
        LocalDensity.current.fontScale > 1.3f
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initialUtc,
        initialDisplayMode = if (compact) DisplayMode.Input else DisplayMode.Picker
    )
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.widthIn(max = 400.dp).fillMaxWidth().padding(horizontal = 12.dp),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh
        ) {
            Column {
                DatePicker(state, modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()))
                PickerActions(onDismiss, state.selectedDateMillis != null) {
                    state.selectedDateMillis?.let { onConfirm(Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate()) }
                }
            }
        }
    }
}

@Composable
private fun PickerActions(onDismiss: () -> Unit, confirmEnabled: Boolean, onConfirm: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(end = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End)) {
        TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.cancel))
        }
        TextButton(onClick = onConfirm, enabled = confirmEnabled, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.confirm))
        }
    }
}
