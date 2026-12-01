package com.sweepscan.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.sweepscan.R
import com.sweepscan.SweepScanApp
import com.sweepscan.location.ColumnRecorder
import com.sweepscan.location.LocationCode
import com.sweepscan.location.ModelText
import com.sweepscan.location.ShelfMemory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import com.sweepscan.tracking.Box
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The find screen on the device (debug build, its own data): a model's label, the plate of its
 * place and the row from the front or the shelf photo; several models are a list first; and the
 * three tabs.
 */
@RunWith(AndroidJUnit4::class)
class FindScreenTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    @get:Rule
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = ApplicationProvider.getApplicationContext<SweepScanApp>()

    @Before
    fun seed() {
        instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_WAKEUP").close()
        app.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("guide_shown", true).putBoolean("onboarded", true).commit()
        // The real map, not the sample data another test may have left on.
        if (app.demoMode) {
            val off = CountDownLatch(1)
            instrumentation.runOnMainSync { app.setDemoMode(false) { off.countDown() } }
            assertTrue(off.await(10, TimeUnit.SECONDS))
        }
        val store = app.locations
        store.learnModel("4731710559905", ModelText("0177 0420", "KAHVE", "36"), "test")
        store.learnModel("4731710559912", ModelText("0177 0420", "KAHVE", "37"), "test")
        val done = CountDownLatch(1)
        // A column of a row with columns when the layout has one ("row·column"), else a whole row.
        val layout = store.layout
        val row = layout.depots.flatMap { d -> d.rows.map { d to it } }.maxBy { it.second.columns }
        target = LocationCode(row.first.code, row.second.name.uppercase(), minOf(2, row.second.columns))
        store.saveSnapshot(ColumnRecorder.Snapshot(target, listOf("4731710559905", "4731710559912"), System.currentTimeMillis())) { done.countDown() }
        assertTrue(done.await(10, TimeUnit.SECONDS))
    }

    private lateinit var target: LocationCode

    private fun waitTag(tag: String, ms: Long = 8000) =
        compose.waitUntil(ms) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun answerShowsLabelPlateAndRow() {
        ActivityScenario.launch<FindActivity>(FindActivity.intent(app, "0177 0420")).use {
            waitTag("answer")
            compose.onNodeWithTag("answer_place").assertIsDisplayed()
            compose.onNodeWithTag("elevation").assertIsDisplayed()
            compose.onNodeWithTag("btn_camera").assertIsDisplayed()
            shot("find-answer")
        }
    }

    /** Two models start the same: the list first, then the one tapped. */
    @Test
    fun severalModelsAreListed() {
        app.locations.learnModel("4731710559950", ModelText("0177 0499", "MAVİ", "40"), "test")
        val done = CountDownLatch(1)
        app.locations.saveSnapshot(ColumnRecorder.Snapshot(LocationCode("B", "5", 1), listOf("4731710559950"), System.currentTimeMillis())) { done.countDown() }
        assertTrue(done.await(10, TimeUnit.SECONDS))
        ActivityScenario.launch<FindActivity>(FindActivity.intent(app, "0177 04")).use {
            compose.waitUntil(8000) { compose.onAllNodesWithText("0177 0499").fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodesWithTag("answer").assertCountEquals(0)
            compose.onNodeWithText("0177 0499").performClick()
            waitTag("answer")
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            compose.waitUntil(5000) { compose.onAllNodesWithTag("answer").fetchSemanticsNodes().isEmpty() }
        }
    }

    /** A shelf picture with a white label, kept as [barcode]'s photo on shelf 2 of [code]. */
    private fun photo(barcode: String, code: LocationCode) {
        val box = Box(480f, 900f, 640f, 960f)
        val f = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
        Canvas(f).apply {
            drawColor(Color.rgb(120, 90, 60))
            drawRect(box.left, box.top, box.right, box.bottom, Paint().apply { color = Color.WHITE })
        }
        val region = ShelfMemory.region(box, f.width, f.height)
        val time = System.currentTimeMillis()
        app.shelf.save(barcode, code, 2, ShelfMemory.cut(f, region), Box(box.left - region.left, box.top - region.top, box.right - region.left, box.bottom - region.top), time)
        repeat(50) {
            if (app.shelf.get(barcode)?.time == time) return
            Thread.sleep(100)
        }
        error("no photo for $barcode")
    }

    /** Two models in one row of a four-shelf rack: the photo belongs to the first one only. */
    @Test
    fun photoAndShelfBelongToTheModelSearched() {
        val store = app.locations
        val code = LocationCode("B", "3", 1)
        assertTrue(store.layout.rowOf(code)!!.levels > 1)
        store.learnModel("4731710559929", ModelText("0177 0430", "SIYAH", "38"), "test")
        store.learnModel("4731710559936", ModelText("0177 0440", "BEYAZ", "39"), "test")
        val done = CountDownLatch(1)
        store.saveSnapshot(ColumnRecorder.Snapshot(code, listOf("4731710559929", "4731710559936"), System.currentTimeMillis())) { done.countDown() }
        assertTrue(done.await(10, TimeUnit.SECONDS))
        photo("4731710559929", code)
        ActivityScenario.launch<FindActivity>(FindActivity.intent(app, "0177 0430")).use {
            waitTag("answer_photo")
            // The shelf is on the plate, in words, and never drawn over a photo.
            compose.onAllNodesWithTag("elevation").assertCountEquals(0)
            shot("find-photo")
            // The other model of the same row has no photo: the first one's must be gone.
            compose.onNodeWithTag("find_query").performTextReplacement("0177 0440")
            compose.waitUntil(8000) { compose.onAllNodesWithText("0177 0440").fetchSemanticsNodes().isNotEmpty() }
            waitTag("elevation")
            compose.onAllNodesWithTag("answer_photo").assertCountEquals(0)
            shot("find-nophoto")
        }
    }

    /** Typing a code digit by digit leaves one recent search, not one per digit. */
    @Test
    fun typingLeavesOneRecentSearch() {
        app.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().remove("recent_searches").commit()
        ActivityScenario.launch<FindActivity>(FindActivity.intent(app, "0177")).use {
            waitTag("find_query")
            for (q in listOf("017704", "0177042", "01770420")) {
                compose.onNodeWithTag("find_query").performTextReplacement(q)
                Thread.sleep(700)
            }
            compose.waitUntil(5000) { HomeActivity.recentSearches(app).any { it.startsWith("01770420") } }
        }
        assertEquals(listOf("01770420"), HomeActivity.recentSearches(app).map { it.substringBefore('\t') })
    }

    /** "Haritada" opens the plan on the same model, with the place chosen. */
    @Test
    fun mapOpensOnTheSamePlace() {
        ActivityScenario.launch<FindActivity>(FindActivity.intent(app, "0177 0420")).use {
            waitTag("btn_map")
            compose.onNodeWithTag("btn_map").performClick()
            waitResumed(LocationActivity::class.java)
            Thread.sleep(2000)
            instrumentation.runOnMainSync {
                val a = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).first()
                assertEquals(app.locations.layout.describe(target), a.findViewById<android.widget.TextView>(R.id.answer_where).text.toString())
            }
            shot("map")
        }
    }

    private fun shot(name: String) {
        val b = instrumentation.uiAutomation.takeScreenshot() ?: return
        File(app.filesDir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun bottomBarMovesBetweenTabs() {
        ActivityScenario.launch(HomeActivity::class.java).use {
            waitTag("navbar")
            compose.onNodeWithTag("tab_ship").performClick()
            waitResumed(SessionActivity::class.java)
            waitTag("tab_racks")
            compose.onNodeWithTag("tab_racks").performClick()
            waitResumed(RowListActivity::class.java)
            waitTag("tab_jobs")
            compose.onNodeWithTag("tab_jobs").performClick()
            waitResumed(HomeActivity::class.java)
        }
    }

    private fun waitResumed(cls: Class<out Activity>) {
        repeat(80) {
            var now: Activity? = null
            instrumentation.runOnMainSync { now = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).firstOrNull() }
            if (now?.javaClass == cls) return
            Thread.sleep(100)
        }
        error("${cls.simpleName} not shown")
    }
}
