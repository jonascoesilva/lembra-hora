package br.com.lembrahora.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import br.com.lembrahora.R
import br.com.lembrahora.data.Reminder
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    reminders: List<Reminder>,
    snackbar: SnackbarHostState,
    onMenuClick: () -> Unit,
    onNewReminder: () -> Unit,
    onToggle: (Reminder, Boolean) -> Unit,
    onEdit: (Reminder) -> Unit,
    onShare: (Set<Long>) -> Unit,
    onDelete: (Reminder) -> Unit,
    onUndoDelete: (Reminder) -> Unit,
    menuContent: @Composable () -> Unit
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val searchFocus = remember { FocusRequester() }
    val sortedReminders = remember(reminders) { reminders.sortedBy { it.timeMillis } }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var selection by rememberSaveable { mutableStateOf(longArrayOf()) }
    val selectedIds = remember(selection) { selection.toSet() }
    val activeSelection = remember(selectedIds, reminders) { reminders.mapNotNull { it.id.takeIf(selectedIds::contains) }.toSet() }
    val selecting = activeSelection.isNotEmpty()
    val visibleReminders = remember(sortedReminders, query) { sortedReminders.matchingSearch(query) }
    val colors = MaterialTheme.colorScheme
    fun toggleSelection(id: Long) {
        selection = (if (id in activeSelection) activeSelection - id else activeSelection + id).toLongArray()
    }
    fun selectResults() {
        selection = (activeSelection + visibleReminders.map { it.id }).toLongArray()
        focusManager.clearFocus()
    }
    fun closeSearch() {
        searching = false
        query = ""
        focusManager.clearFocus()
    }
    LaunchedEffect(searching) {
        if (searching) searchFocus.requestFocus()
    }
    BackHandler(enabled = selecting || searching) {
        if (selecting) selection = longArrayOf() else closeSearch()
    }

    BoxWithConstraints {
        val expandedFab = maxWidth >= 300.dp * LocalDensity.current.fontScale
        Scaffold(
            modifier = Modifier.fillMaxSize().imePadding(),
            containerColor = colors.surface,
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            if (selecting) pluralStringResource(R.plurals.selected_reminders, activeSelection.size, activeSelection.size)
                            else stringResource(R.string.app_name),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    navigationIcon = {
                        if (selecting) IconButton(onClick = { selection = longArrayOf() }) {
                            Icon(Icons.Rounded.Close, stringResource(R.string.clear_selection))
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.surface),
                    actions = {
                        IconButton(onClick = {
                            if (searching) closeSearch() else searching = true
                        }) {
                            Icon(if (searching) Icons.Rounded.Close else Icons.Rounded.Search,
                                stringResource(if (searching) R.string.close_search else R.string.search_reminders))
                        }
                        if (searching || selecting) {
                            IconButton(onClick = ::selectResults, enabled = visibleReminders.any { it.id !in activeSelection }) {
                                Icon(Icons.Rounded.SelectAll, stringResource(R.string.select_results))
                            }
                        }
                        if (selecting) {
                            IconButton(onClick = {
                                focusManager.clearFocus()
                                onShare(activeSelection)
                            }) {
                                Icon(Icons.Rounded.Share, stringResource(R.string.share_selection))
                            }
                        } else {
                            Box {
                                IconButton(onClick = onMenuClick) {
                                    Icon(Icons.Rounded.MoreVert, stringResource(R.string.menu))
                                }
                                menuContent()
                            }
                        }
                    }
                )
            },
            floatingActionButton = {
                if (!selecting && !searching) ExtendedFloatingActionButton(
                    expanded = expandedFab,
                    text = { Text(stringResource(R.string.new_reminder)) },
                    icon = {
                        Icon(
                            Icons.Rounded.Add,
                            contentDescription = if (expandedFab) null
                            else stringResource(R.string.add_reminder)
                        )
                    },
                    onClick = onNewReminder
                )
            },
            snackbarHost = {
                SnackbarHost(snackbar) { data ->
                    Snackbar(
                        snackbarData = data,
                        shape = MaterialTheme.shapes.medium,
                        containerColor = colors.surfaceContainerHighest,
                        contentColor = colors.onSurface,
                        actionColor = colors.primary
                    )
                }
            }
        ) { padding ->
            Box(
                Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding),
                contentAlignment = Alignment.TopCenter
            ) {
                Column(
                    modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth(),
                ) {
                    if (searching) ReminderSearch(query, { query = it },
                        Modifier.padding(horizontal = 16.dp, vertical = 4.dp).focusRequester(searchFocus))
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        contentPadding = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp,
                            bottom = if (selecting || searching) 16.dp else 88.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (visibleReminders.isEmpty()) {
                            item {
                                if (query.isBlank() && !searching) EmptyReminders()
                                else Text(
                                    stringResource(R.string.no_search_results),
                                    Modifier.padding(vertical = 16.dp),
                                    color = colors.onSurfaceVariant
                                )
                            }
                        }
                        items(visibleReminders, key = { it.id }) { reminder ->
                            ReminderItem(
                                reminder = reminder,
                                selecting = selecting,
                                selected = reminder.id in activeSelection,
                                onToggle = { onToggle(reminder, it) },
                                onEdit = { onEdit(reminder) },
                                onSelect = {
                                    toggleSelection(reminder.id)
                                    focusManager.clearFocus()
                                },
                                onShare = {
                                    focusManager.clearFocus()
                                    onShare(setOf(reminder.id))
                                },
                                onDelete = {
                                    onDelete(reminder)
                                    scope.launch {
                                        val result = snackbar.showSnackbar(
                                            context.getString(R.string.deleted),
                                            context.getString(R.string.undo),
                                            duration = SnackbarDuration.Short
                                        )
                                        if (result == SnackbarResult.ActionPerformed) onUndoDelete(reminder)
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyReminders() {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
        ) {
            Icon(Icons.Rounded.NotificationsNone, null, Modifier.padding(16.dp).size(32.dp))
        }
        Text(
            stringResource(R.string.empty_title),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center
        )
        Text(
            stringResource(R.string.empty_subtitle),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center
        )
    }
}
