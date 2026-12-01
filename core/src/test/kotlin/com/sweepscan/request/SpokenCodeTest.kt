package com.sweepscan.request

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpokenCodeTest {

    private val models = listOf("020913243", "01592010", "0159201", "0169051", "178137581")

    private fun best(text: String) = SpokenCode.guesses(text, models).first()

    @Test fun anySplitFindsAKnownModel() {
        for (said in listOf("0209 13243 46", "0209 13 243 46", "209 13 243 46", "02 09 132 43 46", "0 2 0 9 1 3 2 4 3 46")) {
            val g = best(said)
            assertTrue(said, g.known && !g.close)
            assertEquals(said, "020913243", g.wanted.digits)
            assertEquals(said, "46", g.wanted.size)
        }
    }

    @Test fun numbersSaidAsWords() {
        val g = best("iki yüz dokuz on üç bin iki yüz kırk üç siyah açma kırk altı")
        assertEquals("020913243", g.wanted.digits)
        assertEquals("46", g.wanted.size)
        assertEquals("SİYAH", g.wanted.color)
        assertEquals("020913243", best("sıfır iki sıfır dokuz on üç iki yüz kırk üç kırk altı").wanted.digits)
        assertEquals("42.5", best("0169 051 kırk iki buçuk").wanted.size)
    }

    @Test fun theLongerModelWins() {
        val g = best("0159 2010 41")
        assertEquals("01592010", g.wanted.digits)
        assertEquals("41", g.wanted.size)
    }

    @Test fun oneDigitHeardWrongIsOfferedNotTaken() {
        val list = SpokenCode.guesses("0209 13 248 46", models)
        assertTrue(list.first().close)
        assertEquals("020913243", list.first().wanted.digits)
        // What was heard is there too.
        assertFalse(list.last().known)
        assertEquals("020913248", list.last().wanted.digits)
    }

    @Test fun unknownModelIsSplitByItsSize() {
        val g = SpokenCode.guesses("0209 13 243 46", emptyList()).single()
        assertFalse(g.known)
        assertEquals("020913243", g.wanted.digits)
        assertEquals("46", g.wanted.size)
    }

    @Test fun noCode() {
        assertTrue(SpokenCode.guesses("siyah açma kırk altı", models).isEmpty())
        assertTrue(SpokenCode.guesses("", models).isEmpty())
        assertNull(SpokenCode.guess("tamam abi bir bakayım"))
    }
}
