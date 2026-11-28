package br.com.lembrahora.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import br.com.lembrahora.R
import java.util.Locale

private val swatchDiameter = 36.dp
private val spectrum = Brush.sweepGradient(hueSpectrum())
private val customPlusColor = Color(0xFF00695C)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AccentColorPicker(
    selected: Int,
    dynamic: Boolean,
    onSelected: (Int) -> Unit,
    onCustom: () -> Unit
) {
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        accentColors.dropLast(1).forEachIndexed { index, color ->
            AccentSwatch(color, !dynamic && selected == index, stringResource(accentNames[index])) { onSelected(index) }
        }
        val usesCustom = selected == CUSTOM_ACCENT || selected == accentColors.lastIndex
        CustomAccentSwatch(selected = !dynamic && usesCustom, onClick = onCustom)
    }
}

@Composable
private fun AccentSwatch(color: Color, selected: Boolean, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).selectable(selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) {
        val outline = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant
        Box(
            Modifier.size(swatchDiameter).background(color, CircleShape).border(1.dp, outline, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (selected) Icon(
                Icons.Rounded.Check, null,
                Modifier.size(20.dp),
                tint = if (color.luminance() >= 0.179f) Color.Black else Color.White
            )
        }
    }
}

@Composable
private fun CustomAccentSwatch(selected: Boolean, onClick: () -> Unit) {
    val label = stringResource(R.string.custom_accent)
    Box(
        Modifier.size(48.dp).selectable(selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.size(swatchDiameter).background(spectrum, CircleShape).padding(4.dp)) {
            Box(
                Modifier.fillMaxSize().background(Color.White, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Add, null, Modifier.size(20.dp), tint = customPlusColor)
            }
        }
    }
}

@Composable
internal fun CustomColorDialog(initialColor: Color, onDismiss: () -> Unit, onChoose: (Int) -> Unit) {
    var hex by rememberSaveable { mutableStateOf(initialColor.toHex()) }
    val parsed = hex.takeIf { it.length == 6 }?.toIntOrNull(16)?.let { it or 0xFF000000.toInt() }

    val hsv = remember(initialColor) {
        FloatArray(3).also { android.graphics.Color.colorToHSV(initialColor.toArgb(), it) }
    }
    var hue by rememberSaveable { mutableFloatStateOf(hsv[0]) }
    var saturation by rememberSaveable { mutableFloatStateOf(hsv[1]) }
    var brightness by rememberSaveable { mutableFloatStateOf(hsv[2]) }
    val preview = parsed?.let { Color(it) } ?: Color.hsv(hue, saturation, brightness)

    fun update(h: Float, s: Float, v: Float) {
        hue = h
        saturation = s
        brightness = v
        hex = Color.hsv(h, s, v).toHex()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 0.dp,
        title = { Text(stringResource(R.string.custom_accent)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ColorWheel(hue, saturation, brightness) { angle, amount -> update(angle, amount, brightness) }
                ColorBrightness(hue, saturation, brightness) { update(hue, saturation, it) }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(Modifier.size(32.dp).background(preview, CircleShape).border(panelBorder, CircleShape))
                    OutlinedTextField(
                        value = hex,
                        onValueChange = { value ->
                            hex = value.trim().removePrefix("#").uppercase(Locale.ROOT)
                                .filter { it in "0123456789ABCDEF" }.take(6)
                            if (hex.length == 6) {
                                val components = FloatArray(3)
                                val color = hex.toInt(16) or 0xFF000000.toInt()
                                android.graphics.Color.colorToHSV(color, components)
                                if (components[1] > 0f) hue = components[0]
                                if (components[2] > 0f) saturation = components[1]
                                brightness = components[2]
                            }
                        },
                        label = { Text(stringResource(R.string.color_hex)) },
                        prefix = { Text("#") },
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { parsed?.let(onChoose) }, enabled = parsed != null,
                modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.apply_color)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cancel)) }
        }
    )
}

private fun Color.toHex() = "%06X".format(Locale.ROOT, toArgb() and 0xFFFFFF)
