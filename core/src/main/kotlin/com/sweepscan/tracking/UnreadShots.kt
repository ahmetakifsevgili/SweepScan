package com.sweepscan.tracking

/**
 * Keeps a picture of each label that was seen but never read, so the operator can be shown which
 * boxes they were: one picture per label while it is followed, renewed when the label is seen
 * clearly larger; kept for good only once the label is reported as unread. [T] is the picture.
 */
class UnreadShots<T>(private val max: Int = 4) {

    private class Live<T>(val picture: T, val area: Float)

    private val live = HashMap<Int, Live<T>>()
    private val kept = ArrayList<T>()

    /** The pictures of labels reported as unread, newest last. */
    @Synchronized
    fun pictures(): List<T> = kept.toList()

    /**
     * One frame: [tracks] in view, [ended] = the labels reported unread in it. [cut] takes the
     * picture (null = not now); it is called at most [PER_FRAME] times a frame.
     */
    @Synchronized
    fun update(tracks: List<TrackView>, ended: List<Int>, cut: (Box) -> T?) {
        keep(ended)
        val ghosts = tracks.filter { it.unreadable }
        // A label that turned out readable is no longer followed.
        live.keys.retainAll(ghosts.map { it.ghost }.toSet())
        var cuts = 0
        for (g in ghosts) {
            if (!g.visible || cuts >= PER_FRAME) continue
            val area = g.box.width * g.box.height
            val old = live[g.ghost]
            if (old != null && area < old.area * LARGER) continue
            if (old == null && live.size >= MAX_LIVE) continue
            cuts++
            cut(g.box)?.let { live[g.ghost] = Live(it, area) }
        }
    }

    /** Tracking ended: what was reported then is kept, the rest forgotten. */
    @Synchronized
    fun end(ended: List<Int>) {
        keep(ended)
        live.clear()
    }

    /** A new row, or the boxes are being swept again. */
    @Synchronized
    fun clear() {
        live.clear()
        kept.clear()
    }

    private fun keep(ended: List<Int>) {
        for (id in ended) live.remove(id)?.let { kept += it.picture }
        while (kept.size > max) kept.removeAt(0)
    }

    private companion object {
        const val PER_FRAME = 2
        const val MAX_LIVE = 12
        const val LARGER = 1.3f
    }
}
