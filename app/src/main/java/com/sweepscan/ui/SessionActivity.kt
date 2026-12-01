package com.sweepscan.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sweepscan.R
import com.sweepscan.SweepScanApp
import com.sweepscan.hid.HidKeyboard
import com.sweepscan.hid.PauseReason
import com.sweepscan.location.BarcodeModel
import com.sweepscan.request.Requests
import com.sweepscan.session.ScanSession
import com.sweepscan.tracking.BarcodeRules
import com.sweepscan.ui.theme.ButtonKind
import com.sweepscan.ui.theme.CheckRow
import com.sweepscan.ui.theme.CodeStyle
import com.sweepscan.ui.theme.EmptyNote
import com.sweepscan.ui.theme.FlatBar
import com.sweepscan.ui.theme.Foot
import com.sweepscan.ui.theme.IconAction
import com.sweepscan.ui.theme.ListRow
import com.sweepscan.ui.theme.NavTab
import com.sweepscan.ui.theme.Palette
import com.sweepscan.ui.theme.RowTone
import com.sweepscan.ui.theme.Say
import com.sweepscan.ui.theme.SectionLabel
import com.sweepscan.ui.theme.Space
import com.sweepscan.ui.theme.StateWord
import com.sweepscan.ui.theme.SumStrip
import com.sweepscan.ui.theme.SweepButton
import com.sweepscan.ui.theme.SweepTabs
import com.sweepscan.ui.theme.SweepTheme
import com.sweepscan.ui.theme.TopLine
import com.sweepscan.ui.theme.WarnBand
import com.sweepscan.ui.theme.topLine
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil

/**
 * "Sevkiyat": review and send ("count first, then send", S6), one step per screen.
 *
 * 1. the count by model, what is doubtful on top;
 * 2. three things to check on the PC, then five seconds;
 * 3. typing: one big number, and the barcode being typed to compare by eye;
 * 4. if the link broke mid-line: one question about DİA's last line, two answers;
 * 5. done: does DİA show the same number of lines?
 *
 * A progress notification (a Live Update on Android 16) follows the typing.
 */
class SessionActivity : AppCompatActivity() {

    private val app get() = application as SweepScanApp

    /** Bumped on every session or keyboard change: the screen reads everything again. */
    private val version = mutableIntStateOf(0)

    /** Size of the current send run, for the progress line and the notification. */
    private var runTotal = 0
    private var runSentAtStart = 0
    private var runStartedMs = 0L
    private var runEndedMs = 0L
    private var runUncertain = 0

    /** How far the uncertain line got ("5 of 13 digits"), when known. */
    private var uncertainDetail: Triple<Long, Int, Boolean>? = null

    private val sessionListener: () -> Unit = { refresh() }
    private val keyboardListener = object : HidKeyboard.Listener {
        override fun onStatus(status: HidKeyboard.Status, hostName: String?) = refresh()
        override fun onSent(entryId: Long) = refresh()
        override fun onPauseChanged(reason: PauseReason?) = refresh()
        override fun onUncertain(entryId: Long, text: String, typed: Int, enterSent: Boolean) {
            uncertainDetail = Triple(entryId, typed, enterSent)
            runUncertain++
            refresh()
        }
        override fun onNotice(notice: HidKeyboard.Notice) = PcControls.showNotice(this@SessionActivity, notice)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Losing the foreground drops the keyboard registration mid-send.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent { SweepTheme { ShipScreen() } }
        app.logger.logEvent("review_open", mapOf("boxes" to app.session.total()))
    }

    override fun onStart() {
        super.onStart()
        app.session.addListener(sessionListener)
        app.keyboard.addListener(keyboardListener)
        app.keyboard.ensureRegistered()
        refresh()
    }

    override fun onStop() {
        app.session.removeListener(sessionListener)
        app.keyboard.removeListener(keyboardListener)
        // Android drops the keyboard of an app that leaves the screen: typing stops. The
        // notification stays as "paused", and a tap brings the review screen back to go on.
        val k = app.keyboard
        if (k.pending > 0) {
            val done = (app.session.sentCount() - runSentAtStart).coerceAtLeast(0)
            SendNotification.show(this, done, runTotal.coerceAtLeast(done + k.pending), k.pending * k.timing.perBarcodeMs(), paused = true)
        } else {
            SendNotification.cancel(this)
        }
        super.onStop()
    }

