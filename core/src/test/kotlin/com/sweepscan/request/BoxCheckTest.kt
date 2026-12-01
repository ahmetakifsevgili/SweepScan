package com.sweepscan.request

import com.sweepscan.request.BoxCheck.Box
import com.sweepscan.request.BoxCheck.Result
import com.sweepscan.request.BoxCheck.check
import org.junit.Assert.assertEquals
import org.junit.Test

class BoxCheckTest {

    private val box = Box("01592010", "BEYAZ", "41")

    @Test fun everythingAgrees() {
        assertEquals(Result.MATCH, check("01592010", "BEYAZ", "41", box))
        assertEquals(Result.MATCH, check("1592010", null, "41", box)) // the zero lost in speech
        assertEquals(Result.MATCH, check("01592010", null, null, box)) // no size asked
    }

    @Test fun namesWhatDiffers() {
        assertEquals(Result.WRONG_SIZE, check("01592010", "BEYAZ", "40", box))
        assertEquals(Result.WRONG_COLOR, check("01592010", "SİYAH", "41", box))
        assertEquals(Result.WRONG_MODEL, check("01592000", "BEYAZ", "41", box))
        assertEquals(Result.UNKNOWN, check("01592010", null, "41", null))
        assertEquals(Result.SIZE_UNKNOWN, check("01592010", null, "41", box.copy(size = null)))
    }

    @Test fun writtenDifferently() {
        assertEquals(Result.MATCH, check("01592010", "siyah", "38,5", Box("01592010", "SİYAH", "38.5")))
        assertEquals(Result.MATCH, check("01592010", "SIYAH", "38", Box("01592010", "SİYAH", "38.0")))
        assertEquals(Result.MATCH, check("01592010", "SİYAH", "38", Box("01592010", "SİYAH AÇMA", "38")))
    }

    /** A short number must never stand for a whole code. */
    @Test fun shortCodesMustBeExact() {
        assertEquals(Result.WRONG_MODEL, check("15920", null, null, box))
        assertEquals(Result.MATCH, check("015920", null, null, Box("015920", null, null)))
    }
}
