package com.sweepscan.request

import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.audio.AudioSource
import com.google.mlkit.genai.speechrecognition.SpeechRecognition
import com.google.mlkit.genai.speechrecognition.SpeechRecognizer
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerOptions
import com.google.mlkit.genai.speechrecognition.SpeechRecognizerResponse
import com.google.mlkit.genai.speechrecognition.speechRecognizerOptions
import com.google.mlkit.genai.speechrecognition.speechRecognizerRequest
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Writes down a voice note, on the phone: ML Kit's speech recognition in its basic mode (the
 * phone's own Turkish speech model, Android 12 and later). The sound is not sent anywhere; the
 * model itself may be downloaded the first time.
 */
object Transcriber {

    sealed interface Step {
        data object Preparing : Step
        /** The Turkish speech model is coming; [share] 0–1, or null when its size is not known. */
        data class Downloading(val share: Float?) : Step
        /** So far. */
        data class Partial(val text: String) : Step
        data class Heard(val text: String) : Step
        /** Not on this phone, or it did not work: listen to it and type the code. */
        data object Unavailable : Step
    }

    /** Stands in for the recogniser (tests). */
    @Volatile var stub: ((ShortArray) -> Flow<Step>)? = null

    private const val TAG = "Transcriber"
    /** The recogniser takes sound as it would come from a microphone: 100 ms every 100 ms. */
    private const val CHUNK_MS = 100
    private const val TAIL_MS = 700
    /** Longer than a note can take with the model already there. */
    private const val LIMIT_MS = 90_000L
    private const val DOWNLOAD_LIMIT_MS = 10 * 60_000L

    fun write(samples: ShortArray): Flow<Step> = stub?.invoke(samples) ?: flow {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) emit(Step.Unavailable) else recognise(samples, this)
    }.catch { e ->
        if (e is CancellationException && e !is TimeoutCancellationException) throw e
        Log.w(TAG, "voice note not written down", e)
        emit(Step.Unavailable)
    }.flowOn(Dispatchers.IO)

    private suspend fun recognise(samples: ShortArray, out: FlowCollector<Step>) {
        out.emit(Step.Preparing)
        val options = speechRecognizerOptions {
            locale = Locale.forLanguageTag("tr-TR")
            preferredMode = SpeechRecognizerOptions.Mode.MODE_BASIC
        }
        SpeechRecognition.getClient(options).use { recognizer ->
            if (!ready(recognizer, out)) {
                out.emit(Step.Unavailable)
                return
            }
            val said = StringBuilder()
            withTimeout(LIMIT_MS) { listen(recognizer, samples, said, out) }
            out.emit(if (said.isBlank()) Step.Unavailable else Step.Heard(said.toString().trim()))
        }
    }

    private suspend fun ready(recognizer: SpeechRecognizer, out: FlowCollector<Step>): Boolean {
        val status = recognizer.checkStatus()
        if (status == FeatureStatus.AVAILABLE) return true
        if (status == FeatureStatus.UNAVAILABLE) return false
        var total = 0L
        var ok = false
        withTimeout(DOWNLOAD_LIMIT_MS) {
            recognizer.download().takeWhile { it !is DownloadStatus.DownloadFailed && !ok }.collect { d ->
                when (d) {
                    is DownloadStatus.DownloadStarted -> {
                        total = d.bytesToDownload
                        out.emit(Step.Downloading(null))
                    }
                    is DownloadStatus.DownloadProgress -> out.emit(Step.Downloading(if (total > 0) (d.totalBytesDownloaded.toFloat() / total).coerceIn(0f, 1f) else null))
                    is DownloadStatus.DownloadCompleted -> ok = true
                    else -> Unit
                }
            }
        }
        return ok || recognizer.checkStatus() == FeatureStatus.AVAILABLE
    }

    private suspend fun listen(recognizer: SpeechRecognizer, samples: ShortArray, said: StringBuilder, out: FlowCollector<Step>) = coroutineScope {
        val (read, write) = ParcelFileDescriptor.createPipe()
        val feeder = launch(Dispatchers.IO) { feed(write, samples) }
        try {
            val request = speechRecognizerRequest { audioSource = AudioSource.fromPfd(read) }
            recognizer.startRecognition(request)
                .takeWhile { it !is SpeechRecognizerResponse.CompletedResponse }
                .collect { r ->
                    when (r) {
                        is SpeechRecognizerResponse.PartialTextResponse -> out.emit(Step.Partial((said.toString() + " " + r.text).trim()))
                        is SpeechRecognizerResponse.FinalTextResponse -> {
                            said.append(' ').append(r.text)
                            out.emit(Step.Partial(said.toString().trim()))
                        }
                        is SpeechRecognizerResponse.ErrorResponse -> throw r.e
                        else -> Unit
                    }
                }
        } finally {
            feeder.cancel()
            runCatching { read.close() }
        }
    }

    private suspend fun feed(write: ParcelFileDescriptor, samples: ShortArray) {
        val chunk = VoiceNote.RATE * CHUNK_MS / 1000
        try {
            ParcelFileDescriptor.AutoCloseOutputStream(write).use { out ->
                val bytes = ByteBuffer.allocate(chunk * 2).order(ByteOrder.LITTLE_ENDIAN)
                var at = 0
                // Silence after the last word, so that it is not cut off.
                val end = samples.size + VoiceNote.RATE * TAIL_MS / 1000
                while (at < end && currentCoroutineContext().isActive) {
                    bytes.clear()
                    for (i in at until at + chunk) bytes.putShort(if (i < samples.size) samples[i] else 0)
                    out.write(bytes.array(), 0, chunk * 2)
                    at += chunk
                    delay(CHUNK_MS.toLong())
                }
            }
        } catch (e: IOException) {
            // The recogniser closed its end: it has heard enough.
            Log.d(TAG, "pipe closed", e)
        }
    }
}