    private fun refresh() {
        version.intValue++
        val k = app.keyboard
        val done = (app.session.sentCount() - runSentAtStart).coerceAtLeast(0)
        if (k.pending > 0 || (k.paused != null && runTotal > done)) {
            SendNotification.show(this, done, runTotal.coerceAtLeast(done + k.pending), k.pending * k.timing.perBarcodeMs(), k.paused != null)
        } else {
            SendNotification.cancel(this)
            if (runTotal > 0 && done >= runTotal && runEndedMs == 0L) runEndedMs = System.currentTimeMillis()
        }
    }

    /** What the screen shows, read from the session and the keyboard. */
    private data class Snapshot(
        val total: Int,
        val variants: Int,
        val sent: Int,
        val queued: Int,
        val uncertain: Int,
        val unread: Int,
        val uncounted: Int,
        val waiting: Int,
        val lines: List<LineState>,
        val pcLine: String,
        val paused: Boolean,
        /** This run: typed, of how many, minutes left; 0 of 0 when there is none. */
        val runDone: Int,
        val runTotal: Int,
        val minutes: Int,
        /** The barcode being typed. */
        val now: String?,
    )

    private data class LineState(val line: ScanSession.Line, val queued: Int)

    private fun snapshot(): Snapshot {
        val session = app.session
        val k = app.keyboard
        val unsent = session.unsent()
        val queued = unsent.filter { k.isQueued(it.id) }
        val done = (session.sentCount() - runSentAtStart).coerceAtLeast(0)
        return Snapshot(
            total = session.total(),
            variants = session.variants(),
            sent = session.sentCount(),
            queued = queued.size,
            uncertain = session.uncertainCount(),
            unread = session.unreadable(),
            uncounted = session.uncounted(),
            waiting = unsent.size - queued.size,
            lines = session.lines().map { l -> LineState(l, session.idsOf(l.value).count { k.isQueued(it) }) },
            pcLine = when {
                k.paused == PauseReason.UNCERTAIN -> getString(R.string.sending_stopped_uncertain, session.uncertainCount())
                k.paused == PauseReason.LINK -> getString(R.string.sending_stopped_link, k.pending)
                else -> PcControls.statusLine(this)
            },
            paused = k.paused != null,
            runDone = if (runTotal == 0) 0 else done.coerceAtMost(runTotal),
            runTotal = runTotal,
            minutes = ceil(k.pending * k.timing.perBarcodeMs() / 60_000.0).toInt(),
            now = queued.firstOrNull()?.value,
        )
    }

    private enum class Step { LIST, PREPARE, COUNTDOWN }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    private fun ShipScreen() {
        val tick by version
        val s = remember(tick) { snapshot() }
        // Model, colour and size of every barcode the map knows (list import or label text).
        var models by remember { mutableStateOf<Map<String, BarcodeModel>>(emptyMap()) }
        val values = s.lines.map { it.line.value }
        LaunchedEffect(values.toSet()) {
            app.locations.query({ dao -> values.mapNotNull { v -> dao.model(v)?.let { v to it } }.toMap() }) { models = it }
        }
        var step by remember { mutableStateOf(Step.LIST) }
        var listShown by remember { mutableStateOf(false) }
        var later by remember { mutableStateOf(0L) }
        val uncertain = app.session.uncertainEntries().firstOrNull()
        val typing = s.queued > 0 && runTotal > 0

