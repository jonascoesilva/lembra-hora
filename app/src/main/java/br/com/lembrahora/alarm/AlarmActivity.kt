package br.com.lembrahora.alarm

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import br.com.lembrahora.R
import br.com.lembrahora.ui.theme.LembraHoraTheme
import br.com.lembrahora.util.ThemePreferences
import br.com.lembrahora.util.ThemeDto

class AlarmActivity : ComponentActivity() {
    @Suppress("DEPRECATION") // As flags são necessárias no Android 8.0.
    private fun showAlarmOnLockScreen() {
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        showAlarmOnLockScreen()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val title = intent.getStringExtra("reminder_title") ?: getString(R.string.app_name)
        val note = intent.getStringExtra("reminder_note").orEmpty()
        val snooze = intent.getIntExtra("reminder_snooze", 10)
        val prefs = ThemePreferences(this)
        setContent {
            val theme by prefs.theme.collectAsState(ThemeDto())
            LembraHoraTheme(theme) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    Box(Modifier.safeDrawingPadding().fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            Modifier.widthIn(max = 480.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                                .padding(horizontal = 24.dp, vertical = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer) {
                                Icon(Icons.Rounded.Alarm, null, Modifier.padding(16.dp).size(32.dp))
                            }
                            Text(title, style = MaterialTheme.typography.headlineLarge, textAlign = TextAlign.Center)
                            if (note.isNotBlank()) {
                                Text(note, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                            }
                            Button(onClick = { AlarmService.stop(this@AlarmActivity); finish() },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                                Text(stringResource(R.string.dismiss))
                            }
                            FilledTonalButton(onClick = {
                                AlarmService.stop(this@AlarmActivity)
                                SnoozeScheduler(this@AlarmActivity).schedule(snooze)
                                finish()
                            }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                                Text(stringResource(R.string.snooze_minutes, snooze))
                            }
                        }
                    }
                }
            }
        }
    }
}
