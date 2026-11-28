package br.com.lembrahora.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import br.com.lembrahora.R
import br.com.lembrahora.data.ReminderViewModel
import br.com.lembrahora.data.db.ReminderDatabase
import br.com.lembrahora.ui.editor.ReminderEditorSheet
import br.com.lembrahora.ui.home.HomeScreen
import br.com.lembrahora.ui.share.ImportEnabledHost
import br.com.lembrahora.ui.share.ShareScreen
import br.com.lembrahora.ui.theme.LembraHoraTheme
import br.com.lembrahora.ui.theme.PanelMenu
import br.com.lembrahora.ui.theme.ThemeDialog
import br.com.lembrahora.util.BackupDto
import br.com.lembrahora.util.ReminderJson
import br.com.lembrahora.util.ThemeDto
import br.com.lembrahora.util.ThemePreferences
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var exportJson: String = ""
    private var pendingBackup by mutableStateOf<BackupDto?>(null)

    private val createDocument =
        activityResultRegistry.register("export_backup", this, ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri == null) return@register
            runCatching {
                contentResolver.openOutputStream(uri)?.use { it.write(exportJson.toByteArray()) }
            }.onSuccess { Toast.makeText(this, R.string.export_success, Toast.LENGTH_SHORT).show() }
                .onFailure { Toast.makeText(this, R.string.export_error, Toast.LENGTH_LONG).show() }
        }

    private val openDocument = activityResultRegistry.register("import_backup", this, ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@register
        runCatching {
            contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?.let { ReminderJson.decode(it) }
        }.onSuccess { backup ->
            if (backup != null) openImportDialog(backup)
        }.onFailure { Toast.makeText(this, R.string.import_invalid, Toast.LENGTH_LONG).show() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 20)
        }
        setContent {
            AppHost(
                onExport = ::prepareExport,
                onImport = { openDocument.launch(arrayOf("application/json")) }
            )
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun AppHost(
        onExport: () -> Unit,
        onImport: () -> Unit
    ) {
        val prefs = remember { ThemePreferences(this) }
        val savedTheme by prefs.theme.collectAsState(ThemeDto())
        val scope = rememberCoroutineScope()
        var themePreview by remember { mutableStateOf<ThemeDto?>(null) }
        val theme = themePreview ?: savedTheme

        LembraHoraTheme(theme) {
            val vm: ReminderViewModel = viewModel()
            val reminders by vm.reminders.collectAsState()
            var editingId by rememberSaveable { mutableStateOf<Long?>(null) }
            var creating by rememberSaveable { mutableStateOf(false) }
            var themeOpen by remember { mutableStateOf(false) }
            var menuOpen by remember { mutableStateOf(false) }
            var lanOpen by remember { mutableStateOf(false) }
            var shareTargets by remember { mutableStateOf(emptySet<Long>()) }
            val snackbar = remember { androidx.compose.material3.SnackbarHostState() }

            HomeScreen(
                reminders = reminders,
                snackbar = snackbar,
                onMenuClick = { menuOpen = true },
                onNewReminder = { creating = true },
                onToggle = { reminder, enabled -> vm.setEnabled(reminder, enabled) },
                onEdit = { editingId = it.id },
                onShare = {
                    shareTargets = it
                    lanOpen = true
                },
                onDelete = vm::delete,
                onUndoDelete = vm::restoreDeleted,
                menuContent = {
                    PanelMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false }
                    ) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.export)) }, onClick = {
                            menuOpen = false
                            onExport()
                        }, leadingIcon = { Icon(Icons.Rounded.Upload, null) })
                        DropdownMenuItem(text = { Text(stringResource(R.string.import_action)) }, onClick = {
                            menuOpen = false
                            onImport()
                        }, leadingIcon = { Icon(Icons.Rounded.Download, null) })
                        HorizontalDivider()
                        DropdownMenuItem(text = { Text(stringResource(R.string.share_lan)) }, onClick = {
                            menuOpen = false
                            shareTargets = emptySet()
                            lanOpen = true
                        }, leadingIcon = { Icon(Icons.Rounded.Wifi, null) })
                        HorizontalDivider()
                        DropdownMenuItem(text = { Text(stringResource(R.string.theme)) }, onClick = {
                            menuOpen = false
                            themeOpen = true
                        }, leadingIcon = { Icon(Icons.Rounded.Palette, null) })
                    }
                }
            )

            if (creating) ReminderEditorSheet(
                reminder = null,
                onDismiss = { creating = false },
                onSave = { vm.save(it); creating = false }
            )
            reminders.firstOrNull { it.id == editingId }?.let { reminder ->
                ReminderEditorSheet(
                    reminder = reminder,
                    onDismiss = { editingId = null },
                    onSave = { vm.save(it); editingId = null }
                )
            }
            if (themeOpen) ThemeDialog(
                savedTheme,
                onDismiss = { themeOpen = false; themePreview = null },
                onPreview = { themePreview = it },
                onSave = { chosenTheme ->
                    themeOpen = false
                    scope.launch {
                        prefs.save(chosenTheme)
                        themePreview = null
                    }
                }
            )
            if (lanOpen) ShareScreen(
                initialReminderIds = shareTargets,
                onDismiss = { lanOpen = false; shareTargets = emptySet() }
            )
            pendingBackup?.let { ImportEnabledHost(it, onDismiss = { pendingBackup = null }) }
        }
    }

    private fun prepareExport() {
        lifecycleScope.launch {
            val prefs = ThemePreferences(this@MainActivity)
            val theme = prefs.theme.first()
            val dao = ReminderDatabase.get(this@MainActivity).reminderDao()
            val reminders = dao.getEnabled() + dao.observeAll().first().filter { !it.enabled }
            exportJson = ReminderJson.encode(reminders.distinctBy { it.id }, theme)
            createDocument.launch("lembra-hora-backup.json")
        }
    }

    private fun openImportDialog(backup: BackupDto) {
        pendingBackup = backup
    }

}
