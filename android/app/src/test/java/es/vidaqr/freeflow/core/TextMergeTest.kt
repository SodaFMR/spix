package es.vidaqr.freeflow.core

import org.junit.Assert.assertEquals
import org.junit.Test

class TextMergeTest {
    @Test fun emptyField() {
        val r = TextMerge.insert("", 0, 0, "Hello team.")
        assertEquals("Hello team.", r.text)
        assertEquals(11, r.cursor)
    }

    @Test fun appendsWithSpace() {
        val r = TextMerge.insert("Hey", 3, 3, "you there")
        assertEquals("Hey you there", r.text)
        assertEquals(13, r.cursor)
    }

    @Test fun unknownSelectionAppends() {
        assertEquals("Hey you there", TextMerge.insert("Hey", -1, -1, "you there").text)
    }

    @Test fun insertsInMiddleWithSpacesBothSides() {
        val r = TextMerge.insert("onethree", 3, 3, "two")
        assertEquals("one two three", r.text)
        assertEquals(8, r.cursor)
    }

    @Test fun replacesSelection() {
        assertEquals("Hello Ann", TextMerge.insert("Hello Pete", 6, 10, "Ann").text)
    }

    @Test fun noSpaceBeforePunctuation() {
        assertEquals("Hello, you there", TextMerge.insert("Hello", 5, 5, ", you there").text)
    }

    @Test fun noSpaceAfterOpeningMark() {
        assertEquals("¿Vienes?", TextMerge.insert("¿", 1, 1, "Vienes?").text)
    }

    @Test fun keepsExistingWhitespace() {
        assertEquals("Hey you", TextMerge.insert("Hey ", 4, 4, "you").text)
    }

    @Test fun reversedSelectionIsNormalized() {
        assertEquals("Hello Ann", TextMerge.insert("Hello Pete", 10, 6, "Ann").text)
    }

    @Test fun reportsInsertedSpan() {
        val r = TextMerge.insert("helloworld", 5, 5, "X")
        assertEquals("hello X world", r.text)
        assertEquals(" X ", r.text.substring(r.start, r.cursor))
    }

    @Test fun lowerCaseAfterCommaSemicolonOrColon() {
        assertEquals("Hello, here is the quote.", TextMerge.insert("Hello,", 6, 6, "Here is the quote.").text)
        assertEquals("Hello, here is", TextMerge.insert("Hello, ", 7, 7, "Here is").text)
        assertEquals("Vale; él viene", TextMerge.insert("Vale; ", 6, 6, "Él viene").text)
        assertEquals("not today", TextMerge.fit("Not today", "Note: ", ""))
    }

    @Test fun capitalStaysWhereASentenceStarts() {
        assertEquals("Here is", TextMerge.fit("Here is", "", ""))
        assertEquals(" Here is", TextMerge.fit("Here is", "Done.", ""))
        assertEquals("Here is", TextMerge.fit("Here is", "Hello, John:\n", ""))
        assertEquals(" John", TextMerge.fit("John", "Hello", ""))
    }

    @Test fun capitalStaysInAcronymsAndEnglishI() {
        assertEquals("I think so", TextMerge.fit("I think so", "Well, ", ""))
        assertEquals("API keys", TextMerge.fit("API keys", "Well, ", ""))
        assertEquals("McDonald opens", TextMerge.fit("McDonald opens", "Well, ", ""))
        assertEquals("¿Vienes?", TextMerge.fit("¿Vienes?", "Oye, ", ""))
    }

    @Test fun blankDictationIsNoop() {
        val r = TextMerge.insert("abc", 1, 1, "   ")
        assertEquals("abc", r.text)
        assertEquals(1, r.cursor)
    }
}
