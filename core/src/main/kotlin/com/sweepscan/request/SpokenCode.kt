package com.sweepscan.request

import com.sweepscan.location.ModelText

/**
 * Finds the model in what a speech recogniser heard. A code is said in pieces and the recogniser
 * cuts them its own way ("0209 13 243 46", "iki yüz dokuz on üç bin iki yüz kırk üç kırk altı"), so
 * every run of neighbouring numbers is tried against the models the depot knows; only without a
 * match is the split guessed. The result is a suggestion: the operator confirms it.
 */
object SpokenCode {

    /** [known]: the depot has this model. [close]: one digit differs from what was heard. */
    data class Guess(val wanted: RequestParser.Wanted, val known: Boolean, val close: Boolean = false)

    private val TR = java.util.Locale.forLanguageTag("tr")
    private val UNITS = mapOf("bir" to 1, "iki" to 2, "üç" to 3, "dört" to 4, "beş" to 5, "altı" to 6, "yedi" to 7, "sekiz" to 8, "dokuz" to 9)
    private val TENS = mapOf("on" to 10, "yirmi" to 20, "otuz" to 30, "kırk" to 40, "elli" to 50, "altmış" to 60, "yetmiş" to 70, "seksen" to 80, "doksan" to 90)
    private val TOKEN = Regex("[0-9]+(?:[.,]5(?![0-9]))?|[\\p{L}]+")
    private const val MIN_DIGITS = 5
    private const val MAX_DIGITS = 10
    private const val MAX_GUESSES = 4
    /** A close match is only offered for codes long enough that one digit is not half of them. */
    private const val CLOSE_MIN = 7

    /** A number heard ("0209", "46", "42.5"), or a word between numbers. */
    private data class Part(val number: String?, val word: String?)

    /** [models]: the codes the depot knows, as digits. Best first; empty when no code was heard. */
    fun guesses(text: String, models: Collection<String>): List<Guess> {
        val parts = parts(text)
        val colour = colour(parts)
        val known = models.groupBy { it.trimStart('0') }.mapValues { it.value.first() }
        val exact = ArrayList<Pair<Int, Guess>>()
        val close = ArrayList<Pair<Int, Guess>>()
        for (from in parts.indices) {
            val run = StringBuilder()
            for (to in from until parts.size) {
                val n = parts[to].number ?: break
                if ('.' in n) break
                run.append(n)
                if (run.length > MAX_DIGITS) break
                val key = run.trimStart('0').toString()
                if (key.length < MIN_DIGITS) continue
                val size = sizeAfter(parts, to + 1)
                val hit = known[key]
                if (hit != null) {
                    exact += key.length to Guess(wanted(hit, size, colour), true)
                } else if (key.length >= CLOSE_MIN) {
                    for ((k, m) in known) if (k.length == key.length && differs(k, key) == 1) {
                        close += (key.length + if (size != null) 1 else 0) to Guess(wanted(m, size, colour), true, close = true)
                    }
                }
            }
        }
        val found = exact.ifEmpty { close }.sortedByDescending { it.first }.map { it.second }.distinctBy { it.wanted.digits }
        // Without a sure match, what was literally heard stays on offer.
        val heard = if (exact.isEmpty()) guess(parts, colour)?.let { Guess(it, false) } else null
        return found.take(MAX_GUESSES - 1) + listOfNotNull(heard)
    }

    /** Without known models: the longest run of numbers, its last two digits a size if enough remain. */
    fun guess(text: String): RequestParser.Wanted? = parts(text).let { guess(it, colour(it)) }

    private fun guess(parts: List<Part>, colour: String?): RequestParser.Wanted? {
        var run: IntRange? = null
        var i = 0
        while (i < parts.size) {
            var j = i
            while (j < parts.size && parts[j].number != null) j++
            if (j > i && (run == null || digits(parts, i until j).length > digits(parts, run).length)) run = i until j
            i = j + 1
        }
        run ?: return null
        val last = parts[run.last].number.orEmpty()
        val sizeLast = run.last > run.first && isSize(last)
        val before = if (sizeLast) digits(parts, run.first until run.last) else ""
        val all = digits(parts, run)
        return when {
            // "0209 13 243 46": the size is not part of the code.
            sizeLast && before.length in 6..MAX_DIGITS -> wanted(before, last, colour)
            all.length in MIN_DIGITS..MAX_DIGITS -> wanted(all, sizeAfter(parts, run.last + 1), colour)
            else -> null
        }
    }

    private fun colour(parts: List<Part>) = parts.mapNotNull { it.word?.uppercase(TR) }.firstOrNull { it in ModelText.COLOURS }

    private fun digits(parts: List<Part>, range: IntRange) = range.joinToString("") { parts[it].number.orEmpty() }.filter { it.isDigit() }

    private fun sizeAfter(parts: List<Part>, from: Int): String? =
        (from until parts.size).firstNotNullOfOrNull { i -> parts[i].number?.takeIf { isSize(it) } }

    private fun isSize(n: String) = n.substringBefore('.').let { it.length == 2 && it.toInt() in 17..50 }

    private fun wanted(digits: String, size: String?, colour: String?) = RequestParser.Wanted(digits, digits, size, colour)

    private fun differs(a: String, b: String) = a.indices.count { a[it] != b[it] }

    /** Numbers as digits (number words put together) and the other words, in order. */
    private fun parts(text: String): List<Part> {
        val tokens = TOKEN.findAll(text.lowercase(TR)).map { it.value }.toList()
        val out = ArrayList<Part>()
        var i = 0
        while (i < tokens.size) {
            val t = tokens[i]
            val size = out.lastOrNull()?.number
            if (t[0].isDigit()) {
                out += Part(t.replace(',', '.'), null)
                i++
            } else if (t == "sıfır") {
                out += Part("0", null)
                i++
            } else if (t == "buçuk" && size != null && '.' !in size && isSize(size)) {
                out[out.lastIndex] = Part("$size.5", null)
                i++
            } else {
                val (value, next) = number(tokens, i)
                out += if (next > i) Part(value.toString(), null) else Part(null, t)
                i = maxOf(next, i + 1)
            }
        }
        return out
    }

    /** One spoken number from [start] ("on üç bin iki yüz kırk üç"), and where it ends. */
    private fun number(tokens: List<String>, start: Int): Pair<Int, Int> {
        var i = start
        var thousands = 0
        var below = 0
        // What may still follow: 3 = hundreds, 2 = tens, 1 = units, 0 = nothing.
        var level = 3
        while (i < tokens.size) {
            val t = tokens[i]
            val unit = UNITS[t]
            if (t == "bin" && thousands == 0 && (below > 0 || i == start)) {
                thousands = maxOf(below, 1) * 1000
                below = 0
                level = 3
            } else if (t == "yüz" && level == 3) {
                below += 100
                level = 2
            } else if (unit != null && level == 3 && tokens.getOrNull(i + 1) == "yüz") {
                below += unit * 100
                level = 2
                i++
            } else if (t in TENS && level >= 2) {
                below += TENS.getValue(t)
                level = 1
            } else if (unit != null && level >= 1) {
                below += unit
                level = 0
            } else {
                break
            }
            i++
        }
        return (thousands + below) to i
    }
}
