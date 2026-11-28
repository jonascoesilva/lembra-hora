package br.com.lembrahora.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import br.com.lembrahora.data.Reminder
import java.util.Calendar

class AlarmScheduler(private val context: Context) {
    private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    fun schedule(reminder: Reminder) {
        val trigger = nextTrigger(reminder)
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            putExtra("reminder_id", reminder.id)
            putExtra("reminder_title", reminder.title)
            putExtra("reminder_note", reminder.note)
            putExtra("reminder_sound_type", reminder.soundType.name)
            putExtra("reminder_sound_uri", reminder.soundUri)
            putExtra("reminder_vibrate", reminder.vibrate)
            putExtra("reminder_snooze", reminder.snoozeMinutes)
        }
        val pending = PendingIntent.getBroadcast(
            context, reminder.id.toInt(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            !alarmManager.canScheduleExactAlarms()) return
        alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pending)
    }

    fun cancel(reminder: Reminder) {
        val intent = Intent(context, AlarmReceiver::class.java)
        val pending = PendingIntent.getBroadcast(
            context, reminder.id.toInt(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.cancel(pending)
    }

    fun nextTrigger(reminder: Reminder): Long {
        val original = Calendar.getInstance().apply { timeInMillis = reminder.timeMillis }
        val now = Calendar.getInstance()
        if (reminder.repeatDaysMask == 0 && original.after(now)) return reminder.timeMillis
        val result = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, original.get(Calendar.HOUR_OF_DAY))
            set(Calendar.MINUTE, original.get(Calendar.MINUTE))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (!result.after(now)) result.add(Calendar.DAY_OF_YEAR, 1)
        if (reminder.repeatDaysMask != 0) {
            for (i in 0 until 14) {
                val day = result.get(Calendar.DAY_OF_WEEK)
                val bit = 1 shl ((day + 5) % 7)
                if ((reminder.repeatDaysMask and bit) != 0) break
                result.add(Calendar.DAY_OF_YEAR, 1)
            }
        }
        return result.timeInMillis
    }
}
