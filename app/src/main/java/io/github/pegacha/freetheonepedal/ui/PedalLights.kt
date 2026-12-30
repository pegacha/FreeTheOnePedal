package io.github.pegacha.freetheonepedal.ui

import androidx.compose.ui.graphics.Color
import io.github.pegacha.freetheonepedal.protocol.LedColor

/** A colour of the pedal's light: the value it is sent, and how that looks to the eye. */
data class PedalLight(val name: String, val led: LedColor, val screen: Color)

private fun light(name: String, led: Int, screen: Long) =
    PedalLight(name, LedColor(led shr 16, (led shr 8) and 0xFF, led and 0xFF), Color(0xFF000000 or screen))

/** The editor's own palette. */
val PedalLights = listOf(
    light("Red", 0xFF0000, 0xFF0619),
    light("Orange", 0xFF3F00, 0xE75116),
    light("Yellow", 0x9FFF00, 0xFFE12A),
    light("Green", 0x00FF00, 0x00F642),
    light("Cyan", 0x0FFF2F, 0x00FBCD),
    light("Azure", 0x00FFFF, 0x009DFC),
    light("Blue", 0x0000FF, 0x0044FB),
    light("Purple", 0x2F00FF, 0x6C64FB),
    light("Magenta", 0xFF00FF, 0xE040D0),
    light("Pink", 0xBFBFBF, 0xFF8BFC),
    light("Dark red", 0x110000, 0x871218),
    light("Dark orange", 0x111100, 0x7A3616),
    light("Dark yellow", 0x112200, 0x85771C),
    light("Dark green", 0x001100, 0x05802D),
    light("Dark cyan", 0x002206, 0x00826E),
    light("Dark azure", 0x001919, 0x005882),
    light("Dark blue", 0x000011, 0x002E82),
    light("Dark purple", 0x050011, 0x433E82),
    light("Dark magenta", 0x0A000A, 0x851A6B),
    light("Dark pink", 0x0B0B0B, 0x845083),
    light("Off", 0x000000, 0x595959),
)

fun LedColor.onScreen(): Color = PedalLights.firstOrNull { it.led == this }?.screen ?: Color(red, green, blue)
