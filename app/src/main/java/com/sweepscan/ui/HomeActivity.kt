package com.sweepscan.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.sweepscan.R
import com.sweepscan.SweepScanApp
import com.sweepscan.location.LocationCode
import com.sweepscan.request.Intake
import com.sweepscan.request.Presentation
import com.sweepscan.request.RequestParser
import com.sweepscan.request.Requests
import com.sweepscan.request.ShareRequestActivity
import com.sweepscan.request.VoiceRequestActivity
import com.sweepscan.request.HearActivity
import com.sweepscan.server.DepotServer
import com.sweepscan.server.DepotService
import com.sweepscan.server.ShopClient
import com.sweepscan.ui.theme.EmptyNote
import com.sweepscan.ui.theme.IconAction
import com.sweepscan.ui.theme.ListRow
import com.sweepscan.ui.theme.NavTab
import com.sweepscan.ui.theme.Palette
import com.sweepscan.ui.theme.Plate
import com.sweepscan.ui.theme.RowTone
import com.sweepscan.ui.theme.SearchLine
import com.sweepscan.ui.theme.SectionLabel
import com.sweepscan.ui.theme.Space
import com.sweepscan.ui.theme.StateWord
import com.sweepscan.ui.theme.SweepScreen
import com.sweepscan.ui.theme.SweepTheme
import com.sweepscan.ui.theme.WarnBand
import com.sweepscan.ui.theme.topLine
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Calendar

/**
 * "İşler": where the app starts. The search line on top ("where is this model?"), then the shop
 * floor's requests as a queue, the one waiting longest first, each with the plate of its place;
 * below them the ones done today. The camera is not opened until a job needs it.
 */
class HomeActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A shop-floor phone opens on the shop screen.
        if (ShopClient.isShopPhone(this)) {
            startActivity(Intent(this, ShopActivity::class.java))
            finish()
            return
        }
        // The depot server was on: bring it back (after an update or a restart of the app).
        if (DepotService.isOn(this) && !DepotService.running) runCatching { DepotService.start(this) }
        if (!prefs(this).getBoolean(KEY_ONBOARDED, false)) startActivity(Intent(this, OnboardingActivity::class.java))
        setContent { SweepTheme { JobsScreen() } }
        handleShortcut(intent)
    }

    override fun onResume() {
        super.onResume()
        // The first start may have made this a shop phone.
        if (ShopClient.isShopPhone(this)) {
            startActivity(Intent(this, ShopActivity::class.java))
            finish()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShortcut(intent)
    }

    /** Launcher shortcuts (long press on the icon) and the quick settings tile land here. */
    private fun handleShortcut(intent: Intent?) {
        when (intent?.getStringExtra(EXTRA_SHORTCUT)) {
            "find" -> openSearch(this, null)
            "say" -> startActivity(Intent(this, VoiceRequestActivity::class.java))
            "rows" -> startActivity(Intent(this, RowListActivity::class.java))
            "count" -> startActivity(MainActivity.intent(this, MainActivity.Task.COUNT))
            "requests" -> Unit // this screen
            else -> return
        }
        intent.removeExtra(EXTRA_SHORTCUT)
    }

    companion object {
        private const val KEY_ONBOARDED = "onboarded"
        const val EXTRA_SHORTCUT = "shortcut"
        private const val KEY_RECENT = "recent_searches"
        private const val RECENT_MAX = 6

        fun prefs(context: Context) = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

        fun setOnboarded(context: Context) =
            prefs(context).edit().putBoolean(KEY_ONBOARDED, true).putBoolean("guide_shown", true).apply()

        fun recentSearches(context: Context): List<String> =
            prefs(context).getString(KEY_RECENT, null)?.split('\n')?.filter { it.isNotBlank() }.orEmpty()

        /** Remembers a search that found something, with where ("B-3"; newest first, no duplicates). */
        fun addRecent(context: Context, query: String, place: String? = null) {
            val q = query.trim()
            if (q.isEmpty()) return
            val entry = if (place == null) q else q + "\t" + place
            val list = (listOf(entry) + recentSearches(context).filter { !sameSearch(it.substringBefore('\t'), q) }).take(RECENT_MAX)
            prefs(context).edit().putString(KEY_RECENT, list.joinToString("\n")).apply()
        }

        /** The same search, or the start of it ("015920" while typing "01592000"). */
        private fun sameSearch(old: String, new: String): Boolean {
            val a = old.filter { it.isDigit() }
            return old.equals(new, ignoreCase = true) || (a.isNotEmpty() && new.filter { it.isDigit() }.startsWith(a))
        }

        fun openSearch(c: Context, query: String?) {
            c.startActivity(FindActivity.intent(c, query))
        }
    }
}

