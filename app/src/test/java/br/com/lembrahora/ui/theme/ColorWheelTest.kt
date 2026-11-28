package br.com.lembrahora.ui.theme

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import br.com.lembrahora.util.ThemeDto
import org.junit.Assert.assertEquals
import org.junit.Test

class ColorWheelTest {
    @Test
    fun mapsTouchPositionsClockwiseFromRed() {
        assertEquals(0f to 1f, wheelSelection(Offset(30f, 0f), 30f, 45f))
        assertEquals(90f to 0.5f, wheelSelection(Offset(0f, 15f), 30f, 45f))
        assertEquals(180f to 1f, wheelSelection(Offset(-45f, 0f), 30f, 45f))
        assertEquals(270f to 0.5f, wheelSelection(Offset(0f, -15f), 30f, 45f))
    }

    @Test
    fun keepsHueAtTheCenterAndReconstructsTheMarkerPosition() {
        assertEquals(225f to 0f, wheelSelection(Offset.Zero, 30f, 225f))
        val marker = wheelMarkerOffset(225f, 0.75f, 30f)
        val (hue, saturation) = wheelSelection(marker, 30f, 0f)
        assertEquals(225f, hue, 0.001f)
        assertEquals(0.75f, saturation, 0.001f)
    }

    @Test
    fun usesTheActiveAccentWhenAnOlderCustomColorIsStillStored() {
        val savedCustom = 0xFF35793F.toInt()
        val preset = ThemeDto(accent = 2, customColor = savedCustom)
        assertEquals(accentColors[2], preset.accentSeed())
        assertEquals(Color(savedCustom), preset.copy(accent = CUSTOM_ACCENT).accentSeed())
    }
}