        Surface(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }, color = Palette.Bg, contentColor = Palette.Ink) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
                when {
                    step == Step.PREPARE -> Prepare(s, onBack = { step = Step.LIST }, onGo = { step = Step.COUNTDOWN })
                    step == Step.COUNTDOWN -> Countdown(onCancel = { step = Step.LIST }) {
                        step = Step.LIST
                        listShown = false
                        val entries = app.session.unsent().filter { !app.keyboard.isQueued(it.id) }
                        if (entries.isNotEmpty()) send(entries)
                    }
                    uncertain != null && later != uncertain.id -> Uncertain(s, uncertain, models[uncertain.value], onLater = { later = uncertain.id })
                    typing && !listShown -> Typing(s, models, onList = { listShown = true })
                    runTotal > 0 && !typing && s.waiting == 0 && s.uncertain == 0 && s.total > 0 && s.sent == s.total && !listShown ->
                        Done(s, onSame = { finishRun(clear = true) }, onDifferent = { listShown = true })
                    else -> Review(s, models, onSend = { if (canSend()) step = Step.PREPARE }, onTyping = { listShown = false; later = 0L })
                }
            }
        }
    }

    // ---- 1. The count ---------------------------------------------------------------------------

    @Composable
    private fun androidx.compose.foundation.layout.ColumnScope.Review(s: Snapshot, models: Map<String, BarcodeModel>, onSend: () -> Unit, onTyping: () -> Unit) {
        var adding by remember { mutableStateOf(false) }
        var clearing by remember { mutableStateOf(false) }
        var menu by remember { mutableStateOf(false) }
        var open by remember { mutableStateOf<Set<String>>(emptySet()) }
        TopLine(stringResource(R.string.tab_ship)) {
            Box {
                Box(Modifier.testTag("menu")) { IconAction(R.drawable.ic_more, stringResource(R.string.more)) { menu = true } }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    listOf(R.string.add_manual, R.string.share_csv, R.string.pc_settings, R.string.new_session).forEachIndexed { i, label ->
                        DropdownMenuItem(
                            text = { Text(stringResource(label)) },
                            onClick = {
                                menu = false
                                when (i) {
                                    0 -> adding = true
                                    1 -> shareCsv()
                                    2 -> showPcMenu()
                                    3 -> clearing = true
                                }
                            },
                            modifier = Modifier.testTag("menu_$i"),
                        )
                    }
                }
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = Space.l, vertical = Space.s).testTag("summary")) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(s.total.toString(), style = MaterialTheme.typography.displayMedium.copy(fontFeatureSettings = "tnum"))
                        Spacer(Modifier.width(Space.s))
                        Text(stringResource(R.string.review_hero_boxes, s.variants), Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.bodyLarge, color = Palette.Mut)
                    }
                    Text(
                        if (s.sent + s.queued + s.uncertain == 0) stringResource(R.string.review_not_typed) else stringResource(R.string.review_status, s.sent, s.queued, s.uncertain),
                        Modifier.testTag("summary_status"), style = MaterialTheme.typography.bodyMedium, color = Palette.Mut,
                    )
                }
            }
            if (s.unread + s.uncounted > 0) item { WarnBand(stringResource(R.string.review_suspects, s.unread, s.uncounted)) }
            if (s.uncertain > 0) item { WarnBand(stringResource(R.string.sending_stopped_uncertain, s.uncertain), bad = true, onClick = onTyping) }
            item {
                Text(
                    s.pcLine,
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { if (s.queued > 0 && runTotal > 0) onTyping() else showPcMenu() }.padding(horizontal = Space.l, vertical = Space.m).testTag("progress"),
                    style = MaterialTheme.typography.bodyMedium, color = Palette.Act,
                )
            }
            if (s.lines.isEmpty()) item { EmptyNote(stringResource(R.string.ship_empty)) }
            for (group in group(s.lines, models)) {
                val boxes = group.lines.sumOf { it.line.count }
                // Lines that need a look are never folded away.
                val shown = group.model == null || group.key in open || group.lines.any { it.line.uncertain > 0 }
                if (group.model == null) item(key = "h:?") { SectionLabel(stringResource(R.string.review_unknown_model) + " · $boxes") }
                else item(key = "h:" + group.key) {
                    val sizes = group.lines.groupBy { models[it.line.value]?.size ?: "?" }.map { (size, ls) -> "$size×${ls.sumOf { it.line.count }}" }.joinToString(" ")
                    ListRow(
                        group.model.model, listOfNotNull(group.model.color, sizes).joinToString(" · "),
                        onClick = { open = if (group.key in open) open - group.key else open + group.key },
                    ) { Text(boxes.toString(), style = CodeStyle.copy(fontSize = 20.sp), color = Palette.Ink) }
                }
                if (shown) items(group.lines, key = { "l:" + it.line.value }) { l -> Line(l, models[l.line.value], s.lines.indexOf(l)) }
            }
        }
        Foot(inset = false) {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                val count = { startActivity(MainActivity.intent(this@SessionActivity, MainActivity.Task.COUNT).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)) }
                SweepButton(
                    stringResource(if (s.total == 0) R.string.ship_start else R.string.ship_more), count, Modifier.weight(1f).testTag("btn_count"),
                    if (s.total == 0) ButtonKind.FILLED else ButtonKind.OUTLINED, icon = if (s.total == 0) R.drawable.ic_scan else null,
                )
                if (s.total > 0) SweepButton(stringResource(R.string.send_to_dia, s.waiting), onSend, Modifier.weight(1.3f).testTag("btn_send"), enabled = s.waiting > 0)
            }
        }
        SweepTabs(NavTab.SHIP, Requests.recent(this@SessionActivity).count { it.status.open && it.id != Requests.pending.value?.id })

        if (adding) AddDialog(onDone = { value -> adding = false; value?.let { addOne(it) } })
        if (clearing) AlertDialog(
            onDismissRequest = { clearing = false },
            title = { Text(stringResource(R.string.new_session)) },
            text = { Text(stringResource(R.string.new_session_confirm)) },
            confirmButton = {
                Button(onClick = { clearing = false; finishRun(clear = true) }, colors = ButtonDefaults.buttonColors(containerColor = Palette.BadBand, contentColor = Color.White)) {
                    Text(stringResource(R.string.new_session))
                }
            },
            dismissButton = { TextButton(onClick = { clearing = false }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }

    @Composable
    private fun Line(l: LineState, model: BarcodeModel?, index: Int) {
        val haptic = LocalHapticFeedback.current
        val line = l.line
        val (status, color) = when {
            line.uncertain > 0 -> stringResource(R.string.line_uncertain, line.uncertain) to Palette.Bad
            line.sent >= line.count -> stringResource(R.string.line_sent, line.sent, line.count) to Palette.Ok
            l.queued > 0 -> stringResource(R.string.line_queued, line.sent, line.count) to Palette.Mut
            line.sent > 0 -> stringResource(R.string.line_sent, line.sent, line.count) to Palette.Mut
            else -> stringResource(R.string.line_not_sent) to Palette.Mut
        }
        Row(
            Modifier.fillMaxWidth().topLine(Palette.Line).background(Palette.Sub).padding(start = Space.l, end = Space.xs, top = Space.xs, bottom = Space.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (model?.size != null) Text(model.size, Modifier.widthIn(min = 44.dp), style = CodeStyle.copy(fontSize = 20.sp))
            Column(Modifier.weight(1f)) {
                Text(emphasised(line.value), style = CodeStyle, maxLines = 1)
                Text(status, style = MaterialTheme.typography.bodySmall, color = color)
            }
            Sign("−", Modifier.testTag("minus_$index")) { haptic.performHapticFeedback(HapticFeedbackType.SegmentTick); removeOne(line.value) }
            Text(line.count.toString(), Modifier.widthIn(min = 36.dp), style = CodeStyle.copy(fontSize = 20.sp), textAlign = TextAlign.Center)
            Sign("+", Modifier.testTag("plus_$index")) { haptic.performHapticFeedback(HapticFeedbackType.SegmentTick); addOne(line.value) }
        }
    }

    @Composable
    private fun Sign(sign: String, modifier: Modifier, onClick: () -> Unit) {
        Box(modifier.size(52.dp).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
            Text(sign, style = MaterialTheme.typography.headlineSmall, color = Palette.Act)
        }
    }

    // ---- 2. Before typing -----------------------------------------------------------------------

    /** The phone types into whatever window has focus (16 Nov: five barcodes went into a chat window). */
    @Composable
    private fun androidx.compose.foundation.layout.ColumnScope.Prepare(s: Snapshot, onBack: () -> Unit, onGo: () -> Unit) {
        BackHandler(onBack = onBack)
        var checked by remember { mutableStateOf(setOf<Int>()) }
        val checks = listOf(R.string.prepare_document, R.string.prepare_cursor, R.string.prepare_window)
        TopLine(stringResource(R.string.prepare_title), onBack)
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.prepare_head), Modifier.padding(horizontal = Space.l, vertical = Space.m), style = MaterialTheme.typography.titleMedium)
            checks.forEachIndexed { i, text ->
                CheckRow(stringResource(text), i in checked, Modifier.testTag("check_$i")) { checked = if (i in checked) checked - i else checked + i }
            }
            val minutes = ceil(s.waiting * app.keyboard.timing.perBarcodeMs() / 60_000.0).toInt()
            Say(stringResource(R.string.prepare_say, s.waiting, minutes), Modifier.padding(Space.l))
        }
        Foot { SweepButton(stringResource(R.string.prepare_go), onGo, Modifier.fillMaxWidth().testTag("confirm_send"), enabled = checked.size == checks.size) }
    }

    @Composable
    private fun androidx.compose.foundation.layout.ColumnScope.Countdown(onCancel: () -> Unit, onDone: () -> Unit) {
        BackHandler(onBack = onCancel)
        var left by remember { mutableIntStateOf(COUNTDOWN_S) }
        val haptic = LocalHapticFeedback.current
        LaunchedEffect(Unit) {
            while (left > 0) {
                delay(1000)
                left--
                haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
            }
            onDone()
        }
        TopLine(stringResource(R.string.send_countdown_title))
        Column(Modifier.weight(1f).fillMaxWidth().padding(Space.l).testTag("countdown"), verticalArrangement = Arrangement.spacedBy(Space.l, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(left.toString(), style = MaterialTheme.typography.displayLarge.copy(fontSize = 120.sp, lineHeight = 124.sp, fontFeatureSettings = "tnum"))
            Text(stringResource(R.string.send_countdown_hint), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        }
        Foot { SweepButton(stringResource(android.R.string.cancel), onCancel, Modifier.fillMaxWidth().testTag("countdown_cancel"), ButtonKind.OUTLINED) }
    }

    // ---- 3. Typing ------------------------------------------------------------------------------

    @Composable
    private fun androidx.compose.foundation.layout.ColumnScope.Typing(s: Snapshot, models: Map<String, BarcodeModel>, onList: () -> Unit) {
        BackHandler(onBack = onList)
        TopLine(stringResource(if (s.paused) R.string.typing_paused else R.string.typing_title), onList)
        if (s.paused) WarnBand(s.pcLine)
        Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = Space.l, vertical = Space.xl).testTag("typing"), verticalArrangement = Arrangement.spacedBy(Space.m)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(s.runDone.toString(), style = MaterialTheme.typography.displayLarge.copy(fontFeatureSettings = "tnum"))
                Text(" / ${s.runTotal}", Modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.headlineMedium, color = Palette.Mut)
            }
            FlatBar(if (s.runTotal == 0) 0f else s.runDone / s.runTotal.toFloat(), thick = true)
            Say(stringResource(R.string.typing_left, s.minutes))
            s.now?.let { NowLine(stringResource(R.string.typing_now), it, models[it]) }
        }
        Foot { SweepButton(stringResource(if (s.paused) R.string.pc_resume else R.string.pc_pause), { togglePause() }, Modifier.fillMaxWidth().testTag("btn_pause"), if (s.paused) ButtonKind.FILLED else ButtonKind.OUTLINED) }
    }

    /** A barcode to compare with DİA's screen by eye. */
    @Composable
    private fun NowLine(label: String, value: String, model: BarcodeModel?) {
        Column(Modifier.fillMaxWidth().topLine(Palette.Line).padding(top = Space.m)) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = Palette.Mut)
            Text(emphasised(value), style = CodeStyle.copy(fontSize = 24.sp, lineHeight = 30.sp))
            if (model != null) Text(listOfNotNull(model.model, model.color, model.size).joinToString(" · "), style = MaterialTheme.typography.bodyLarge, color = Palette.Mut)
        }
    }

    // ---- 4. The link broke mid-line -------------------------------------------------------------

    @Composable
    private fun androidx.compose.foundation.layout.ColumnScope.Uncertain(s: Snapshot, entry: ScanSession.Entry, model: BarcodeModel?, onLater: () -> Unit) {
        BackHandler(onBack = onLater)
        TopLine(stringResource(R.string.lost_title), onLater)
        WarnBand(stringResource(R.string.lost_band, s.sent), bad = true)
        Column(Modifier.weight(1f).padding(Space.l).testTag("uncertain"), verticalArrangement = Arrangement.spacedBy(Space.m)) {
            Text(stringResource(R.string.lost_question), style = MaterialTheme.typography.titleMedium)
            NowLine(stringResource(R.string.lost_last), entry.value, model)
            val detail = uncertainDetail?.takeIf { it.first == entry.id }
            if (detail != null) Say(stringResource(R.string.lost_detail, detail.second.coerceAtMost(entry.value.length), entry.value.length))
            Say(stringResource(R.string.lost_half))
        }
        Foot {
            SweepButton(stringResource(R.string.lost_yes), {
                app.session.resolve(entry.id, inDia = true)
                app.keyboard.resume()
                refresh()
            }, Modifier.fillMaxWidth().testTag("lost_yes"))
            SweepButton(stringResource(R.string.lost_no), {
                app.session.resolve(entry.id, inDia = false)
                app.keyboard.enqueue(entry.id, entry.value)
                app.keyboard.resume()
                refresh()
            }, Modifier.fillMaxWidth().testTag("lost_no"), ButtonKind.OUTLINED)
            SweepButton(stringResource(R.string.uncertain_later), onLater, Modifier.fillMaxWidth(), ButtonKind.TEXT)
        }
    }

    // ---- 5. Done --------------------------------------------------------------------------------

    @Composable
    private fun androidx.compose.foundation.layout.ColumnScope.Done(s: Snapshot, onSame: () -> Unit, onDifferent: () -> Unit) {
        BackHandler(onBack = onDifferent)
        TopLine(stringResource(R.string.done_title))
        Column(Modifier.weight(1f).testTag("done")) {
            Column(Modifier.padding(horizontal = Space.l, vertical = Space.xl), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                Text(s.total.toString(), style = MaterialTheme.typography.displayLarge.copy(fontFeatureSettings = "tnum"))
                Say(stringResource(R.string.done_question, s.total))
            }
            val seconds = ((if (runEndedMs > 0) runEndedMs else System.currentTimeMillis()) - runStartedMs).coerceAtLeast(0) / 1000
            SumStrip(
                String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60) to stringResource(R.string.done_time),
                runUncertain.toString() to stringResource(R.string.done_uncertain),
                s.variants.toString() to stringResource(R.string.done_variants),
            )
        }
        Foot {
            SweepButton(stringResource(R.string.done_same), onSame, Modifier.fillMaxWidth().testTag("done_same"))
            SweepButton(stringResource(R.string.done_different), onDifferent, Modifier.fillMaxWidth().testTag("done_different"), ButtonKind.OUTLINED)
        }
    }

    // ---- Dialogs and helpers --------------------------------------------------------------------

    @Composable
    private fun AddDialog(onDone: (String?) -> Unit) {
        var text by remember { mutableStateOf("") }
        val valid = BarcodeRules.isAcceptable(text.trim())
        AlertDialog(
            onDismissRequest = { onDone(null) },
            title = { Text(stringResource(R.string.add_manual)) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { v -> text = v.filter { it.isDigit() }.take(14) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    supportingText = { Text(stringResource(R.string.add_manual_hint, BarcodeRules.describe())) },
                    isError = text.isNotEmpty() && !valid,
                    modifier = Modifier.testTag("add_field"),
                )
            },
            confirmButton = { Button(onClick = { onDone(text.trim()) }, enabled = valid) { Text(stringResource(android.R.string.ok)) } },
            dismissButton = { TextButton(onClick = { onDone(null) }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }

    private class Group(val key: String, val model: BarcodeModel?, val lines: List<LineState>)

    /** Lines by model and colour (sizes in order); doubtful ones and unknown barcodes come first. */
    private fun group(lines: List<LineState>, models: Map<String, BarcodeModel>): List<Group> {
        val known = lines.filter { models[it.line.value] != null }
            .groupBy { models.getValue(it.line.value).let { m -> m.modelDigits + "|" + (m.color ?: "") } }
            .map { (key, ls) ->
                Group(key, models.getValue(ls.first().line.value), ls.sortedBy { models[it.line.value]?.size?.toDoubleOrNull() ?: 99.0 })
            }
            .sortedWith(compareBy({ g -> g.lines.none { it.line.uncertain > 0 } }, { it.model?.modelDigits }))
        val unknown = lines.filter { models[it.line.value] == null }
        return if (unknown.isEmpty()) known else listOf(Group("?", null, unknown)) + known
    }

    private fun emphasised(value: String): AnnotatedString = buildAnnotatedString {
        val cut = (value.length - BarcodeText.TAIL).coerceAtLeast(0)
        withStyle(SpanStyle(color = Palette.Mut)) { append(value.substring(0, cut)) }
        append(value.substring(cut))
    }

    private fun canSend(): Boolean {
        if (app.keyboard.status != HidKeyboard.Status.CONNECTED) {
            // An unconnected queue could fire later into whatever window has focus.
            Toast.makeText(this, R.string.send_needs_pc, Toast.LENGTH_LONG).show()
            showPcMenu()
            return false
        }
        return app.session.unsent().any { !app.keyboard.isQueued(it.id) }
    }

    private fun send(entries: List<ScanSession.Entry>) {
        // A copy of what was sent, to compare against DİA's line count afterwards.
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        app.logger.writeFile("session-$stamp.csv", app.session.toCsv())
        runSentAtStart = app.session.sentCount()
        runTotal = entries.size
        runStartedMs = System.currentTimeMillis()
        runEndedMs = 0L
        runUncertain = 0
        app.logger.logEvent("send_all", mapOf("count" to entries.size))
        entries.forEach { app.keyboard.enqueue(it.id, it.value) }
        refresh()
    }

    /** The count is over: everything is in DİA (or thrown away, asked first). */
    private fun finishRun(clear: Boolean) {
        runTotal = 0
        runSentAtStart = 0
        if (clear) {
            app.logger.logEvent("new_session", mapOf("boxes" to app.session.total()))
            app.session.clear()
        }
        refresh()
    }

    private fun togglePause() {
        if (app.keyboard.paused == null) app.keyboard.pause() else PcControls.resumeOrResolve(this)
        refresh()
    }

    private fun showPcMenu() {
        val granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        if (granted) PcControls.showMenu(this) { refresh() }
    }

    private fun addOne(value: String) {
        val entry = app.session.add(value, manual = true)
        app.logger.logEvent("manual", mapOf("id" to entry.id, "value" to value))
        if (app.liveSend) app.keyboard.enqueue(entry.id, entry.value)
    }

    private fun removeOne(value: String) {
        val entry = app.session.removeOne(value) ?: return
        app.logger.logEvent("remove", mapOf("id" to entry.id, "value" to value, "sent" to entry.sent))
        val message = when {
            entry.uncertain -> getString(R.string.undo_uncertain, value)
            app.keyboard.cancel(entry.id) -> null
            entry.sent || app.keyboard.isQueued(entry.id) -> getString(R.string.undo_already_sent, value)
            else -> null
        }
        message?.let { Toast.makeText(this, it, Toast.LENGTH_LONG).show() }
    }

    private fun shareCsv() {
        val intent = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "SweepScan")
            .putExtra(Intent.EXTRA_TEXT, app.session.toCsv())
        startActivity(Intent.createChooser(intent, getString(R.string.share_csv)))
    }

    private companion object {
        const val COUNTDOWN_S = 5
    }
}
