package es.ryoukai.spix.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionTest {

    private fun v(text: String) = Version.parse(text)!!

    @Test
    fun readsTagsAndNames() {
        assertEquals("1.0.0", v("v1.0.0").toString())
        assertEquals("1.0.0-rc.1", v("1.0.0-rc.1").toString())
        listOf("", "latest", "v", "1.0.0.", "1.0 beta").forEach { assertNull(it, Version.parse(it)) }
    }

    @Test
    fun comparesNumbersAndNotLetters() {
        assertTrue(v("0.10.0") > v("0.9.0"))
        assertTrue(v("1.0.0") > v("0.10.0"))
        assertTrue(v("1.0.1") > v("1.0"))
        assertEquals(0, v("1.0").compareTo(v("1.0.0")))
    }

    @Test
    fun aPreviewComesBeforeItsVersion() {
        assertTrue(v("1.0.0-rc.1") < v("1.0.0"))
        assertTrue(v("1.0.0-rc.2") > v("1.0.0-rc.1"))
        assertTrue(v("1.0.0-rc.1") > v("0.10.0"))
    }
}
