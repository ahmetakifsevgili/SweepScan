package com.sweepscan.ui.shop

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sweepscan.R
import com.sweepscan.request.RequestParser
import com.sweepscan.request.Requests
import com.sweepscan.server.AppUpdate
import com.sweepscan.server.DepotServer
import com.sweepscan.server.ShopClient
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import kotlin.coroutines.resume

/** One request this phone sent, as the depot sees it. */
data class ShopRequest(
    val id: Long,
    val time: Long,
    /** "0159 2010 · 41", for messages. */
    val what: String,
    val model: String,
    val color: String?,
    val size: String?,
    val where: String,
    val status: Requests.Status,
)

enum class Link { SEARCHING, NOT_FOUND, CONNECTED, LOST }

data class ShopState(
    val link: Link = Link.SEARCHING,
    val address: String? = null,
    val name: String = "",
    val requests: List<ShopRequest> = emptyList(),
    /** While typing: where the depot has it ("Büyük depo · 3. sıra"), or null. */
    val hint: Hint? = null,
    /** The depot found needs the PIN: its address. */
    val askPin: String? = null,
    val sending: Boolean = false,
    /** Made without the depot's Wi-Fi: waiting to go. */
    val outbox: List<ShopClient.Queued> = emptyList(),
    /** A code without a size: which one? */
    val asking: Asking? = null,
    /** The depot phone runs a newer SweepScan than this phone. */
    val update: Update? = null,
)

/** Picking a size of [model]: [seen] in the depot's last sweeps. [missing]: the size that was not there. */
data class Asking(val text: String, val model: String, val color: String?, val seen: List<String>, val missing: String? = null, val near: List<Near> = emptyList())

/** Another model of the same group, seen in the size that was not there. */
data class Near(val model: String, val color: String?, val size: String) {
    val text: String get() = listOfNotNull(model, color, size).joinToString(" ")
}

/** [progress] 0–100 while downloading, null before. */
data class Update(val version: String, val progress: Int? = null)

sealed interface Hint {
    data class InDepot(val where: String) : Hint
    data object NotOnMap : Hint
}

sealed interface ShopEvent {
    data object Sent : ShopEvent
    /** Kept here until the depot is reached. */
    data object Queued : ShopEvent
    data class Failed(val message: Int) : ShopEvent
    data class Changed(val what: String, val status: Requests.Status) : ShopEvent
    /** SweepScan may not install apps yet: open its "install unknown apps" switch. */
    data object AllowInstall : ShopEvent
}

/**
 * The shop screen's state: the link to the depot phone (found on the Wi-Fi, PIN once), the
 * requests this phone sent (polled every few seconds while the screen is shown) and asking.
 */
class ShopViewModel(app: Application) : AndroidViewModel(app) {

    private val client = ShopClient(app)
    private val _state = MutableStateFlow(ShopState(address = client.address, name = client.name, outbox = client.outbox))
    val state: StateFlow<ShopState> = _state.asStateFlow()
    private val _events = MutableSharedFlow<ShopEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<ShopEvent> = _events

    private var polling: Job? = null
    private var lookAhead: Job? = null
    private val lastStatus = HashMap<Long, Requests.Status>()

    // ---- Link ----------------------------------------------------------------------------------

    fun start() {
        connect(force = false)
        polling?.cancel()
        polling = viewModelScope.launch {
            var n = 0
            while (true) {
                delay(POLL_MS)
                val link = _state.value.link
                if (link == Link.CONNECTED) refresh()
                // Out of reach: try again by itself now and then, so what waits here goes.
                else if (link != Link.SEARCHING && _state.value.askPin == null && ++n % RETRY_EVERY == 0) connect(force = false)
            }
        }
    }

    fun stop() {
        polling?.cancel()
        client.stopDiscovery()
    }

    fun connect(force: Boolean) {
        viewModelScope.launch {
            val known = client.address
            if (known != null && !force && call<JSONObject> { client.ping(known, it) }.isSuccess) onDepot(known) else search()
        }
    }

    private fun search() {
        _state.update { it.copy(link = Link.SEARCHING) }
        client.discover { depot ->
            client.stopDiscovery()
            client.address = depot.address
            _state.update { it.copy(address = depot.address) }
            viewModelScope.launch { onDepot(depot.address) }
        }
        viewModelScope.launch {
            delay(6000)
            if (_state.value.link == Link.SEARCHING) _state.update { it.copy(link = Link.NOT_FOUND) }
        }
    }

    private suspend fun onDepot(address: String) {
        if (client.pin == null) {
            _state.update { it.copy(askPin = address) }
            return
        }
        val r = call<JSONObject> { client.requests(it) }
        val failure = r.exceptionOrNull() as? ShopClient.Failure
        when {
            failure?.code == 401 -> { client.pin = null; _state.update { it.copy(askPin = address) } }
            r.isSuccess -> {
                _state.update { it.copy(link = Link.CONNECTED, address = address) }
                show(r.getOrThrow())
                flush()
                checkVersion(address)
            }
            else -> _state.update { it.copy(link = Link.NOT_FOUND) }
        }
    }

