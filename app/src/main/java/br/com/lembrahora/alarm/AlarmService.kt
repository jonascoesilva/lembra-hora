package br.com.lembrahora.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import br.com.lembrahora.R

class AlarmService : Service() {
    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getLongExtra("reminder_id", 0L)?.toInt() ?: 0
        val title = intent?.getStringExtra("reminder_title") ?: getString(R.string.app_name)
        val note = intent?.getStringExtra("reminder_note") ?: ""
        val vibrate = intent?.getBooleanExtra("reminder_vibrate", true) ?: true

        val channelId = "lembra_hora_alarm"
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(channelId, getString(R.string.alarm_channel),
            NotificationManager.IMPORTANCE_HIGH).apply { lockscreenVisibility = Notification.VISIBILITY_PUBLIC }
        manager.createNotificationChannel(channel)

        val fullScreen = Intent(this, AlarmActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra("reminder_id", intent?.getLongExtra("reminder_id", 0L) ?: 0L)
            putExtra("reminder_title", title)
            putExtra("reminder_note", note)
            putExtra("reminder_snooze", intent?.getIntExtra("reminder_snooze", 10) ?: 10)
        }
        val fullPending = PendingIntent.getActivity(this, id, fullScreen,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val snooze = PendingIntent.getActivity(this, id + 100000, fullScreen, // Activity handles snooze
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        val notification = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_alarm)
            .setContentTitle(title)
            .setContentText(note.ifEmpty { getString(R.string.alarm_active) })
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setFullScreenIntent(fullPending, true)
            .setOngoing(true)
            .addAction(R.drawable.ic_alarm, getString(R.string.snooze), snooze)
            .build()
        startForeground(1001 + id, notification)

        playSound(intent)
        if (vibrate) vibrateDevice()
        startActivity(fullScreen)
        return START_STICKY
    }

    private fun playSound(intent: Intent?) {
        val uri = intent?.getStringExtra("reminder_sound_uri")?.takeIf { it.isNotEmpty() }?.let(Uri::parse)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        try {
            player = MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                setDataSource(this@AlarmService, uri)
                isLooping = true
                prepare()
                start()
            }
        } catch (_: Exception) {
            RingtoneManager.getRingtone(this, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM))?.play()
        }
    }

    private fun vibrateDevice() {
        vibrator = if (Build.VERSION.SDK_INT >= 31) {
            (getSystemService(VibratorManager::class.java)).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 500, 500), 0))
    }

    override fun onDestroy() {
        player?.stop()
        player?.release()
        vibrator?.cancel()
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        fun stop(context: Context) {
            context.stopService(Intent(context, AlarmService::class.java))
        }
    }
}
