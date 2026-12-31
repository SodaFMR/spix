package es.vidaqr.freeflow.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.pow

class PaletteTest {

    private fun rgb(hex: String) = hex.toLong(16).toInt()

    private fun colors(palette: Int, night: Boolean): Map<String, Int> =
        Regex("name=\"(\\w+)\">#(\\w+)").findAll(File("src/main/palettes/values-mcc$palette${if (night) "-night" else ""}/colors.xml").readText())
            .associate { it.groupValues[1] to rgb(it.groupValues[2]) }

    private fun contrast(a: Int, b: Int): Double {
        fun light(c: Int) = listOf(16 to 0.2126, 8 to 0.7152, 0 to 0.0722).sumOf { (shift, weight) ->
            val v = (c shr shift and 0xFF) / 255.0
            weight * if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        } + 0.05
        return maxOf(light(a) / light(b), light(b) / light(a))
    }

    @Test fun `every palette has a folder by day and by night, with the same colours`() {
        val folders = File("src/main/palettes").list()!!.toSet()
        assertEquals(Palette.ALL.flatMap { listOf("values-mcc$it", "values-mcc$it-night") }.toSet(), folders)
        val names = colors(Palette.GREY, false).keys
        assertTrue("accent" in names && "glow_5" in names)
        for (p in Palette.ALL) for (night in listOf(false, true)) assertEquals(names, colors(p, night).keys)
    }

    @Test fun `the texts can be read on their backgrounds`() {
        for (p in Palette.ALL) for (night in listOf(false, true)) {
            val c = colors(p, night)
            for ((ink, paper) in listOf("on_accent" to "accent", "on_tonal" to "tonal", "on_done" to "done")) {
                assertTrue("$p $night $ink", contrast(c[ink]!!, c[paper]!!) >= 4.5)
            }
            // The titles of the sections, on the static background.
            assertTrue("$p $night", contrast(c["accent"]!!, rgb(if (night) "FF191A17" else "FFF0EEE9")) >= 4.5)
        }
    }

    @Test fun `each palette is the closest one to its own colours`() {
        for (p in Palette.ALL) for (night in listOf(false, true)) for (name in listOf("accent", "glow_3")) {
            assertEquals("$p $night $name", p, Palette.nearest(colors(p, night)[name]!!))
        }
    }

    @Test fun `the accents of real phones`() {
        assertEquals(108, Palette.nearest(rgb("FF1A73E8"))) // Google's blue
        assertEquals(107, Palette.nearest(rgb("FF008577"))) // Android 11 as it comes
        assertEquals(108, Palette.nearest(rgb("FF0381FE"))) // Samsung
        assertEquals(103, Palette.nearest(rgb("FFFF6900"))) // Xiaomi
        assertEquals(Palette.GREY, Palette.nearest(rgb("FF000000")))
        assertEquals(Palette.GREY, Palette.nearest(rgb("FFFFFFFF")))
    }
}