    fun submitPin(pin: String) {
        val address = _state.value.askPin ?: return
        client.pin = pin.trim()
        _state.update { it.copy(askPin = null) }
        viewModelScope.launch { onDepot(address) }
    }

    fun dismissPin() = _state.update { it.copy(askPin = null, link = Link.NOT_FOUND) }

    fun reenterPin() {
        client.pin = null
        val a = client.address
        if (a != null) _state.update { it.copy(askPin = a) } else connect(force = true)
    }

    fun setName(name: String) {
        client.name = name
        _state.update { it.copy(name = client.name) }
    }

    fun setAddress(text: String) {
        val a = text.trim().let { if (it.contains(':')) it else "$it:${DepotServer.PORT}" }
        client.address = a
        _state.update { it.copy(address = a) }
        connect(force = false)
    }

    // ---- Update from the depot phone ----------------------------------------------------------

    private suspend fun checkVersion(address: String) {
        val p = call<JSONObject> { client.ping(address, it) }.getOrNull() ?: return
        val newer = p.optBoolean("apk") && AppUpdate.isNewer(AppUpdate.versionCode(getApplication()), p.optLong("code"))
        _state.update { s ->
            s.copy(update = if (newer) s.update?.takeIf { it.version == p.optString("version") } ?: Update(p.optString("version")) else null)
        }
    }

    fun startUpdate() {
        val u = _state.value.update ?: return
        if (u.progress != null) return
        val app = getApplication<Application>()
        if (!AppUpdate.canInstall(app)) {
            _events.tryEmit(ShopEvent.AllowInstall)
            return
        }
        _state.update { it.copy(update = u.copy(progress = 0)) }
        client.download(AppUpdate.file(app), { p -> _state.update { s -> s.copy(update = s.update?.copy(progress = p)) } }) { r ->
            _state.update { s -> s.copy(update = s.update?.copy(progress = null)) }
            r.onSuccess { f ->
                runCatching { AppUpdate.install(app, f) }.onFailure { _events.tryEmit(ShopEvent.Failed(R.string.update_download_failed)) }
            }.onFailure { _events.tryEmit(ShopEvent.Failed(R.string.update_download_failed)) }
        }
    }

    // ---- Asking --------------------------------------------------------------------------------

    /** A typed or spoken code: sent at once with a size in it, otherwise the size is asked first. */
    fun ask(text: String) {
        val wanted = RequestParser.parse(text)
        if (wanted.size != 1 || wanted.first().size != null) {
            send(text, null)
            return
        }
        val w = wanted.first()
        _state.update { it.copy(asking = Asking(text, w.model, w.color, emptyList()), hint = null) }
        lookUpSizes(w.model)
    }

    /** "Not there": the model's other sizes, to offer the customer. */
    fun askAgain(r: ShopRequest) {
        _state.update { it.copy(asking = Asking(r.model, r.model, r.color, emptyList(), missing = r.size)) }
        lookUpSizes(r.model, r.size)
    }

    private fun lookUpSizes(model: String, size: String? = null) {
        if (_state.value.link != Link.CONNECTED) return
        viewModelScope.launch {
            val o = call<JSONObject> { client.find(listOfNotNull(model, size).joinToString(" "), it) }.getOrNull() ?: return@launch
            val sizes = o.optJSONArray("sizes")
            val seen = (0 until (sizes?.length() ?: 0)).map { sizes!!.getString(it) }
            val arr = o.optJSONArray("near")
            val near = (0 until (arr?.length() ?: 0)).map { i -> arr!!.getJSONObject(i).let { Near(it.optString("model"), it.optString("color").ifEmpty { null }, it.optString("size")) } }
            _state.update { s -> s.copy(asking = s.asking?.takeIf { it.model == model }?.let { it.copy(seen = seen, near = near, color = it.color ?: o.optString("color").ifEmpty { null }) } ?: s.asking) }
        }
    }

    fun askSize(size: String?) {
        val a = _state.value.asking ?: return
        _state.update { it.copy(asking = null) }
        send(listOfNotNull(a.model, a.color, size).joinToString(" "), null)
    }

    /** Another model instead of the one that was not there. */
    fun askNear(n: Near) {
        _state.update { it.copy(asking = null) }
        send(n.text, null)
    }

    fun cancelAsking() = _state.update { it.copy(asking = null) }

    fun dropQueued(q: ShopClient.Queued) {
        client.outbox = client.outbox.filter { it != q }
        _state.update { it.copy(outbox = client.outbox) }
    }

