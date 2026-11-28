package br.com.lembrahora.ui.share

import android.widget.Toast
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import br.com.lembrahora.R
import br.com.lembrahora.share.ShareRepository
import br.com.lembrahora.util.BackupDto
import br.com.lembrahora.util.ReminderJson
import br.com.lembrahora.util.ThemePreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun ImportEnabledHost(backup: BackupDto, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var importing by remember { mutableStateOf(false) }
    fun import(replace: Boolean) {
        importing = true
        scope.launch {
            val message = try {
                ShareRepository(context).import(backup.reminders.map(ReminderJson::toReminder), replace)
                ThemePreferences(context).save(backup.theme)
                R.string.import_success
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                R.string.import_invalid
            } finally {
                importing = false
            }
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            if (message == R.string.import_success) onDismiss()
        }
    }
    AlertDialog(
        onDismissRequest = { if (!importing) onDismiss() },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 0.dp,
        title = { Text(stringResource(R.string.import_action)) },
        text = { Text(stringResource(R.string.import_question)) },
        confirmButton = { TextButton(onClick = { import(false) }, enabled = !importing, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.merge))
        } },
        dismissButton = { TextButton(onClick = { import(true) }, enabled = !importing, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.replace_all))
        } }
    )
}
