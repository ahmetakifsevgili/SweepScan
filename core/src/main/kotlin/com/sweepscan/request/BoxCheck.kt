package com.sweepscan.request

import java.text.Normalizer
import java.util.Locale

/**
 * Is the box in hand the one asked for? Compares what a request says (code, colour, size, as far
 * as it says them) with what is known about the box's barcode.
 */
object BoxCheck {

    enum class Result {
        /** Everything the request says agrees with the box. */
        MATCH,

        /** The right model, but the box's size is not known: look at the label. */
        SIZE_UNKNOWN,
        WRONG_SIZE,
        WRONG_COLOR,
        WRONG_MODEL,

        /** Nothing is known about this barcode. */
        UNKNOWN,
    }

    data class Box(val digits: String, val color: String?, val size: String?)

    fun check(digits: String, color: String?, size: String?, box: Box?): Result = when {
        box == null || box.digits.isEmpty() -> Result.UNKNOWN
        !sameModel(digits, box.digits) -> Result.WRONG_MODEL
        color != null && box.color != null && !sameColor(color, box.color) -> Result.WRONG_COLOR
        size == null -> Result.MATCH
        box.size == null -> Result.SIZE_UNKNOWN
        sameSize(size, box.size) -> Result.MATCH
        else -> Result.WRONG_SIZE
    }

    /** Leading zeros get lost in speech; a code asked without its last digits still names the model. */
    fun sameModel(asked: String, box: String): Boolean {
        val a = asked.trimStart('0')
        val b = box.trimStart('0')
        return a == b || (a.length >= 6 && b.startsWith(a))
    }

    fun sameColor(a: String, b: String): Boolean {
        val x = plain(a)
        val y = plain(b)
        return x == y || x in y || y in x
    }

    /** "SİYAH" and "SIYAH" are one colour: Turkish letters to plain ones. */
    private fun plain(s: String): String =
        Normalizer.normalize(s.uppercase(Locale.forLanguageTag("tr")), Normalizer.Form.NFD).filter { it in 'A'..'Z' }

    private fun sameSize(a: String, b: String): Boolean {
        fun n(s: String) = s.replace(',', '.').replace("½", ".5").toDoubleOrNull()
        val x = n(a)
        val y = n(b)
        return if (x != null && y != null) x == y else a.trim().equals(b.trim(), ignoreCase = true)
    }
}