    /** Sends what waited for the depot, oldest first; stops at the first one that cannot go. */
    private suspend fun flush() {
        while (true) {
            val q = client.outbox.firstOrNull() ?: return
            val r = call<JSONObject> { client.send(q.text, q.barcode, q.size, it) }
            val code = (r.exceptionOrNull() as? ShopClient.Failure)?.code ?: 0
            // Refused for what it says (an unknown barcode): keeping it would block the rest.
            if (r.isFailure && code !in 400..499) return
            if (r.isFailure && code in listOf(401, 429)) return
            dropQueued(q)
            r.onSuccess { remember(it) }.onFailure { _events.tryEmit(ShopEvent.Failed(R.string.shop_unknown_barcode)) }
            refresh()
        }
    }

    private fun remember(o: JSONObject) {
        val made = o.optJSONArray("requests")
        client.mine = client.mine + (0 until (made?.length() ?: 0)).map { made!!.getJSONObject(it).getLong("id") }
    }

    fun send(text: String?, barcode: String?) {
        if (barcode == null && RequestParser.parse(text.orEmpty()).isEmpty()) {
            _events.tryEmit(ShopEvent.Failed(R.string.req_add_no_code))
            return
        }
        if (_state.value.link != Link.CONNECTED) {
            queue(text, barcode)
            connect(force = client.address == null)
            return
        }
        _state.update { it.copy(sending = true) }
        viewModelScope.launch {
            val r = call<JSONObject> { client.send(text, barcode, null, it) }
            _state.update { it.copy(sending = false) }
            r.onSuccess { o ->
                remember(o)
                _state.update { it.copy(hint = null) }
                _events.tryEmit(ShopEvent.Sent)
                refresh()
            }.onFailure { e ->
                // Not answered at all: it waits here instead of being lost.
                if (((e as? ShopClient.Failure)?.code ?: 0) == 0) {
                    _state.update { it.copy(link = Link.LOST) }
                    queue(text, barcode)
                } else _events.tryEmit(
                    ShopEvent.Failed(
                        when ((e as? ShopClient.Failure)?.error) {
                            "unknown_barcode" -> R.string.shop_unknown_barcode
                            "no_code" -> R.string.req_add_no_code
                            "busy" -> R.string.shop_busy
                            else -> R.string.shop_no_depot
                        },
                    ),
                )
            }
        }
    }

    private fun queue(text: String?, barcode: String?) {
        client.outbox = client.outbox + ShopClient.Queued(System.currentTimeMillis(), text, barcode, null)
        _state.update { it.copy(outbox = client.outbox, hint = null) }
        _events.tryEmit(ShopEvent.Queued)
    }

    /** While typing: does the depot have it, and where? (Waits for a pause in typing.) */
    fun typed(text: String) {
        lookAhead?.cancel()
        if (_state.value.link != Link.CONNECTED || RequestParser.parse(text).isEmpty()) {
            _state.update { it.copy(hint = null) }
            return
        }
        lookAhead = viewModelScope.launch {
            delay(350)
            val o = call<JSONObject> { client.find(text, it) }.getOrNull() ?: return@launch
            _state.update {
                it.copy(hint = if (o.optBoolean("found")) Hint.InDepot(o.optString("where")) else Hint.NotOnMap)
            }
        }
    }

    // ---- My requests ---------------------------------------------------------------------------

    private suspend fun refresh() {
        val r = call<JSONObject> { client.requests(it) }
        r.onSuccess { show(it) }.onFailure { _state.update { it.copy(link = Link.LOST) } }
    }

    private fun show(o: JSONObject) {
        val arr = o.optJSONArray("requests") ?: return
        val mine = client.mine
        val list = (0 until arr.length()).map { arr.getJSONObject(it) }.filter { it.getLong("id") in mine }.map { r ->
            ShopRequest(
                id = r.getLong("id"),
                time = r.getLong("time"),
                what = listOf(r.optString("model").ifEmpty { r.optString("text") }, r.optString("size")).filter { it.isNotEmpty() }.joinToString(" · "),
                model = r.optString("model").ifEmpty { r.optString("text") },
                color = r.optString("color").ifEmpty { null },
                size = r.optString("size").ifEmpty { null },
                where = r.optString("where"),
                status = runCatching { Requests.Status.valueOf(r.optString("status")) }.getOrDefault(Requests.Status.NEW),
            )
        }
        for (r in list) {
            val before = lastStatus[r.id]
            if (before != null && before != r.status) _events.tryEmit(ShopEvent.Changed(r.what, r.status))
            lastStatus[r.id] = r.status
        }
        _state.update { it.copy(requests = list) }
    }

    override fun onCleared() {
        client.close()
    }

    private suspend fun <T> call(block: ((Result<T>) -> Unit) -> Unit): Result<T> =
        suspendCancellableCoroutine { cont -> block { if (cont.isActive) cont.resume(it) } }

    companion object {
        private const val POLL_MS = 2500L
        private const val RETRY_EVERY = 4
    }
}
