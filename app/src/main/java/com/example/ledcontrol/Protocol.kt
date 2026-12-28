package com.example.ledcontrol

import kotlin.math.ceil

data class Mode(val label: String, val value: String)

// Mode lists and their wire values, recovered from the mini program bundle.
val SINGLE_MODES = listOf(
    Mode("Mode 1", "C9"), Mode("Mode 2", "CA"), Mode("Mode 3", "CB"), Mode("Mode 4", "CC"),
    Mode("Mode 5", "CD"), Mode("Electronic", "CE"), Mode("Static", "01"), Mode("Breathe", "02"),
    Mode("Flash", "03"), Mode("Tail", "04"), Mode("Flow", "05"), Mode("Stack", "06"),
    Mode("Horse race", "07"), Mode("Chase", "08"), Mode("Curtain call", "09")
)

val TWO_MODES = listOf(
    Mode("Gradient", "01"), Mode("Jump", "02"), Mode("Breathe", "03"), Mode("Running", "04"),
    Mode("Chase", "05"), Mode("Flow", "06"), Mode("Running water", "07")
)

val COLORFUL_MODES = listOf(
    Mode("7-color gradient", "01"), Mode("7-color iridescence", "02"), Mode("7-color strobe", "03"),
    Mode("7-color transition", "04"), Mode("7-color spotlight", "05"),
    Mode("3-color P/G/Y flowing water", "07"), Mode("3-color P/R/G/B chase", "08"),
    Mode("3-color Y/G/P chase", "09"), Mode("3-color R/G/B gradient", "0A"),
    Mode("3-color Y/G/P gradient", "0B"), Mode("3-color RGB strobe", "0C"),
    Mode("3-color YGP flashing", "0D"), Mode("3-color RGB kaleidoscope", "0E"),
    Mode("3-color YGP iridescent", "0F")
)

val CUSTOM_MODES = listOf(
    Mode("Static", "01"), Mode("Breathe", "02"), Mode("Flash", "03"), Mode("Tail", "04"),
    Mode("Flow", "05"), Mode("Stack", "06"), Mode("Horse race", "07"), Mode("Electronic", "08"),
    Mode("Beat", "09")
)

val PRESET_COLORS = listOf(
    "#ffffff", "#0000ff", "#ff01eb", "#ff005f", "#ff0000", "#01e9d8",
    "#00bdff", "#8dff00", "#00ff33", "#ffa000", "#be00ff"
)

val CUSTOM_SUGGESTIONS = listOf(
    "#ffffff", "#000000", "#0000ff", "#ff01eb", "#ff005f", "#ff0000",
    "#01e9d8", "#00bdff", "#8dff00", "#00ff33", "#ffa000", "#be00ff"
)

// 17 LED positions (ids 01..11, in id order) on a 380x640 canvas, as in the mini program editor.
val LED_POSITIONS = listOf(
    292f to 590f, // 01
    272f to 462f, // 02
    246f to 348f, // 03
    134f to 348f, // 04
    106f to 462f, // 05
    86f to 590f,  // 06
    222f to 242f, // 07
    160f to 242f, // 08
    190f to 176f, // 09
    234f to 128f, // 0A
    300f to 128f, // 0B
    324f to 232f, // 0C
    190f to 76f,  // 0D
    146f to 128f, // 0E
    80f to 128f,  // 0F
    54f to 232f,  // 10
    190f to 20f   // 11
)

object Proto {
    /** "#RRGGBB" -> "GGRRBB" (the device wants GRB byte order). */
    fun grb(hex: String): String {
        val h = hex.removePrefix("#").uppercase().padEnd(6, '0').take(6)
        return h.substring(2, 4) + h.substring(0, 2) + h.substring(4, 6)
    }

    /** "GGRRBB" -> "#RRGGBB". */
    fun grbToRgb(grb: String): String {
        val g = grb.substring(0, 2)
        val r = grb.substring(2, 4)
        val b = grb.substring(4, 6)
        return "#$r$g$b".uppercase()
    }

    /** 0..1 -> hex 01..64 (ceil(value*100)). */
    fun levelHex(v: Float): String = "%02x".format(ceil(v * 100.0).toInt().coerceIn(1, 100))

    fun mainFrame(
        cls: String, model: String, color1: String, color2: String,
        brightHex: String, speedHex: String, dirHex: String
    ): String = "55AA020B" + cls + model + grb(color1) +
        (if (cls == "01") "000000" else grb(color2)) + brightHex + speedHex + dirHex + "0000"

    fun brightnessFrame(b: String) = "55AA0301${b}0000"
    fun speedFrame(s: String) = "55AA0401${s}0000"
    fun directionFrame(d: String) = "55AA0501${d}0000"
    fun powerFrame(on: Boolean) = "55AA0601" + (if (on) "01" else "00") + "00"
    fun getStateFrame() = "55AA0101000000"

    /** Per-LED color while editing custom mode. id = "01".."11". */
    fun customLedFrame(id: String, color: String): String {
        val off = color.equals("#000000", true)
        return "55AA0705" + id + (if (off) "00" else "01") + grb(color) + "0000"
    }

    fun customModelFrame(model: String) = "55AA0A01" + model + "0000"
    fun customClearFrame() = "55AA0901000000"

    /** Full custom pattern. colorsById must be 17 colors (id 01..11). dirHex: "01" forward, "00" reverse. */
    fun customPatternFrame(
        colorsById: List<String>, model: String, brightHex: String, speedHex: String, dirHex: String
    ): String = "55AA0837" + colorsById.joinToString("") { grb(it) } + model + brightHex + speedHex + dirHex + "0000"
}
