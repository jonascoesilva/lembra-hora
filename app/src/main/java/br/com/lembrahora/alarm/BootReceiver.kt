package br.com.lembrahora.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import br.com.lembrahora.data.db.ReminderDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        CoroutineScope(Dispatchers.IO).launch {
            val dao = ReminderDatabase.get(context).reminderDao()
            val scheduler = AlarmScheduler(context)
            dao.getEnabled().forEach { scheduler.schedule(it) }
        }
    }
}
