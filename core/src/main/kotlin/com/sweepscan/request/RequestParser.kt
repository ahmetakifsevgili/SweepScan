package com.sweepscan.request

import com.sweepscan.location.ModelText

/**
 * Reads what the shop floor asks for in the WhatsApp group ("0209 13243 siyah açma 46"): the
 * model code (two groups of digits, 6–10 in all), the size after it and a colour. Voice messages
 * are recognised by WhatsApp's notification text ("🎤 Sesli mesaj (0:04)").
 */
object RequestParser {

    data class Wanted(val model: String, val digits: String, val size: String?, val color: String?)

    private val MODEL = Regex("(?<![0-9])([0-9]{3,4})[ .\\-]?([0-9]{3,6})(?![0-9])")
    private val SIZE = Regex("(?<![0-9])([1-5][0-9])(?:[.,]5|½)?(?![0-9])")
    private val WORD = Regex("[A-ZÇĞİÖŞÜ]{3,}")
    private val TR = java.util.Locale.forLanguageTag("tr")

    // A phone number written in the group ("0532 123 45 67", "+90 212 555 12 34") reads like a code.
    // All in one piece, or with a break between all its parts: "0532 12345 46" is a code and a size.
    private val PHONE = Regex(
        "(?<![0-9+])(?:[+]90[ .-]?[(]?[2-5][0-9]{2}|0?[ .]?[(]?5[0-9]{2})" +
            "(?:[0-9]{7}|[)]?[ .-][0-9]{3}[ .-][0-9]{2}[ .-][0-9]{2})(?![0-9])",
    )

    /** Every model code in a message, each with the size and colour written after it. */
    fun parse(message: String): List<Wanted> {
        val text = message.replace(PHONE, " ; ")
        val out = ArrayList<Wanted>()
        val matches = MODEL.findAll(text).filter { (it.groupValues[1] + it.groupValues[2]).length in 6..10 }.toList()
        for ((i, m) in matches.withIndex()) {
            // What follows the code, up to the next code: "siyah açma 46".
            val rest = text.substring(m.range.last + 1, matches.getOrNull(i + 1)?.range?.first ?: text.length)
            val size = SIZE.findAll(rest).map { it.value }.firstOrNull { it.take(2).toInt() in 17..50 }
            val colour = WORD.findAll(rest.uppercase(TR)).map { it.value }.firstOrNull { it in ModelText.COLOURS }
            val model = m.groupValues[1] + " " + m.groupValues[2]
            out += Wanted(model, model.filter { it.isDigit() }, size?.replace(',', '.'), colour)
        }
        return out.distinctBy { it.digits }
    }

    /**
     * What the speech recogniser heard ("0209 13243 46", "0209 13 243 46", "iki yüz dokuz …"): the code
     * if it reads like one, otherwise the numbers said, put together ([SpokenCode]).
     */
    fun parseSpoken(text: String): Wanted? = parse(text).firstOrNull() ?: SpokenCode.guess(text)

    private val PRODUCTS = setOf(
        "açma", "ayakkabı", "bot", "çizme", "terlik", "sandalet", "spor", "sneaker", "topuklu", "babet",
        "loafer", "stiletto", "çanta", "postal", "makosen", "oxford", "klasik", "deri", "süet",
    )
    private val TOKEN = Regex("[\\p{L}]+|[0-9]+(?:[.,:][0-9]+)*")
    private val SIZE_WORD = Regex("([1-5][0-9])(?:[.,]5)?")
    private const val SHORT_MESSAGE = 8

    /**
     * Asks for a shoe without its code ("siyah açma 46"): two of a colour, a kind of shoe and a size,
     * in a short message. Such a request is kept to be given a code, instead of being dropped.
     */
    fun codeless(text: String): Boolean {
        if (isVoice(text) || parse(text).isNotEmpty()) return false
        val words = TOKEN.findAll(text.lowercase(TR)).map { it.value }.toList()
        if (words.size !in 2..SHORT_MESSAGE) return false
        val colour = words.any { it.uppercase(TR) in ModelText.COLOURS }
        val product = words.any { it in PRODUCTS }
        val (size, _) = sizeAndColor(text)
        return listOf(colour, product, size != null).count { it } >= 2
    }

    /** The size and colour in a message without a code. */
    fun sizeAndColor(text: String): Pair<String?, String?> {
        val words = TOKEN.findAll(text.lowercase(TR)).map { it.value }.toList()
        val size = words.firstOrNull { SIZE_WORD.matches(it) && it.take(2).toInt() in 17..50 }?.replace(',', '.')
        return size to words.map { it.uppercase(TR) }.firstOrNull { it in ModelText.COLOURS }
    }

    fun isVoice(text: String): Boolean {
        val t = text.lowercase(TR)
        return "🎤" in text || "sesli mesaj" in t || "ses kaydı" in t || "voice message" in t || "audio" in t
    }
}
