package com.sweepscan.request

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.core.content.FileProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.sweepscan.SweepScanApp
import com.sweepscan.location.ColumnRecorder
import com.sweepscan.location.LocationCode
import com.sweepscan.location.ModelText
import com.sweepscan.ui.CameraResult
import com.sweepscan.ui.FindActivity
import com.sweepscan.ui.HomeActivity
import com.sweepscan.ui.MainActivity
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.sin

/**
 * Requests without a readable code: a WhatsApp voice note shared to SweepScan (a real Opus file,
 * the recogniser replaced except in [theRealRecogniserEnds]) and messages such as "siyah bot 41".
 * Nothing is sent to anyone.
 */
@RunWith(AndroidJUnit4::class)
class HearTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    @get:Rule
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = ApplicationProvider.getApplicationContext<SweepScanApp>()
    private val code = LocationCode("B", "3", 1)

    @Before
    fun seed() {
        instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_WAKEUP").close()
        app.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("guide_shown", true).putBoolean("onboarded", true).commit()
        app.getSharedPreferences("requests", Context.MODE_PRIVATE).edit().remove("list").commit()
        if (app.demoMode) {
            val off = CountDownLatch(1)
            instrumentation.runOnMainSync { app.setDemoMode(false) { off.countDown() } }
            assertTrue(off.await(10, TimeUnit.SECONDS))
        }
        val store = app.locations
        store.learnModel("4731710557710", ModelText("0888 1010", "BEYAZ", "41"), "test")
        store.learnModel("4731710557734", ModelText("0888 2020", "SİYAH", "41"), "test")
        val done = CountDownLatch(1)
        store.saveSnapshot(ColumnRecorder.Snapshot(code, listOf("4731710557710", "4731710557734"), System.currentTimeMillis())) { done.countDown() }
        assertTrue(done.await(10, TimeUnit.SECONDS))
    }

    @After
    fun tidy() {
        Transcriber.stub = null
        app.getSharedPreferences("requests", Context.MODE_PRIVATE).edit().remove("list").commit()
    }

    // ---- Sound -----------------------------------------------------------------------------------

    private fun tone(seconds: Int) = ShortArray(48_000 * seconds) { (sin(2 * PI * 440 * it / 48_000) * 8000).toInt().toShort() }

    /** An Opus file as WhatsApp's voice notes are. */
    private fun opus(samples: ShortArray): File {
        val out = File(app.cacheDir, "share").apply { mkdirs() }.resolve("note.ogg")
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, 48_000, 1).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, 24_000)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG)
        val info = MediaCodec.BufferInfo()
        var track = -1
        var at = 0
        var fed = false
        while (true) {
            if (!fed) {
                val i = codec.dequeueInputBuffer(10_000)
                if (i >= 0) {
                    val b = codec.getInputBuffer(i)!!
                    val n = minOf(b.remaining() / 2, samples.size - at)
                    b.order(ByteOrder.nativeOrder())
                    for (k in 0 until n) b.putShort(samples[at + k])
                    fed = at + n >= samples.size
                    codec.queueInputBuffer(i, 0, n * 2, at * 1_000_000L / 48_000, if (fed) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                    at += n
                }
            }
            val o = codec.dequeueOutputBuffer(info, 10_000)
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                track = muxer.addTrack(codec.outputFormat)
                muxer.start()
            } else if (o >= 0) {
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) muxer.writeSampleData(track, codec.getOutputBuffer(o)!!, info)
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        }
        codec.stop(); codec.release()
        muxer.stop(); muxer.release()
        return out
    }

    private fun share(file: File): Intent = Intent(app, HearActivity::class.java).setAction(Intent.ACTION_SEND).setType("audio/ogg")
        .putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(app, "${app.packageName}.files", file))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    private fun waiting(text: String, time: Long = System.currentTimeMillis()): Requests.Request {
        val made = CountDownLatch(1)
        var r: Requests.Request? = null
        instrumentation.runOnMainSync {
            Intake.message(app, Intake.Source.WHATSAPP, "Vitrin", text, time, notify = false) { r = it.firstOrNull(); made.countDown() }
        }
        assertTrue(made.await(10, TimeUnit.SECONDS))
        return r!!
    }

    private fun current(id: Long) = Requests.recent(app).first { it.id == id }

    private fun waitTag(tag: String, ms: Long = 8000) =
        compose.waitUntil(ms) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    private fun resumed(cls: Class<out Activity>) {
        compose.waitUntil(8000) {
            var ok = false
            instrumentation.runOnMainSync { ok = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).any { cls.isInstance(it) } }
            ok
        }
    }

    private fun shot(name: String) {
        Thread.sleep(700)
        val b = instrumentation.uiAutomation.takeScreenshot() ?: return
        File(app.filesDir, "$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    // ---- The note --------------------------------------------------------------------------------

    @Test
    fun anOpusNoteIsDecodedToPlainSound() {
        val file = opus(tone(2))
        assertEquals(2, VoiceNote.seconds(file))
        val samples = VoiceNote.decode(file)
        assertNotNull(samples)
        assertEquals(2f * VoiceNote.RATE, samples!!.size.toFloat(), VoiceNote.RATE * 0.1f)
        // 440 Hz stays 440 Hz: the rate was brought down, not cut off.
        var crossings = 0
        for (i in VoiceNote.RATE / 2 until VoiceNote.RATE * 3 / 2) if (samples[i] < 0 != samples[i + 1] < 0) crossings++
        assertEquals(880f, crossings.toFloat(), 20f)
    }

    @Test
    fun somethingElseIsNotASound() {
        val file = File(app.cacheDir, "share").apply { mkdirs() }.resolve("note.ogg").apply { writeText("bu ses değil") }
        assertNull(VoiceNote.decode(file))
    }

    @Test
    fun aSharedNoteAnswersTheVoiceRequestOfItsLength() {
        val other = waiting("🎤 Sesli mesaj (0:09)", System.currentTimeMillis() - 1000)
        val mine = waiting("🎤 Sesli mesaj (0:02)")
        Transcriber.stub = { flowOf(Transcriber.Step.Preparing, Transcriber.Step.Heard("sıfır sekiz yüz seksen sekiz on on kırk bir numara")) }
        val file = opus(tone(2))
        ActivityScenario.launch<HearActivity>(share(file)).use {
            waitTag("offer_08881010")
            shot("shot-hear")
            compose.onNodeWithTag("hear_confirm").assertIsEnabled().performClick()
            resumed(FindActivity::class.java)
        }
        val r = current(mine.id)
        assertEquals("08881010", r.digits)
        assertEquals("0888 1010", r.model)
        assertEquals("41", r.size)
        assertNotNull(r.code)
        assertNull(current(other.id).digits)
    }

    @Test
    fun aNoteWithNothingWaitingBecomesANewRequest() {
        Transcriber.stub = { flowOf(Transcriber.Step.Heard("0888 20 20 41 siyah")) }
        ActivityScenario.launch<HearActivity>(share(opus(tone(1)))).use {
            waitTag("offer_08882020")
            compose.onNodeWithTag("hear_confirm").performClick()
            resumed(FindActivity::class.java)
        }
        val r = Requests.recent(app).single()
        assertEquals("0888 2020", r.model)
        assertEquals("41", r.size)
        assertEquals("share", r.source)
    }

    /** One digit heard wrong: offered, but not taken without a tap. */
    @Test
    fun aGuessIsNotTakenByItself() {
        Transcriber.stub = { flowOf(Transcriber.Step.Heard("0888 10 11 41")) }
        ActivityScenario.launch<HearActivity>(share(opus(tone(1)))).use {
            waitTag("offer_08881010")
            compose.onNodeWithTag("hear_confirm").assertIsNotEnabled()
            compose.onNodeWithTag("offer_08881010").performClick()
            compose.onNodeWithTag("hear_confirm").assertIsEnabled()
        }
        assertTrue(Requests.recent(app).isEmpty())
    }

    @Test
    fun withoutTheRecogniserTheCodeIsTyped() {
        Transcriber.stub = { flowOf(Transcriber.Step.Unavailable) }
        val mine = waiting("🎤 Sesli mesaj (0:02)")
        ActivityScenario.launch<HearActivity>(share(opus(tone(2)))).use {
            waitTag("hear_play")
            compose.onNodeWithTag("hear_confirm").assertIsNotEnabled()
            compose.onNodeWithTag("hear_code").performScrollTo().performTextReplacement("0888 2020 41")
            waitTag("offer_08882020")
            compose.onNodeWithTag("hear_confirm").performClick()
            resumed(FindActivity::class.java)
        }
        assertEquals("0888 2020", current(mine.id).model)
    }

    /** ML Kit itself, in the optimised build: whatever this device can do, the screen is not left waiting. */
    @Test
    fun theRealRecogniserEnds() {
        val file = speak("sıfır sekiz sekiz sekiz, on on, kırk bir") ?: opus(tone(2))
        val samples = VoiceNote.decode(file)!!
        val steps = ArrayList<Transcriber.Step>()
        runBlocking { withTimeout(150_000) { Transcriber.write(samples).collect { steps += it; Log.i("HearTest", "step $it") } } }
        val last = steps.last()
        Log.i("HearTest", "real recogniser: $last")
        assertTrue(last.toString(), last is Transcriber.Step.Heard || last is Transcriber.Step.Unavailable)
    }

    /** Turkish speech from the device's own voice, where there is one. */
    private fun speak(text: String): File? {
        val ready = CountDownLatch(1)
        var ok = false
        var tts: TextToSpeech? = null
        instrumentation.runOnMainSync { tts = TextToSpeech(app) { ok = it == TextToSpeech.SUCCESS; ready.countDown() } }
        if (!ready.await(15, TimeUnit.SECONDS) || !ok) return null
        val t = tts!!
        try {
            if (t.setLanguage(Locale.forLanguageTag("tr-TR")) < TextToSpeech.LANG_AVAILABLE) return null
            val done = CountDownLatch(1)
            var failed = false
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit
                override fun onDone(id: String?) = done.countDown()
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) { failed = true; done.countDown() }
            })
            val file = File(app.cacheDir, "share").apply { mkdirs() }.resolve("spoken.wav")
            t.synthesizeToFile(text, Bundle(), file, "1")
            if (!done.await(40, TimeUnit.SECONDS) || failed || file.length() < 1000) return null
            Log.i("HearTest", "spoken: ${file.length()} bytes")
            return file
        } finally {
            t.shutdown()
        }
    }

    // ---- Messages without a code -----------------------------------------------------------------

    @Test
    fun aMessageWithoutACodeWaitsForOne() {
        val r = waiting("siyah bot 41")
        assertTrue(r.codeless)
        assertEquals("41", r.size)
        // The same words again: the same request.
        assertEquals(r.id, waiting("Siyah bot 41").id)
        ActivityScenario.launch<HomeActivity>(Intent(app, HomeActivity::class.java)).use {
            waitTag("job")
            shot("shot-jobs-codeless")
            compose.onNodeWithTag("job").performClick()
            resumed(HearActivity::class.java)
            waitTag("hear_code")
            compose.onNodeWithTag("hear_code").performTextReplacement("0888 2020")
            waitTag("offer_08882020")
            shot("shot-codeless")
            compose.onNodeWithTag("hear_confirm").performClick()
            resumed(FindActivity::class.java)
        }
        val now = current(r.id)
        assertEquals("0888 2020", now.model)
        // The size and the colour written are kept.
        assertEquals("41", now.size)
        assertEquals("SİYAH", now.color)
    }

    @Test
    fun talkIsNotARequestAndOneCanBeDropped() {
        val answered = CountDownLatch(1)
        var made = -1
        instrumentation.runOnMainSync { Intake.message(app, Intake.Source.WHATSAPP, "Kasa", "40 dakika sonra geliyorum", notify = false) { made = it.size; answered.countDown() } }
        assertTrue(answered.await(5, TimeUnit.SECONDS))
        assertEquals(0, made)

        val r = waiting("kahve çizme 38 var mı")
        ActivityScenario.launch<HearActivity>(HearActivity.intent(app, r.id)).use {
            waitTag("hear_drop")
            compose.onNodeWithTag("hear_drop").performClick()
            compose.waitUntil(5000) { Requests.recent(app).none { it.id == r.id } }
        }
    }

    // ---- Boxes seen but not read -------------------------------------------------------------------

    @Test
    fun unreadBoxesAreShown() {
        val picture = android.graphics.Bitmap.createBitmap(420, 300, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF888888.toInt()) }
        ActivityScenario.launch<MainActivity>(MainActivity.intent(app, MainActivity.Task.MAP).putExtra(MainActivity.EXTRA_ROW, "B-3")).use { s ->
            Thread.sleep(1500)
            s.onActivity { it.show(CameraResult.Unread(code, 2, listOf(picture, picture))) }
            waitTag("unread_pictures")
            assertTrue(compose.onAllNodesWithTag("btn_show").fetchSemanticsNodes().isNotEmpty())
            shot("shot-unread")
        }
    }

    /** A row finished while scanning ends by itself: straight to what changed, or to the unread labels with their pictures. */
    @Test
    fun finishingARowJudgesTheLabelsInView() {
        ActivityScenario.launch<MainActivity>(MainActivity.intent(app, MainActivity.Task.MAP).putExtra(MainActivity.EXTRA_ROW, "B-3")).use { s ->
            Thread.sleep(4000)
            s.onActivity { it.countForTest("4731710557710") }
            s.onActivity { it.findViewById<android.view.View>(com.sweepscan.R.id.btn_finish).performClick() }
            compose.waitUntil(8000) { listOf("changes", "btn_skip").any { compose.onAllNodesWithTag(it).fetchSemanticsNodes().isNotEmpty() } }
            val unread = compose.onAllNodesWithTag("btn_skip").fetchSemanticsNodes().isNotEmpty()
            val pictures = compose.onAllNodesWithTag("unread_pictures").fetchSemanticsNodes().isNotEmpty()
            Log.i("HearTest", "finished: unread=$unread pictures=$pictures")
            shot("shot-finish")
            // Every unread label judged at the end has its picture.
            assertEquals(unread, pictures)
        }
    }
}
