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

    @Test fun blankDictationIsNoop() {
        val r = TextMerge.insert("abc", 1, 1, "   ")
        assertEquals("abc", r.text)
        assertEquals(1, r.cursor)
    }
}
