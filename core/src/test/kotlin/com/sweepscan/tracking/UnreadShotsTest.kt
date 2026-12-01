package com.sweepscan.tracking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnreadShotsTest {

    private val shots = UnreadShots<String>(max = 2)

    private fun ghost(id: Int, size: Float = 100f, visible: Boolean = true) =
        TrackView(-1, Box(0f, 0f, size, size / 2), null, counted = false, visible = visible, unreadable = true, ghost = id)

    @Test fun onlyReportedLabelsAreKept() {
        shots.update(listOf(ghost(1), ghost(2)), emptyList()) { "a" }
        assertTrue(shots.pictures().isEmpty())
        shots.update(listOf(ghost(2)), listOf(1)) { "b" }
        assertEquals(listOf("a"), shots.pictures())
    }

    @Test fun aClearlyLargerViewReplacesThePicture() {
        shots.update(listOf(ghost(1)), emptyList()) { "far" }
        shots.update(listOf(ghost(1, 105f)), emptyList()) { "same" }
        shots.update(listOf(ghost(1, 140f)), emptyList()) { "near" }
        shots.end(listOf(1))
        assertEquals(listOf("near"), shots.pictures())
    }

    @Test fun aLabelThatWasReadLeavesNoPicture() {
        shots.update(listOf(ghost(1)), emptyList()) { "a" }
        shots.update(emptyList(), emptyList()) { "b" }
        shots.end(listOf(1))
        assertTrue(shots.pictures().isEmpty())
    }

    @Test fun aPauseKeepsWhatWasReported() {
        shots.update(listOf(ghost(1), ghost(2)), emptyList()) { "a" }
        shots.update(listOf(ghost(2)), listOf(1)) { null }
        shots.end(emptyList())
        assertEquals(listOf("a"), shots.pictures())
    }

    @Test fun onlyTheNewestFewAreKept() {
        for (id in 1..3) {
            shots.update(listOf(ghost(id)), emptyList()) { "p$id" }
            shots.update(emptyList(), listOf(id)) { null }
        }
        assertEquals(listOf("p2", "p3"), shots.pictures())
        shots.clear()
        assertTrue(shots.pictures().isEmpty())
    }

    /** Through the tracker: a label located for a while but never read gets its picture. */
    @Test fun withTheTracker() {
        val tracker = BarcodeTracker(TrackerConfig())
        val box = Box(400f, 900f, 600f, 960f)
        val taken = UnreadShots<Box>()
        for (f in 0 until 80) {
            val dets = if (f < 30) listOf(Detection(null, box)) else emptyList()
            val r = tracker.update(dets, f * 50L, null, 1080, 1920)
            taken.update(r.tracks, tracker.endedUnread) { it }
        }
        taken.end(tracker.run { reset(); endedUnread })
        assertEquals(listOf(box), taken.pictures())
    }
}