/** Waiting longer than this is late (red). */
private const val LATE_MS = 10L * 60 * 1000

@Composable
private fun JobsScreen() {
    val context = LocalContext.current
    val app = context.applicationContext as SweepScanApp
    var all by remember { mutableStateOf(Requests.recent(context)) }
    var adding by remember { mutableStateOf(false) }
    fun refresh() { all = Requests.recent(context) }
    // Requests arrive while this screen is open (WhatsApp, shop phones); ages tick while it is shown.
    val version by Requests.changes.collectAsState()
    val pending by Requests.pending.collectAsState()
    val untold by Requests.untold.collectAsState()
    LaunchedEffect(version, pending) { refresh() }
    val scope = rememberCoroutineScope()
    LifecycleResumeEffect(Unit) {
        refresh()
        val job = scope.launch { while (true) { delay(5000); refresh() } }
        onPauseOrDispose { job.cancel() }
    }

    val presenting = Presentation.isOn(context)
    val waiting = all.filter { it.status.open && it.id != pending?.id }.sortedBy { it.time }
    val done = all.filter { !it.status.open }.sortedByDescending { it.doneAt }
    val today = all.count { it.time >= startOfToday() }

    SweepScreen(
        title = stringResource(R.string.tab_jobs),
        note = stringResource(R.string.jobs_today, today),
        tab = NavTab.JOBS,
        waiting = waiting.size,
        actions = {
            IconAction(R.drawable.ic_add, stringResource(R.string.req_add)) { adding = true }
            IconAction(R.drawable.ic_settings, stringResource(R.string.settings)) { context.startActivity(Intent(context, SettingsActivity::class.java)) }
        },
        foot = {
            pending?.let { p -> all.firstOrNull { it.id == p.id }?.let { UndoBar(it, p) } }
                ?: untold?.let { UntoldBar() }
        },
    ) {
        if (app.locations.demo && !presenting) item { WarnBand(stringResource(R.string.demo_banner)) }
        item {
            SearchLine(
                onScan = { context.startActivity(MainActivity.intent(context, MainActivity.Task.LOOKUP)) },
            ) {
                Text(
                    stringResource(R.string.home_search_hint),
                    Modifier
                        .weight(1f)
                        .clickable(role = Role.Button) { HomeActivity.openSearch(context, null) }
                        .padding(horizontal = Space.m, vertical = Space.l)
                        .testTag("home_search"),
                    color = Palette.Mut, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                IconAction(R.drawable.ic_mic, stringResource(R.string.req_say), tint = Palette.Mut) { context.startActivity(Intent(context, VoiceRequestActivity::class.java)) }
            }
        }
        when {
            presenting -> item { RehearsalChat(Presentation.chat(context).takeLast(6)) }
            ShareRequestActivity.watcherAvailable(context) && (!Requests.enabled(context) || !Requests.accessGranted(context)) -> item {
                WarnBand(stringResource(R.string.requests_off_body), Modifier.padding(top = Space.s)) { context.startActivity(Intent(context, SettingsActivity::class.java)) }
            }
        }
        val placed = waiting.filter { it.code != null }
        item {
            SectionLabel(
                stringResource(R.string.requests_waiting, waiting.size),
                if (placed.size > 1) stringResource(R.string.requests_collect) else null,
            ) { collect(context, placed) }
        }
        if (waiting.isEmpty()) item {
            EmptyNote(stringResource(if (ShareRequestActivity.watcherAvailable(context) || presenting) R.string.jobs_none else R.string.jobs_none_share))
        }
        items(waiting, key = { it.id }) { r -> WaitingRow(r) }
        if (done.isNotEmpty()) item { SectionLabel(stringResource(R.string.requests_done)) }
        items(done.take(30), key = { it.id }) { r -> DoneRow(r) }
        if (waiting.isEmpty()) {
            val recent = HomeActivity.recentSearches(context)
            if (recent.isNotEmpty()) {
                item { SectionLabel(stringResource(R.string.find_recent)) }
                items(recent, key = { "recent:$it" }) { entry -> RecentRow(entry, app.locations.layout) { HomeActivity.openSearch(context, entry.substringBefore('\t')) } }
            }
        }
        if (DepotService.isOn(context)) item { EmptyNote(stringResource(R.string.home_server_on, DepotService.address(context) ?: "—", DepotServer.pin(context))) }
    }

    if (adding) TextDialog(
        title = stringResource(R.string.req_add),
        initial = "",
        keyboard = KeyboardType.Text,
        onDone = { text ->
            adding = false
            if (RequestParser.parse(text).isEmpty()) Toast.makeText(context, R.string.req_add_no_code, Toast.LENGTH_LONG).show()
            else Requests.addManual(context, text) { refresh() }
        },
        onDismiss = { adding = false },
    )
}

/** Who asked: "Kasa 1", or where it came from. */
@Composable
private fun from(r: Requests.Request): String {
    val source = stringResource(
        when (Intake.Source.of(r.source)) {
            Intake.Source.SHOP -> R.string.req_source_shop
            Intake.Source.MANUAL -> R.string.req_source_manual
            Intake.Source.REHEARSAL -> R.string.req_source_rehearsal
            else -> R.string.req_source_whatsapp
        },
    )
    return r.sender.ifBlank { source }
}

@Composable
private fun WaitingRow(r: Requests.Request) {
    val context = LocalContext.current
    val layout = (context.applicationContext as SweepScanApp).locations.layout
    val voice = r.voice && r.digits == null
    val code = r.code?.let { LocationCode.parseText(it) }?.takeIf { layout.contains(it) }
    val what = listOfNotNull(r.color, r.size).joinToString(" ").ifEmpty { null }
    val state = if (r.status == Requests.Status.LOOKING) stringResource(R.string.shop_status_looking) else null
    ListRow(
        title = when {
            voice -> stringResource(R.string.req_voice_short)
            r.codeless -> "“${r.text}”"
            else -> r.model ?: r.digits.orEmpty()
        },
        sub = listOfNotNull(what.takeIf { !r.codeless }, from(r), if (voice) stringResource(R.string.req_say_hint) else if (r.codeless) stringResource(R.string.req_give_code_hint) else state).joinToString(" · "),
        modifier = Modifier.testTag("job"),
        left = age(context, r.time),
        tone = if (System.currentTimeMillis() - r.time >= LATE_MS) RowTone.LATE else RowTone.PLAIN,
        code = !voice && !r.codeless,
        onClick = { openRequest(context, r) },
    ) {
        when {
            code != null -> Plate(plateOf(layout, code))
            voice -> Icon(painterResource(R.drawable.ic_mic), null, tint = Palette.Act)
            r.codeless -> StateWord(stringResource(R.string.job_no_code), Palette.Act)
            else -> StateWord(stringResource(R.string.job_no_place))
        }
    }
}

@Composable
private fun DoneRow(r: Requests.Request) {
    val context = LocalContext.current
    val sent = r.status == Requests.Status.SENT
    val what = listOfNotNull(r.color, r.size).joinToString(" ").ifEmpty { null }
    ListRow(
        title = r.model ?: r.digits ?: if (r.codeless) "“${r.text}”" else stringResource(R.string.req_voice_short),
        sub = listOfNotNull(what, from(r)).joinToString(" · "),
        left = Requests.clock(if (r.doneAt > 0) r.doneAt else r.time),
        tone = RowTone.OLD,
        onClick = if (r.digits != null) ({ openRequest(context, r) }) else null,
        onLongClick = {
            // Marked by mistake: back on the waiting list.
            Requests.setStatus(context, r.id, Requests.Status.NEW)
            Toast.makeText(context, R.string.req_undone, Toast.LENGTH_SHORT).show()
        },
    ) { StateWord(stringResource(if (sent) R.string.state_sent else R.string.state_missing), if (sent) Palette.Ok else Palette.Bad) }
}

/** "0159 2010 · 41 gönderildi. Kasa 1'e 5 sn içinde bildirilecek · Geri al". */
@Composable
private fun UndoBar(r: Requests.Request, p: Requests.Pending) {
    val what = listOfNotNull(r.model ?: r.digits, r.size).joinToString(" · ")
    Bar(
        stringResource(if (p.status == Requests.Status.SENT) R.string.undo_sent else R.string.undo_missing, what) + "\n" +
            stringResource(R.string.undo_soon, r.sender.ifBlank { stringResource(R.string.req_one) }),
        stringResource(R.string.undo),
        "undo",
    ) { Requests.undoPending() }
}

/** The group could not be told: the answer is on the clipboard. */
@Composable
private fun UntoldBar() {
    val context = LocalContext.current
    Bar(stringResource(R.string.reply_copied), stringResource(R.string.open_whatsapp), "untold") {
        Requests.untold.value = null
        Requests.openWhatsApp(context)
    }
}

@Composable
private fun Bar(text: String, action: String, tag: String, onAction: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Palette.Ink).padding(start = Space.l, end = Space.s, top = Space.s, bottom = Space.s).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Palette.Bg)
        Spacer(Modifier.width(Space.s))
        TextButton(onClick = onAction, Modifier.testTag("${tag}_action")) {
            Text(action, style = MaterialTheme.typography.titleSmall, color = Palette.Bg, textDecoration = TextDecoration.Underline)
        }
    }
}

