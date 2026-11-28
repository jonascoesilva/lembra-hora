package br.com.lembrahora.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import br.com.lembrahora.data.Reminder
import br.com.lembrahora.data.SoundType
import br.com.lembrahora.data.db.ReminderDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra("reminder_id", 0L)
        val service = Intent(context, AlarmService::class.java).apply {
            putExtras(intent)
        }
        ContextCompat.startForegroundService(context, service)

        if (id != 0L) CoroutineScope(Dispatchers.IO).launch {
            val dao = ReminderDatabase.get(context).reminderDao()
            val reminder = dao.getById(id)
            if (reminder != null && reminder.repeatDaysMask == 0) {
                dao.update(
                    reminder.copy(
                        enabled = false,
                        revision = reminder.revision + 1L,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            } else if (reminder != null) {
                AlarmScheduler(context).schedule(reminder)
            }
        }
    }
}
