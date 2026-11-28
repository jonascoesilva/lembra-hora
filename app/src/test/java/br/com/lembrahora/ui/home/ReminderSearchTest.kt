package br.com.lembrahora.ui.home

import br.com.lembrahora.data.Reminder
import org.junit.Assert.assertEquals
import org.junit.Test

class ReminderSearchTest {
    private val reminders = listOf(
        Reminder(id = 1, title = "Reunião do mês", note = "Confirmar com a Luísa", timeMillis = 0),
        Reminder(id = 2, title = "Pagar inscrição", timeMillis = 0)
    )

    @Test
    fun findsMultipleTermsAcrossTitlesAndNotesIgnoringCaseAndAccents() {
        assertEquals(listOf(1L), reminders.matchingSearch("  LUIsa   REUNIAO ").map { it.id })
        assertEquals(listOf(2L), reminders.matchingSearch("inscricao").map { it.id })
        assertEquals(emptyList<Reminder>(), reminders.matchingSearch("mensagem ausente"))
        assertEquals(reminders, reminders.matchingSearch(" "))
    }
}