private fun openRequest(c: Context, r: Requests.Request) {
    if (r.digits == null) c.startActivity(HearActivity.intent(c, r.id))
    else c.startActivity(FindActivity.intent(c, r.digits, r.id))
}

/** Every waiting request with a place, as one walk on the plan. */
private fun collect(c: Context, open: List<Requests.Request>) {
    val app = c.applicationContext as SweepScanApp
    for (r in open) {
        val code = r.code?.let { LocationCode.parseText(it) } ?: continue
        val label = listOfNotNull(r.model ?: r.digits, r.size).joinToString(" ")
        val old = app.pickList.firstOrNull { it.code == code }
        app.pickList.removeAll { it.code == code }
        app.pickList += com.sweepscan.location.PickItem(code, listOfNotNull(old?.label, label).distinct().joinToString(", "), old?.barcodes.orEmpty())
    }
    c.startActivity(Intent(c, LocationActivity::class.java).putExtra(LocationActivity.EXTRA_ACTION, LocationActivity.ACTION_PICK))
}

private fun startOfToday(): Long = Calendar.getInstance().apply {
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

/**
 * Presentation mode: the rehearsal group, standing in for the WhatsApp group. Its messages are the
 * scripted requests; the app's answers ("✅ Gönderdim: …") arrive here through the same reply path
 * WhatsApp's notification uses.
 */
@Composable
private fun RehearsalChat(lines: List<Presentation.Line>) {
    Column(Modifier.fillMaxWidth().padding(top = Space.m).background(Palette.Sub).topLine(Palette.Line).padding(Space.l)) {
        Text(stringResource(R.string.rehearsal_title), style = MaterialTheme.typography.titleSmall, color = Palette.Ink)
        Text(stringResource(R.string.rehearsal_body), style = MaterialTheme.typography.bodySmall, color = Palette.Mut)
        for (l in lines) Text(
            "${Requests.clock(l.time)}  ${l.sender}: ${l.text}", Modifier.padding(top = Space.xs),
            style = MaterialTheme.typography.bodyMedium,
            color = if (l.sender == Presentation.ME) Palette.Ok else Palette.Ink,
        )
    }
}
