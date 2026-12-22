package dev.echo

import dev.echo.ui.*
import org.junit.Assert.*
import org.junit.Test

class TonesTest {
    @Test
    fun highContrastForArtworkAndButtons() {
        for (light in listOf(true, false)) for (black in listOf(false, true)) for (dynamic in
            listOf(false, true)) {
            for (rgb in listOf(0, 0x808080, 0xff0000, 0x00ff00, 0x0000ff, 0xffff00, 0xffffff)) {
                for (fixed in listOf(0, 0x161622, 0xeeeeee, rgb)) {
                    val t = readableTones(rgb, fixed, light, black, dynamic)
                    assertTrue(contrastOf(t.accent, t.background) >= 4.5)
                    assertTrue(contrastOf(t.accent, if (light) -1 else 0) >= 4.5)
                    assertTrue(contrastOf(if (light) 0 else -1, t.background) >= 9.99)
                }
            }
        }
    }

    @Test
    fun fixedBackgroundIgnoresCover() {
        assertEquals(
            readableTones(0, 0x456789, false, false, false),
            readableTones(-1, 0x456789, false, false, false),
        )
        assertEquals(0xff000000.toInt(), readableTones(-1, 0xffffff, false, true, false).background)
    }
}
