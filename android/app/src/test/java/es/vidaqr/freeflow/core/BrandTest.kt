package es.vidaqr.freeflow.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrandTest {

    @Test fun `the maker decides, and the brand when the maker is unknown`() {
        assertEquals(Brand.GOOGLE, Brand.of("Google", "google"))
        assertEquals(Brand.SAMSUNG, Brand.of("samsung", "samsung"))
        assertEquals(Brand.XIAOMI, Brand.of("Xiaomi", "POCO"))
        assertEquals(Brand.HONOR, Brand.of("HONOR", "HONOR"))
        assertEquals(Brand.HONOR, Brand.of("HUAWEI", "HUAWEI"))
        assertEquals(Brand.OPPO, Brand.of("OnePlus", "OnePlus"))
        assertEquals(Brand.VIVO, Brand.of("vivo", "iQOO"))
        assertEquals(Brand.MOTOROLA, Brand.of("motorola", "motorola"))
        assertEquals(Brand.XIAOMI, Brand.of("unknown", "Redmi"))
        assertEquals(Brand.OTHER, Brand.of("Nothing", "Nothing"))
    }

    @Test fun `Google and Motorola leave the apps alone`() {
        assertFalse(Brand.GOOGLE.closesApps)
        assertFalse(Brand.MOTOROLA.closesApps)
        assertFalse(Brand.OTHER.closesApps)
        assertTrue(Brand.XIAOMI.closesApps)
    }
}
