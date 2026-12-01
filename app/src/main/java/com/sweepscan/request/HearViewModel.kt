package com.sweepscan.request

import android.app.Application
import android.media.MediaPlayer
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sweepscan.R
import com.sweepscan.SweepScanApp
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One model offered for a request without a code. */
data class Offer(val wanted: RequestParser.Wanted, val known: Boolean, val close: Boolean)

data class HearState(
    /** The waiting request this answers (null: a note shared without one waiting). */
    val request: Requests.Request? = null,
    val hasNote: Boolean = false,
    val seconds: Int? = null,
    /** The note could not be read at all. */
    val broken: Boolean = false,
    val playing: Boolean = false,
    val step: Transcriber.Step? = null,
    /** Typed, or said into the microphone here; counts before what was heard in the note. */
    val typed: String = "",
    val offers: List<Offer> = emptyList(),
    val chosen: Offer? = null,
)

/**
 * A request that came without a readable code: a voice note shared to SweepScan, a voice message in
 * the queue, or a message such as "siyah açma 46". What is heard or typed is matched with the
 * models the depot knows; nothing is taken before the operator confirms it.
 */
class HearViewModel(app: Application) : AndroidViewModel(app) {

    private val store = (app as SweepScanApp).locations
    private val _state = MutableStateFlow(HearState())
    val state: StateFlow<HearState> = _state.asStateFlow()

    private var started = false
    private var note: File? = null
    private var player: MediaPlayer? = null
    /** Code as digits → as written on the label. */
    private var models: Map<String, String> = emptyMap()

    fun start(requestId: Long, uri: Uri?) {
        if (started) return
        started = true
        val app = getApplication<Application>()
        if (requestId != 0L) _state.update { s -> s.copy(request = Requests.recent(app).firstOrNull { it.id == requestId }) }
        store.query({ dao -> dao.knownModels().associate { it.modelDigits to it.model } }) {
            models = it
            offer()
        }
        if (uri != null) viewModelScope.launch { hear(uri) }
    }

    private suspend fun hear(uri: Uri) {
        val app = getApplication<Application>()
        val file = withContext(Dispatchers.IO) { VoiceNote.keep(app, uri) }
        val seconds = file?.let { withContext(Dispatchers.IO) { VoiceNote.seconds(it) } }
        val samples = file?.let { withContext(Dispatchers.Default) { VoiceNote.decode(it) } }
        if (file == null || samples == null) {
            _state.update { it.copy(broken = true) }
            return
        }
        note = file
        _state.update { s -> s.copy(hasNote = true, seconds = seconds, request = s.request ?: Requests.voiceWaiting(app, seconds)) }
        Transcriber.write(samples).collect { step ->
            _state.update { it.copy(step = step) }
            if (step is Transcriber.Step.Heard) offer()
        }
    }

    fun type(text: String) {
        _state.update { it.copy(typed = text) }
        offer()
    }

    private fun offer() {
        val s = _state.value
        val text = s.typed.ifBlank { (s.step as? Transcriber.Step.Heard)?.text ?: return clear() }
        val size = s.request?.size
        val offers = SpokenCode.guesses(text, models.keys).map { g ->
            val w = g.wanted
            Offer(w.copy(model = models[w.digits] ?: w.model, size = w.size ?: size, color = w.color ?: s.request?.color), g.known, g.close)
        }
        // A sure match is chosen at once; a guess has to be picked.
        _state.update { it.copy(offers = offers, chosen = offers.firstOrNull()?.takeIf { o -> o.known && !o.close }) }
    }

    private fun clear() = _state.update { it.copy(offers = emptyList(), chosen = null) }

    fun choose(o: Offer) = _state.update { it.copy(chosen = o) }

    /** The chosen model becomes the request; [done] gets its code and its id in the queue. */
    fun confirm(done: (digits: String, request: Long) -> Unit) {
        val s = _state.value
        val w = s.chosen?.wanted ?: return
        val app = getApplication<Application>()
        val r = s.request
        if (r != null) {
            Requests.resolveVoice(app, r.id, w) { done(w.digits, r.id) }
            return
        }
        val text = listOfNotNull(w.model, w.color, w.size).joinToString(" ")
        Intake.message(app, Intake.Source.SHARE, app.getString(R.string.share_sender), text, notify = false) { made ->
            done(w.digits, made.firstOrNull { it.digits == w.digits }?.id ?: 0L)
        }
    }

    /** Not a request after all: off the list, nobody is told. */
    fun drop() {
        _state.value.request?.let { Requests.drop(getApplication(), it.id) }
    }

    // ---- Listening to the note -----------------------------------------------------------------

    fun togglePlay() {
        if (_state.value.playing) stopPlaying() else play()
    }

    private fun play() {
        val file = note ?: return
        stopPlaying()
        runCatching {
            player = MediaPlayer().apply {
                setDataSource(file.path)
                setOnCompletionListener { stopPlaying() }
                prepare()
                start()
            }
            _state.update { it.copy(playing = true) }
        }.onFailure { stopPlaying() }
    }

    fun stopPlaying() {
        player?.release()
        player = null
        _state.update { it.copy(playing = false) }
    }

    override fun onCleared() {
        stopPlaying()
        note?.delete()
    }
}
