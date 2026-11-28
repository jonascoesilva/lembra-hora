package br.com.lembrahora.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ThemeBackupTest {
    @Test
    fun acceptsOldBackupsWithoutACustomColor() {
        val backup = ReminderJson.decode(
            """{"version":1,"reminders":[],"theme":{"mode":"DARK","accent":4,"amoled":false,"dynamic":false}}"""
        )
        assertEquals(4, backup.theme.accent)
        assertNull(backup.theme.customColor)
    }

    @Test
    fun preservesCustomAccentInBackup() {
        val theme = ThemeDto(mode = "DARK", accent = -1, dynamic = false, customColor = 0xFF35793F.toInt())
        assertEquals(theme, ReminderJson.decode(ReminderJson.encode(emptyList(), theme)).theme)
    }
}
