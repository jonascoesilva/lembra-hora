package br.com.lembrahora.ui.editor

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.Snooze
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import br.com.lembrahora.R
import br.com.lembrahora.data.Reminder
import br.com.lembrahora.data.SoundType
import br.com.lembrahora.ui.theme.panelBorder
import br.com.lembrahora.ui.theme.PanelMenu
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReminderEditorSheet(
    reminder: Reminder?,
    onDismiss: () -> Unit,
    onSave: (Reminder) -> Unit
) {
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    val initial = remember(reminder) {
        java.time.Instant.ofEpochMilli(reminder?.timeMillis ?: System.currentTimeMillis() + 60_000)
            .atZone(zone)
    }
    var title by rememberSaveable { mutableStateOf(reminder?.title.orEmpty()) }
    var note by rememberSaveable { mutableStateOf(reminder?.note.orEmpty()) }
    var hour by rememberSaveable { mutableIntStateOf(initial.hour) }
    var minute by rememberSaveable { mutableIntStateOf(initial.minute) }
    var date by rememberSaveable { mutableStateOf(initial.toLocalDate()) }
    var repeatMask by rememberSaveable { mutableIntStateOf(reminder?.repeatDaysMask ?: 0) }
    var soundType by rememberSaveable { mutableStateOf(reminder?.soundType ?: SoundType.APP) }
    var soundUri by rememberSaveable { mutableStateOf(reminder?.soundUri.orEmpty()) }
    var vibrate by rememberSaveable { mutableStateOf(reminder?.vibrate ?: true) }
    var snooze by rememberSaveable { mutableIntStateOf(reminder?.snoozeMinutes ?: 10) }
    var rising by rememberSaveable { mutableStateOf(reminder?.volumeRising ?: false) }
    var openPicker by rememberSaveable { mutableStateOf<String?>(null) }
    var snoozeOpen by remember { mutableStateOf(false) }
    val millis = date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
    val timeText = DateFormat.getTimeFormat(context).format(Date(millis))
    val dateText = date.format(DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM)
        .withLocale(LocalConfiguration.current.locales[0]))
    val fallbackTitle = stringResource(R.string.reminder_default_title)
    val soundName = remember(context, soundType, soundUri) { soundLabel(context, soundType, soundUri) }
    val colors = MaterialTheme.colorScheme
    val scroll = rememberScrollState()
    val fieldColors = TextFieldDefaults.colors(
        focusedIndicatorColor = Color.Transparent,
        unfocusedIndicatorColor = Color.Transparent,
        focusedContainerColor = colors.surfaceContainerHighest,
        unfocusedContainerColor = colors.surfaceContainerLow
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        windowInsets = WindowInsets.safeDrawing,
        containerColor = colors.surfaceContainerHigh,
        contentColor = colors.onSurface
    ) {
        Column(Modifier.fillMaxWidth()) {
            Text(
                stringResource(if (reminder == null) R.string.new_reminder else R.string.edit_reminder),
                Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp).semantics { heading() },
                style = MaterialTheme.typography.titleLarge
            )
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(scroll).fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Surface(
                    onClick = { openPicker = "TIME" },
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = colors.surfaceContainerLow,
                    border = panelBorder
                ) {
                    Row(
                        Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.time), style = MaterialTheme.typography.labelLarge)
                            Text(timeText, color = colors.primary, style = MaterialTheme.typography.displaySmall.copy(
                                fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"
                            ))
                        }
                        Icon(Icons.Rounded.Edit, null, tint = colors.onSurfaceVariant)
                    }
                }
                TextField(
                    value = title, onValueChange = { if (it.length <= 40) title = it },
                    modifier = Modifier.fillMaxWidth().border(panelBorder, MaterialTheme.shapes.medium),
                    label = { Text(stringResource(R.string.title_label)) },
                    placeholder = { Text(stringResource(R.string.reminder_title_hint)) },
                    singleLine = true, shape = MaterialTheme.shapes.medium, colors = fieldColors
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.repeat), Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleMedium)
                    RepeatSelector(repeatMask) { repeatMask = it }
                    FilledTonalButton(
                        onClick = { openPicker = "DATE" },
                        modifier = Modifier.heightIn(min = 48.dp),
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Icon(Icons.Rounded.CalendarToday, null, Modifier.padding(end = 8.dp))
                        Text(dateText, Modifier.semantics {
                            contentDescription = context.getString(R.string.reminder_date, dateText)
                        })
                    }
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = colors.surfaceContainerLow,
                    border = panelBorder
                ) {
                    Column(Modifier.padding(horizontal = 12.dp)) {
                        EditorOption(Icons.AutoMirrored.Rounded.Notes, stringResource(R.string.note_label),
                            note.ifBlank { stringResource(R.string.add_note) }) { openPicker = "NOTE" }
                        HorizontalDivider(color = colors.outlineVariant)
                        EditorOption(Icons.Rounded.MusicNote, stringResource(R.string.sound), soundName) { openPicker = "SOUND" }
                        HorizontalDivider(color = colors.outlineVariant)
                        OptionRow(stringResource(R.string.vibrate), vibrate, icon = Icons.Rounded.Vibration) { vibrate = it }
                        HorizontalDivider(color = colors.outlineVariant)
                        OptionRow(stringResource(R.string.rising_volume), rising, icon = Icons.AutoMirrored.Rounded.VolumeUp) { rising = it }
                        HorizontalDivider(color = colors.outlineVariant)
                        Box {
                            EditorOption(Icons.Rounded.Snooze, stringResource(R.string.snooze),
                                stringResource(R.string.minutes_value, snooze)) { snoozeOpen = true }
                            PanelMenu(expanded = snoozeOpen, onDismissRequest = { snoozeOpen = false }) {
                                listOf(5, 10, 15).forEach { minutes ->
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.minutes_value, minutes)) },
                                        onClick = { snooze = minutes; snoozeOpen = false }
                                    )
                                }
                            }
                        }
                    }
                }
            }
            HorizontalDivider()
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.cancel))
                }
                Button(
                    onClick = {
                        val value = reminder ?: Reminder(title = fallbackTitle, timeMillis = millis)
                        onSave(value.copy(
                            title = title.trim().ifEmpty { fallbackTitle }, note = note, timeMillis = millis,
                            repeatDaysMask = repeatMask, soundType = soundType, soundUri = soundUri,
                            vibrate = vibrate, snoozeMinutes = snooze, volumeRising = rising, enabled = true
                        ))
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                    shape = MaterialTheme.shapes.medium
                ) { Text(stringResource(R.string.save)) }
            }
        }
    }

    when (openPicker) {
        "TIME" -> ReminderTimeDialog(hour, minute, onDismiss = { openPicker = null }) { hours, minutes ->
            hour = hours
            minute = minutes
            openPicker = null
        }
        "DATE" -> ReminderDateDialog(date, onDismiss = { openPicker = null }) {
            date = it
            openPicker = null
        }
        "SOUND" -> SoundPickerSheet(soundType, soundUri, onDismiss = { openPicker = null }) { type, uri ->
            soundType = type
            soundUri = uri
        }
        "NOTE" -> {
            var draft by rememberSaveable { mutableStateOf(note) }
            AlertDialog(
                onDismissRequest = { openPicker = null },
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 0.dp,
                title = { Text(stringResource(R.string.note_label)) },
                text = {
                    TextField(draft, { if (it.length <= 200) draft = it }, Modifier.fillMaxWidth(),
                        minLines = 3, maxLines = 5, shape = MaterialTheme.shapes.medium, colors = fieldColors,
                        supportingText = { Text("${draft.length}/200") })
                },
                confirmButton = { TextButton(
                    onClick = { note = draft; openPicker = null },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text(stringResource(R.string.confirm)) } },
                dismissButton = { TextButton(
                    onClick = { openPicker = null },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text(stringResource(R.string.cancel)) } }
            )
        }
    }
}

