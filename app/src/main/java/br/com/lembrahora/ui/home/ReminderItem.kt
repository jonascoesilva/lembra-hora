package br.com.lembrahora.ui.home

import android.text.format.DateFormat
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import br.com.lembrahora.R
import br.com.lembrahora.alarm.AlarmScheduler
import br.com.lembrahora.data.Reminder
import br.com.lembrahora.ui.theme.PanelMenu
import java.util.Calendar
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ReminderItem(
    reminder: Reminder,
    selecting: Boolean,
    selected: Boolean,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onSelect: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit
) {
    val delete by rememberUpdatedState(onDelete)
    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.EndToStart) delete()
            value == SwipeToDismissBoxValue.Settled
        }
    )
    val locale = LocalConfiguration.current.locales[0]
    val context = LocalContext.current
    val scheduledTime = if (reminder.enabled) {
        remember(context, reminder) { AlarmScheduler(context).nextTrigger(reminder) }
    } else reminder.timeMillis
    val time = DateFormat.getTimeFormat(context).format(Date(scheduledTime))
    val date = DateFormat.format(DateFormat.getBestDateTimePattern(locale, "EEE d MMM"), scheduledTime).toString()
    val repetition = when (val mask = reminder.repeatDaysMask) {
        0 -> stringResource(R.string.once)
        127 -> stringResource(R.string.daily)
        else -> {
            val days = java.text.DateFormatSymbols(locale).shortWeekdays
            (Calendar.MONDAY..Calendar.SATURDAY).plus(Calendar.SUNDAY)
                .filterIndexed { index, _ -> mask and (1 shl index) != 0 }
                .joinToString(" · ") { days[it] }
        }
    }
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val shape = MaterialTheme.shapes.large
    val cardColor by animateColorAsState(
        if (reminder.enabled || selected) colors.primaryContainer
        else lerp(colors.surfaceContainerLow, colors.primaryContainer, 0.6f),
        label = "Cor do lembrete"
    )
    val foreground = colors.onPrimaryContainer
    val emphasis = if (reminder.enabled || selected) 1f else 0.84f
    val shareLabel = stringResource(R.string.share_reminder)
    val editLabel = stringResource(R.string.edit_reminder)
    val selectLabel = stringResource(R.string.select_reminders)
    val enabledLabel = stringResource(R.string.reminder_enabled, reminder.title)
    val actionsLabel = stringResource(R.string.reminder_actions, reminder.title)
    var actionsOpen by remember { mutableStateOf(false) }

    SwipeToDismissBox(
        state = dismissState,
        modifier = Modifier.clip(shape),
        enableDismissFromStartToEnd = false,
        enableDismissFromEndToStart = !selecting,
        backgroundContent = {
            if (dismissState.dismissDirection == SwipeToDismissBoxValue.EndToStart) {
                val revealed = with(density) { kotlin.math.abs(dismissState.requireOffset()).toDp() }
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.align(Alignment.CenterEnd).width(revealed + 16.dp).fillMaxHeight()
                        .background(colors.errorContainer))
                    Box(
                        Modifier.align(Alignment.CenterEnd).width(revealed).fillMaxHeight(),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, null, Modifier.requiredSize(24.dp), tint = colors.onErrorContainer)
                    }
                }
            }
        }
    ) {
        OutlinedCard(
            Modifier.fillMaxWidth()
                .then(if (selecting) Modifier.semantics { toggleableState = ToggleableState(selected) } else Modifier)
                .combinedClickable(
                    onClick = if (selecting) onSelect else onEdit,
                    onClickLabel = if (selecting) null else editLabel,
                    onLongClick = if (selecting) null else onSelect,
                    onLongClickLabel = if (selecting) null else selectLabel,
                    role = if (selecting) Role.Checkbox else null
                ),
            shape = shape,
            border = BorderStroke(if (selected) 2.dp else 1.dp,
                if (selected) foreground else lerp(colors.outlineVariant, colors.primary, 0.24f)),
            colors = CardDefaults.outlinedCardColors(containerColor = cardColor, contentColor = foreground)
        ) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 80.dp).padding(start = 16.dp, top = 16.dp, bottom = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(time, style = MaterialTheme.typography.headlineMedium.copy(
                        fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"
                    ), color = foreground.copy(alpha = emphasis))
                    Text(reminder.title, style = MaterialTheme.typography.titleMedium)
                    Text("$date · $repetition", style = MaterialTheme.typography.bodySmall,
                        color = foreground.copy(alpha = emphasis))
                }
                if (selecting) {
                    Checkbox(selected, onCheckedChange = null, modifier = Modifier.padding(horizontal = 12.dp))
                } else {
                    Switch(
                        checked = reminder.enabled,
                        onCheckedChange = onToggle,
                        colors = SwitchDefaults.colors(
                            uncheckedTrackColor = cardColor,
                            uncheckedBorderColor = foreground,
                            uncheckedThumbColor = foreground
                        ),
                        modifier = Modifier.semantics { contentDescription = enabledLabel }
                    )
                    Box {
                        IconButton(onClick = { actionsOpen = true }) {
                            Icon(Icons.Rounded.MoreVert, actionsLabel)
                        }
                        PanelMenu(expanded = actionsOpen, onDismissRequest = { actionsOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(selectLabel) },
                                leadingIcon = { Icon(Icons.Rounded.CheckBox, null) },
                                onClick = { actionsOpen = false; onSelect() }
                            )
                            DropdownMenuItem(
                                text = { Text(shareLabel) },
                                leadingIcon = { Icon(Icons.Rounded.Share, null) },
                                onClick = { actionsOpen = false; onShare() }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.delete)) },
                                leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null) },
                                onClick = { actionsOpen = false; onDelete() }
                            )
                        }
                    }
                }
            }
        }
    }
}
