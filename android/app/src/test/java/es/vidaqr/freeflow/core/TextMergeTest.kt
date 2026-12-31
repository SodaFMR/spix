package es.vidaqr.freeflow.core

import org.junit.Assert.assertEquals
import org.junit.Test

class TextMergeTest {
    @Test fun emptyField() {
        val r = TextMerge.insert("", 0, 0, "Hola mundo.")
        assertEquals("Hola mundo.", r.text)
        assertEquals(11, r.cursor)
    }

    @Test fun appendsWithSpace() {
        val r = TextMerge.insert("Hola", 4, 4, "qué tal")
        assertEquals("Hola qué tal", r.text)
        assertEquals(12, r.cursor)
    }

    @Test fun unknownSelectionAppends() {
        assertEquals("Hola qué tal", TextMerge.insert("Hola", -1, -1, "qué tal").text)
    }

    @Test fun insertsInMiddleWithSpacesBothSides() {
        val r = TextMerge.insert("unotres", 3, 3, "dos")
        assertEquals("uno dos tres", r.text)
        assertEquals(8, r.cursor)
    }

    @Test fun replacesSelection() {
        assertEquals("Hola Ana", TextMerge.insert("Hola Pepe", 5, 9, "Ana").text)
    }

    @Test fun noSpaceBeforePunctuation() {
        assertEquals("Hola, qué tal", TextMerge.insert("Hola", 4, 4, ", qué tal").text)
    }

    @Test fun noSpaceAfterOpeningMark() {
        assertEquals("¿Vienes?", TextMerge.insert("¿", 1, 1, "Vienes?").text)
    }

    @Test fun keepsExistingWhitespace() {
        assertEquals("Hola qué", TextMerge.insert("Hola ", 5, 5, "qué").text)
    }

    @Test fun reversedSelectionIsNormalized() {
        assertEquals("Hola Ana", TextMerge.insert("Hola Pepe", 9, 5, "Ana").text)
    }

    @Test fun reportsInsertedSpan() {
        val r = TextMerge.insert("helloworld", 5, 5, "X")
        assertEquals("hello X world", r.text)
        assertEquals(" X ", r.text.substring(r.start, r.cursor))
    }

    @Test fun lowerCaseAfterCommaSemicolonOrColon() {
        assertEquals("Hola, te mando el presupuesto.", TextMerge.insert("Hola,", 5, 5, "Te mando el presupuesto.").text)
        assertEquals("Hola, te mando", TextMerge.insert("Hola, ", 6, 6, "Te mando").text)
        assertEquals("Vale; él viene", TextMerge.insert("Vale; ", 6, 6, "Él viene").text)
        assertEquals("mañana no", TextMerge.fit("Mañana no", "Nota: ", ""))
    }

    @Test fun capitalStaysWhereASentenceStarts() {
        assertEquals("Te mando", TextMerge.fit("Te mando", "", ""))
        assertEquals(" Te mando", TextMerge.fit("Te mando", "Hecho.", ""))
        assertEquals("Te mando", TextMerge.fit("Te mando", "Hola, Juan:\n", ""))
        assertEquals(" Juan", TextMerge.fit("Juan", "Hola", ""))
    }

    @Test fun capitalStaysInAcronymsAndEnglishI() {
        assertEquals("I think so", TextMerge.fit("I think so", "Bueno, ", ""))
        assertEquals("API nueva", TextMerge.fit("API nueva", "Bueno, ", ""))
        assertEquals("McDonald abre", TextMerge.fit("McDonald abre", "Bueno, ", ""))
        assertEquals("¿Vienes?", TextMerge.fit("¿Vienes?", "Oye, ", ""))
    }

    @Test fun blankDictationIsNoop() {
        val r = TextMerge.insert("abc", 1, 1, "   ")
        assertEquals("abc", r.text)
        assertEquals(1, r.cursor)
    }
}
