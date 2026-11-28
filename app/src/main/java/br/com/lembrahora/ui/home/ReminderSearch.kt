package br.com.lembrahora.ui.home

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import br.com.lembrahora.R
import br.com.lembrahora.data.Reminder
import java.text.Normalizer
import java.util.Locale

private val diacritics = Regex("\\p{M}+")
private val spaces = Regex("\\s+")

internal fun List<Reminder>.matchingSearch(query: String): List<Reminder> {
    val terms = query.normalizedSearch().trim().split(spaces).filter(String::isNotEmpty)
    if (terms.isEmpty()) return this
    return filter { reminder ->
        val searchable = "${reminder.title} ${reminder.note}".normalizedSearch()
        terms.all(searchable::contains)
    }
}

private fun String.normalizedSearch() =
    Normalizer.normalize(this, Normalizer.Form.NFD).replace(diacritics, "").lowercase(Locale.ROOT)

@Composable
internal fun ReminderSearch(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = query,
        onValueChange = { onQueryChange(it.take(100)) },
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        label = { Text(stringResource(R.string.search_reminders)) },
        leadingIcon = { Icon(Icons.Rounded.Search, null) },
        trailingIcon = {
            if (query.isNotEmpty()) IconButton(onClick = { onQueryChange("") }, enabled = enabled) {
                Icon(Icons.Rounded.Clear, stringResource(R.string.clear_search))
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() })
    )
}