@Composable
private fun RepeatSelector(selected: Int, onChange: (Int) -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val days = remember(locale) { java.text.DateFormatSymbols(locale) }
    val dayIndexes = (java.util.Calendar.MONDAY..java.util.Calendar.SATURDAY).plus(java.util.Calendar.SUNDAY)
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val fits = maxWidth >= 336.dp
        Row(
            Modifier.fillMaxWidth().then(if (fits) Modifier else Modifier.horizontalScroll(rememberScrollState()))
                .selectableGroup()
        ) {
            dayIndexes.forEachIndexed { index, day ->
                val bit = 1 shl index
                val checked = selected and bit != 0
                Box(
                    (if (fits) Modifier.weight(1f) else Modifier).sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .selectable(checked, role = Role.Checkbox) { onChange(selected xor bit) }
                        .semantics { contentDescription = days.weekdays[day] },
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = if (checked) colors.primaryContainer else colors.surfaceContainerLow,
                        contentColor = if (checked) colors.onPrimaryContainer else colors.onSurfaceVariant,
                        border = if (checked) null else panelBorder
                    ) {
                        Box(Modifier.sizeIn(minWidth = 36.dp, minHeight = 36.dp).padding(4.dp),
                            contentAlignment = Alignment.Center) {
                            Text(days.shortWeekdays[day].take(1).uppercase(locale), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
    }
    val repeatLabel = when (selected) {
        0 -> stringResource(R.string.once)
        127 -> stringResource(R.string.daily)
        else -> dayIndexes.filterIndexed { index, _ -> selected and (1 shl index) != 0 }
            .joinToString(" · ") { days.shortWeekdays[it] }
    }
    Text(repeatLabel, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
}

@Composable
private fun EditorOption(icon: ImageVector, label: String, value: String, onClick: () -> Unit) {
    Surface(onClick = onClick, modifier = Modifier.fillMaxWidth(), color = Color.Transparent, shape = MaterialTheme.shapes.small) {
        Row(
            Modifier.heightIn(min = 48.dp).padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.bodyLarge)
                Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun OptionRow(
    label: String,
    checked: Boolean,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Box(Modifier.padding(end = 4.dp)) { Switch(checked, onCheckedChange = null, enabled = enabled) }
    }
}
