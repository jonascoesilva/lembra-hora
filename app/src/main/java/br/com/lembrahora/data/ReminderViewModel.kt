package br.com.lembrahora.data

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import br.com.lembrahora.data.db.ReminderDatabase
import br.com.lembrahora.data.repository.ReminderRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ReminderViewModel(app: Application) : AndroidViewModel(app) {
    private val repository = ReminderRepository(ReminderDatabase.get(app).reminderDao(), app)
    val reminders: StateFlow<List<Reminder>> = repository.reminders.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )

    fun save(reminder: Reminder) = viewModelScope.launch { repository.save(reminder) }
    fun setEnabled(reminder: Reminder, enabled: Boolean) =
        viewModelScope.launch { repository.setEnabled(reminder, enabled) }
    fun delete(reminder: Reminder) = viewModelScope.launch { repository.delete(reminder) }
    fun restoreDeleted(reminder: Reminder) = viewModelScope.launch { repository.restoreDeleted(reminder) }
}
