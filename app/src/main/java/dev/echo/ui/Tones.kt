package dev.echo.ui

import kotlin.math.pow

/** sRGB relative luminance and contrast, independent of the UI renderer. */
internal fun luminanceOf(rgb: Int): Double {
    fun linear(shift: Int): Double {
        val c = ((rgb ushr shift) and 255) / 255.0
        return if (c <= .04045) c / 12.92 else ((c + .055) / 1.055).pow(2.4)
    }
    return .2126 * linear(16) + .7152 * linear(8) + .0722 * linear(0)
}

internal fun contrastOf(a: Int, b: Int): Double {
    val x = luminanceOf(a)
    val y = luminanceOf(b)
    return (maxOf(x, y) + .05) / (minOf(x, y) + .05)
}

internal fun shade(rgb: Int, toward: Int, percent: Int): Int {
    fun ch(i: Int) =
        (((rgb ushr i and 255) * (100 - percent) + (toward ushr i and 255) * percent + 50) /
            100) shl i
    return (255 shl 24) or ch(16) or ch(8) or ch(0)
}

internal data class Tones(val background: Int, val accent: Int)

internal fun readableTones(
    dominant: Int,
    accent: Int,
    light: Boolean,
    black: Boolean,
    dynamic: Boolean,
): Tones {
    val paper = if (light) -1 else 0xff000000.toInt()
    val ink = if (light) 0xff000000.toInt() else -1
    val fallback = if (light) 0xffeceff1.toInt() else if (black) paper else 0xff26262e.toInt()
    var bg =
        if (dynamic) shade(dominant, paper, if (black) 86 else if (light) 74 else 60) else fallback
    var adjusted = accent
    while (contrastOf(ink, bg) < 10) bg = shade(bg, paper, 10)
    // Account for elevated surfaces as well as both ends of a player gradient.
    val raised = if (light) 0xffe6e9e4.toInt() else 0xff242424.toInt()
    for (i in 0..100 step 2) {
        adjusted = shade(accent, ink, i)
        if (contrastOf(adjusted, bg) >= 5.0 && contrastOf(adjusted, raised) >= 4.5) break
    }
    return Tones(bg, adjusted)
}
