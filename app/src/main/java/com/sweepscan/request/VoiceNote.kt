package com.sweepscan.request

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A voice note shared from WhatsApp: kept as a file while its screen is open, and decoded to plain sound. */
object VoiceNote {

    const val RATE = 16_000
    /** Longer than this is not a request; only its beginning is listened to. */
    const val MAX_SECONDS = 60
    private const val MAX_BYTES = 8L * 1024 * 1024
    private const val TIMEOUT_US = 10_000L
    /** The decoder may stay silent this many rounds before it is given up. */
    private const val MAX_IDLE = 500

    @Suppress("DEPRECATION")
    fun uri(intent: Intent): Uri? = (intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri)
        // Only what another app hands over: a file path could point into this app's own files.
        ?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT }

    /** Copies the shared sound into the cache (the grant to read it ends with the screen). */
    fun keep(c: Context, uri: Uri): File? = runCatching {
        val out = File.createTempFile("voice", ".note", c.cacheDir)
        c.contentResolver.openInputStream(uri)?.use { input ->
            out.outputStream().use { o ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    require(total <= MAX_BYTES) { "too long" }
                    o.write(buffer, 0, n)
                }
            }
            out
        }
    }.getOrNull()

    fun seconds(file: File): Int? = runCatching {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(file.path)
            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let { ((it + 500) / 1000).toInt() }
        } finally {
            r.release()
        }
    }.getOrNull()

    /** The sound as 16 kHz mono samples; null when it is not a sound this phone can decode. Not on the main thread. */
    fun decode(file: File): ShortArray? = runCatching {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(file.path)
            val track = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?: return null
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()
            run(extractor, decoder)
        } finally {
            runCatching { codec?.stop() }
            codec?.release()
            extractor.release()
        }
    }.getOrNull()?.takeIf { it.isNotEmpty() }

    private fun run(extractor: MediaExtractor, codec: MediaCodec): ShortArray {
        val mono = Mono(MAX_SECONDS)
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var idle = 0
        while (idle < MAX_IDLE && !mono.full) {
            if (!inputDone) {
                val i = codec.dequeueInputBuffer(TIMEOUT_US)
                if (i >= 0) {
                    val n = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
                    if (n < 0) {
                        codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val o = codec.dequeueOutputBuffer(info, TIMEOUT_US)
            when {
                o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> mono.format(codec.outputFormat)
                o >= 0 -> {
                    idle = 0
                    if (info.size > 0) mono.add(codec.getOutputBuffer(o)!!.apply { position(info.offset); limit(info.offset + info.size) })
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
                else -> idle++
            }
        }
        return mono.samples()
    }

    /** Collects decoded sound: channels averaged, brought to [RATE]. */
    private class Mono(private val maxSeconds: Int) {
        private var rate = RATE
        private var channels = 1
        private var float = false
        private val pending = ArrayList<FloatArray>()
        private var count = 0L

        val full: Boolean get() = count >= rate.toLong() * maxSeconds

        fun format(f: MediaFormat) {
            rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            float = f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
        }

        fun add(b: ByteBuffer) {
            b.order(ByteOrder.nativeOrder())
            val frames = b.remaining() / ((if (float) 4 else 2) * channels)
            val out = FloatArray(frames) {
                var sum = 0f
                repeat(channels) { sum += if (float) b.float else b.short / 32768f }
                sum / channels
            }
            pending += out
            count += frames
        }

        fun samples(): ShortArray {
            val all = FloatArray(count.toInt())
            var at = 0
            for (p in pending) { p.copyInto(all, at); at += p.size }
            return resample(all, rate)
        }
    }

    /** To [RATE]: each sample is the mean of the source samples it covers (a plain low pass), or a blend when going up. */
    internal fun resample(source: FloatArray, rate: Int): ShortArray {
        fun pcm(v: Float) = (v * 32767f).toInt().coerceIn(-32768, 32767).toShort()
        if (source.isEmpty()) return ShortArray(0)
        val step = rate.toDouble() / RATE
        val n = (source.size / step).toInt()
        return ShortArray(n) { i ->
            val from = i * step
            if (step > 1.0) {
                val a = from.toInt()
                val b = minOf(source.size, maxOf(a + 1, (from + step).toInt()))
                var sum = 0f
                for (k in a until b) sum += source[k]
                pcm(sum / (b - a))
            } else {
                val a = from.toInt().coerceAtMost(source.size - 1)
                val next = source[minOf(a + 1, source.size - 1)]
                val t = (from - a).toFloat()
                pcm(source[a] * (1 - t) + next * t)
            }
        }
    }
}
