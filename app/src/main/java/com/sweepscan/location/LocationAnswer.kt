package com.sweepscan.location

/**
 * The short answer to "where is this model?" for places outside the search screen (request
 * notifications): the nearest place holding it, where along that row, which model from the left,
 * the sizes seen, and how many places hold it in all.
 */
object LocationAnswer {

    data class Answer(
        val model: String?,
        val color: String?,
        val code: LocationCode,
        val along: Float?,
        val ordinal: Int?,
        val sizes: List<String>,
        val places: Int,
    )

    /** Another model in the same size, on a shelf now. */
    data class Near(val model: String, val color: String?, val size: String)

    /**
     * When [model] is not there in [size]: models of the same group (the code's first part) seen in that
     * size, the closest codes first. Runs on the database thread.
     */
    fun near(dao: LocationDao, layout: SiteLayout, model: String, size: String, max: Int = 4): List<Near> {
        val group = model.substringBefore(' ', "")
        if (group.isEmpty()) return emptyList()
        val digits = model.filter { it.isDigit() }
        val number = digits.toLongOrNull() ?: return emptyList()
        return dao.nearModels("$group ", size, digits).filter { layout.contains(it.code) }
            .mapNotNull { s -> s.model?.let { Near(it, s.color, size) } }
            .distinct()
            .sortedBy { n -> n.model.filter { it.isDigit() }.toLongOrNull()?.let { kotlin.math.abs(it - number) } ?: Long.MAX_VALUE }
            .take(max)
    }

    /** Runs on the database thread. */
    fun find(dao: LocationDao, layout: SiteLayout, digits: String): Answer? {
        val rows = dao.findByModel(digits).filter { layout.contains(it.code) }
        if (rows.isEmpty()) return null
        val codes = rows.map { it.code }.toSet()
        val nearest = codes.minBy { RouteFinder.route(layout, it)?.length ?: Float.MAX_VALUE }
        val items = rows.filter { it.code == nearest }
        val along = if (layout.wholeRow(nearest)) {
            RowPosition.fraction(items.minOf { it.firstOrder }, items.maxOf { maxOf(it.lastOrder, it.firstOrder) }, items.first().total ?: 0)
        } else {
            null
        }
        val contents = dao.column(nearest.depot, nearest.row, nearest.column)
        fun key(s: SightingWithModel) = s.model?.let { m -> listOfNotNull(m, s.color).joinToString(" · ") } ?: s.barcode
        val ordinals = RowPosition.modelOrdinals(contents.map { Triple(it.barcode, key(it), it.firstOrder) })
        val ordinal = items.mapNotNull { ordinals[it.barcode] }.minOrNull()
        val sizes = rows.mapNotNull { it.size }.distinct().sortedBy { it.toFloatOrNull() ?: 999f }
        return Answer(items.first().model, items.first().color, nearest, along, ordinal, sizes, codes.size)
    }
}
