package com.sweepscan.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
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
import com.sweepscan.location.RowFlags
import com.sweepscan.request.Requests
import com.sweepscan.session.ScanSession
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A request from the queue to its answer: its place, the box read and compared, sent with five
 * seconds to take it back, or "not there" with a reason. Nothing is told to anyone before that.
 */
@RunWith(AndroidJUnit4::class)
class RequestFlowTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    @get:Rule
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = ApplicationProvider.getApplicationContext<SweepScanApp>()
    private val code = LocationCode("B", "3", 1)
    private val right = "4731710557710"
    private val otherSize = "4731710557727"
    private val otherModel = "4731710557734"

    @Before
    fun seed() {
        instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_WAKEUP").close()
        app.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("guide_shown", true).putBoolean("onboarded", true).commit()
        app.getSharedPreferences("requests", Context.MODE_PRIVATE).edit().remove("list").remove("verify").commit()
        if (app.demoMode) {
            val off = CountDownLatch(1)
            instrumentation.runOnMainSync { app.setDemoMode(false) { off.countDown() } }
            assertTrue(off.await(10, TimeUnit.SECONDS))
        }
        instrumentation.runOnMainSync { Requests.undoPending(); RowFlags.clear(app, code) }
        val store = app.locations
        store.learnModel(right, ModelText("0888 1010", "BEYAZ", "41"), "test")
        store.learnModel(otherSize, ModelText("0888 1010", "BEYAZ", "40"), "test")
        store.learnModel(otherModel, ModelText("0888 2020", "SİYAH", "41"), "test")
        val done = CountDownLatch(1)
        store.saveSnapshot(ColumnRecorder.Snapshot(code, listOf(right, otherSize, otherModel), System.currentTimeMillis())) { done.countDown() }
        assertTrue(done.await(10, TimeUnit.SECONDS))
    }

    @After
    fun tidy() {
        instrumentation.runOnMainSync { Requests.undoPending(); Requests.untold.value = null }
        app.getSharedPreferences("requests", Context.MODE_PRIVATE).edit().remove("list").commit()
    }

    private fun ask(text: String): Requests.Request {
        val added = CountDownLatch(1)
        instrumentation.runOnMainSync { Requests.addManual(app, text) { added.countDown() } }
        assertTrue(added.await(10, TimeUnit.SECONDS))
        return Requests.recent(app).first { it.status.open }
    }

    private fun status(id: Long) = Requests.recent(app).first { it.id == id }.status

    private fun waitTag(tag: String, ms: Long = 8000) =
        compose.waitUntil(ms) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    private fun resumed(cls: Class<out Activity>) {
        compose.waitUntil(8000) {
            var ok = false
            instrumentation.runOnMainSync { ok = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).any { cls.isInstance(it) } }
            ok
        }
    }

    /** The camera's answer for [barcode], as if it had been read. */
    private fun read(r: Requests.Request, barcode: String, block: () -> Unit) {
        ActivityScenario.launch<MainActivity>(MainActivity.verifyIntent(app, r.id)).use { scenario ->
            Thread.sleep(1200)
            scenario.onActivity { it.judge(barcode) }
            block()
        }
    }

    @Test
    fun rightBoxIsSentAfterTheUndoSeconds() {
        val r = ask("0888 1010 41")
        assertEquals("BEYAZ", r.color)
        read(r, right) {
            waitTag("verdict")
            compose.onNodeWithText(app.getString(R.string.verdict_match)).assertIsDisplayed()
            compose.onNodeWithTag("btn_sent").performClick()
            resumed(HomeActivity::class.java)
            waitTag("undo")
            // On screen it is done, but nothing is stored or told yet.
            assertEquals(Requests.Status.NEW, status(r.id))
            compose.waitUntil(Requests.UNDO_MS + 4000) { status(r.id) == Requests.Status.SENT }
            assertNull(Requests.pending.value)
        }
    }

    @Test
    fun undoKeepsTheRequestWaiting() {
        val r = ask("0888 1010 41")
        read(r, right) {
            waitTag("btn_sent")
            compose.onNodeWithTag("btn_sent").performClick()
            waitTag("undo_action")
            compose.onNodeWithTag("undo_action").performClick()
            Thread.sleep(Requests.UNDO_MS + 1000)
            assertEquals(Requests.Status.NEW, status(r.id))
            waitTag("job")
        }
    }

    @Test
    fun wrongSizeIsNamedAndCanBeSentAsThatSize() {
        val r = ask("0888 1010 41")
        read(r, otherSize) {
            waitTag("verdict")
            compose.onNodeWithText(app.getString(R.string.verdict_wrong_size)).assertIsDisplayed()
            compose.onNodeWithText(app.getString(R.string.verdict_read_asked, "40", "41")).assertIsDisplayed()
            assertTrue(compose.onAllNodesWithTag("btn_sent").fetchSemanticsNodes().isEmpty())
            compose.onNodeWithTag("btn_send_size").performClick()
            compose.waitUntil(Requests.UNDO_MS + 4000) { status(r.id) == Requests.Status.SENT }
            // The answer names the size that went.
            assertEquals("40", Requests.recent(app).first { it.id == r.id }.size)
        }
    }

    @Test
    fun wrongModelCannotBeSent() {
        val r = ask("0888 1010 41")
        read(r, otherModel) {
            waitTag("verdict")
            compose.onNodeWithText(app.getString(R.string.verdict_wrong_model)).assertIsDisplayed()
            assertTrue(compose.onAllNodesWithTag("btn_sent").fetchSemanticsNodes().isEmpty())
            assertTrue(compose.onAllNodesWithTag("btn_send_size").fetchSemanticsNodes().isEmpty())
            compose.onNodeWithTag("btn_again").performClick()
            compose.waitUntil(4000) { compose.onAllNodesWithTag("verdict").fetchSemanticsNodes().isEmpty() }
            assertEquals(Requests.Status.NEW, status(r.id))
        }
    }

    @Test
    fun unknownBarcodeIsComparedByEye() {
        val r = ask("0888 1010 41")
        read(r, "4731710550001") {
            waitTag("verdict")
            compose.onNodeWithText(app.getString(R.string.verdict_unknown)).assertIsDisplayed()
            compose.onNodeWithTag("btn_sent").assertIsDisplayed()
        }
    }

    @Test
    fun notThereAsksWhyAndFlagsTheRow() {
        val r = ask("0888 1010 41")
        ActivityScenario.launch<FindActivity>(FindActivity.intent(app, r.digits, r.id)).use {
            waitTag("answer_place")
            compose.onNodeWithTag("btn_verify").assertIsDisplayed()
            compose.onNodeWithTag("btn_missing").performClick()
            waitTag("btn_tell_missing")
            compose.onNodeWithTag("btn_tell_missing").assertIsNotEnabled()
            compose.onNodeWithTag("why_not_on_shelf").performClick()
            compose.onNodeWithTag("btn_tell_missing").assertIsEnabled().performClick()
            compose.waitUntil(Requests.UNDO_MS + 4000) { status(r.id) == Requests.Status.MISSING }
        }
        assertEquals("NOT_ON_SHELF", Requests.recent(app).first { it.id == r.id }.reason)
        assertTrue(code in RowFlags.flagged(app, emptyMap()).keys)
    }

    @Test
    fun anotherSizeOnTheShelfDoesNotFlagTheRow() {
        val r = ask("0888 1010 41")
        ActivityScenario.launch<FindActivity>(FindActivity.missingIntent(app, r.digits, r.id)).use {
            waitTag("why_other_sizes")
            compose.onNodeWithTag("why_other_sizes").performClick()
            compose.onNodeWithTag("btn_tell_missing").performClick()
            compose.waitUntil(Requests.UNDO_MS + 4000) { status(r.id) == Requests.Status.MISSING }
        }
        assertFalse(code in RowFlags.flagged(app, emptyMap()).keys)
    }

    /** With the check switched off in the settings, "Gönderdim" is on the place itself. */
    @Test
    fun withoutTheCheckSentIsOneTap() {
        Requests.setVerifies(app, false)
        try {
            val r = ask("0888 1010 41")
            ActivityScenario.launch<FindActivity>(FindActivity.intent(app, r.digits, r.id)).use {
                waitTag("btn_sent")
                assertTrue(compose.onAllNodesWithTag("btn_verify").fetchSemanticsNodes().isEmpty())
                compose.onNodeWithTag("btn_sent").performClick()
                compose.waitUntil(Requests.UNDO_MS + 4000) { status(r.id) == Requests.Status.SENT }
            }
        } finally {
            Requests.setVerifies(app, true)
        }
    }

    /** Finishing a row shows what changed; "sweep again" takes it back and opens the row again. */
    @Test
    fun rowChangesCanBeTakenBack() {
        val intent = MainActivity.intent(app, MainActivity.Task.MAP).putExtra(MainActivity.EXTRA_ROW, "B-3")
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            Thread.sleep(1500)
            scenario.onActivity { a ->
                a.countForTest(right)
                a.findViewById<android.view.View>(R.id.btn_finish).performClick()
            }
            // What the emulator's camera sees (a chequered screen) may count as a label not read.
            compose.waitUntil(8000) { listOf("changes", "btn_skip").any { compose.onAllNodesWithTag(it).fetchSemanticsNodes().isNotEmpty() } }
            if (compose.onAllNodesWithTag("btn_skip").fetchSemanticsNodes().isNotEmpty()) compose.onNodeWithTag("btn_skip").performClick()
            waitTag("changes")
            compose.onNodeWithText(app.getString(R.string.row_next, "B-4")).assertIsDisplayed()
            assertEquals(1, column().size)
            compose.onNodeWithTag("btn_again").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithTag("changes").fetchSemanticsNodes().isEmpty() }
            assertEquals(3, column().size)
        }
    }

    private fun column(): List<String> {
        val latch = CountDownLatch(1)
        var out = emptyList<String>()
        instrumentation.runOnMainSync { app.locations.query({ it.column("B", "3", 1).map { s -> s.barcode } }) { out = it; latch.countDown() } }
        latch.await(10, TimeUnit.SECONDS)
        return out
    }

    /** The PC checks must all be ticked; an uncertain line is one question, and "done" asks for DİA's count. */
    @Test
    fun uncertainLineIsOneQuestion() {
        lateinit var e: ScanSession.Entry
        instrumentation.runOnMainSync {
            app.session.clear()
            e = app.session.add(right)
            app.session.markUncertain(e.id)
        }
        try {
            ActivityScenario.launch(SessionActivity::class.java).use {
                waitTag("uncertain")
                compose.onNodeWithTag("lost_yes").performClick()
                compose.waitUntil(5000) { app.session.uncertainCount() == 0 && app.session.sentCount() == 1 }
                waitTag("summary")
            }
        } finally {
            instrumentation.runOnMainSync { app.session.clear() }
        }
    }

    /** Without the depot's Wi-Fi a request is kept on the shop phone; the size is asked first. */
    @Test
    fun shopRequestWaitsWithoutTheDepot() {
        val client = com.sweepscan.server.ShopClient(app)
        val address = client.address
        client.outbox = emptyList()
        client.address = "127.0.0.1:1"
        try {
            ActivityScenario.launch(ShopActivity::class.java).use {
                waitTag("shop_code")
                compose.onNodeWithTag("shop_code").performClick()
                compose.onNodeWithTag("shop_code").performTextReplacement("0888 1010")
                waitTag("shop_send")
                compose.onNodeWithTag("shop_send").performClick()
                waitTag("size_41")
                compose.onNodeWithTag("ask_size").assertIsNotEnabled()
                compose.onNodeWithTag("size_41").performClick()
                compose.onNodeWithTag("ask_size").performClick()
                waitTag("queued")
                compose.waitUntil(4000) { compose.onAllNodesWithText("0888 1010 41").fetchSemanticsNodes().isNotEmpty() }
            }
            assertEquals(1, com.sweepscan.server.ShopClient(app).outbox.size)
        } finally {
            client.outbox = emptyList()
            client.address = address
            client.close()
        }
    }
}
