package com.sweepscan.ui

import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.HapticFeedbackConstants
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sweepscan.R
import com.sweepscan.request.RequestParser
import com.sweepscan.request.Requests
import com.sweepscan.server.AppUpdate
import com.sweepscan.server.ShopClient
import com.sweepscan.ui.shop.Asking
import com.sweepscan.ui.shop.Hint
import com.sweepscan.ui.shop.Link
import com.sweepscan.ui.shop.Near
import com.sweepscan.ui.shop.ShopEvent
import com.sweepscan.ui.shop.ShopRequest
import com.sweepscan.ui.shop.ShopState
import com.sweepscan.ui.shop.ShopViewModel
import com.sweepscan.ui.shop.Update
import com.sweepscan.ui.theme.BoxLabel
import com.sweepscan.ui.theme.ButtonKind
import com.sweepscan.ui.theme.CodeStyle
import com.sweepscan.ui.theme.EmptyNote
import com.sweepscan.ui.theme.FlatBar
import com.sweepscan.ui.theme.Foot
import com.sweepscan.ui.theme.IconAction
import com.sweepscan.ui.theme.ListRow
import com.sweepscan.ui.theme.OptionRow
import com.sweepscan.ui.theme.Palette
import com.sweepscan.ui.theme.RowTone
import com.sweepscan.ui.theme.Say
import com.sweepscan.ui.theme.SectionLabel
import com.sweepscan.ui.theme.SizeCell
import com.sweepscan.ui.theme.Space
import com.sweepscan.ui.theme.StateWord
import com.sweepscan.ui.theme.SweepButton
import com.sweepscan.ui.theme.SweepScreen
import com.sweepscan.ui.theme.SweepTheme
import com.sweepscan.ui.theme.WarnBand

/**
 * The shop floor's screen: ask the depot for a shoe and see it come, next to the customer. Scan the
 * shoe's label, say or type its code; a code without a size asks for the size. The request goes
 * from "received" to "looking" to "sent", or "not there", which offers the sizes that are. Without
 * the depot's Wi-Fi the request waits here and goes by itself.
 */
class ShopActivity : AppCompatActivity() {

    private val model: ShopViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            SweepTheme {
                ShopScreen(model, onDepotMode = {
                    ShopClient.setShopPhone(this, false)
                    startActivity(Intent(this, HomeActivity::class.java))
                    finish()
                })
            }
        }
    }
}

@Composable
private fun ShopScreen(model: ShopViewModel, onDepotMode: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val view = LocalView.current
    var code by rememberSaveable { mutableStateOf("") }

    LifecycleResumeEffect(Unit) {
        model.start()
        onPauseOrDispose { model.stop() }
    }
    LaunchedEffect(Unit) {
        model.events.collect { e ->
            when (e) {
                ShopEvent.Sent, ShopEvent.Queued -> {
                    code = ""
                    view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    Toast.makeText(context, if (e == ShopEvent.Sent) R.string.shop_sent else R.string.shop_queued, Toast.LENGTH_SHORT).show()
                }
                is ShopEvent.Failed -> Toast.makeText(context, e.message, Toast.LENGTH_LONG).show()
                ShopEvent.AllowInstall -> {
                    Toast.makeText(context, R.string.update_allow, Toast.LENGTH_LONG).show()
                    runCatching { context.startActivity(AppUpdate.allowIntent(context)) }
                }
                is ShopEvent.Changed -> {
                    val msg = when (e.status) {
                        Requests.Status.SENT -> R.string.shop_now_sent
                        Requests.Status.MISSING -> R.string.shop_now_missing
                        Requests.Status.LOOKING -> R.string.shop_now_looking
                        else -> null
                    }
                    if (msg != null) {
                        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        Toast.makeText(context, context.getString(msg, e.what), Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    val asking = state.asking
    if (asking != null) {
        BackHandler { model.cancelAsking() }
        SizeScreen(asking, onBack = model::cancelAsking, onAsk = { model.askSize(it) }, onNear = { model.askNear(it) })
    } else {
        MainScreen(model, state, code, onCode = { code = it }, onDepotMode = onDepotMode)
    }
    state.askPin?.let { address -> PinDialog(address, model::submitPin, model::dismissPin) }
}

@Composable
private fun MainScreen(model: ShopViewModel, state: ShopState, code: String, onCode: (String) -> Unit, onDepotMode: () -> Unit) {
    val context = LocalContext.current
    val scan = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.getStringExtra(MainActivity.EXTRA_BARCODE)?.let { model.send(null, it) }
    }
    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val heard = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS).orEmpty()
        val text = heard.firstNotNullOfOrNull { h -> RequestParser.parseSpoken(h)?.let { w -> listOfNotNull(w.model, w.size).joinToString(" ") } }
            ?: heard.firstOrNull() ?: return@rememberLauncherForActivityResult
        onCode(text)
        model.typed(text)
        if (RequestParser.parse(text).isNotEmpty()) model.ask(text)
    }
    var menu by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Edit?>(null) }
    val connected = state.link == Link.CONNECTED

    SweepScreen(
        title = stringResource(R.string.shop_ask),
        note = stringResource(
            when (state.link) {
                Link.CONNECTED -> R.string.shop_on
                Link.SEARCHING -> R.string.shop_looking_for
                else -> R.string.shop_off
            },
        ),
        actions = {
            IconAction(R.drawable.ic_settings, stringResource(R.string.settings)) { menu = true }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.shop_set_name, state.name)) }, onClick = { menu = false; editing = Edit.NAME })
                DropdownMenuItem(text = { Text(stringResource(R.string.shop_set_address, state.address ?: "—")) }, onClick = { menu = false; editing = Edit.ADDRESS })
                DropdownMenuItem(text = { Text(stringResource(R.string.shop_set_pin)) }, onClick = { menu = false; model.reenterPin() })
                DropdownMenuItem(text = { Text(stringResource(R.string.shop_set_depot_mode)) }, onClick = { menu = false; onDepotMode() })
            }
        },
    ) {
        if (state.link == Link.NOT_FOUND || state.link == Link.LOST) item {
            WarnBand(stringResource(R.string.shop_unreachable), Modifier.testTag("shop_offline"), onClick = { model.connect(force = state.address == null) })
        }
        state.update?.let { u -> item { UpdateRow(u, model::startUpdate) } }
        item {
            Column(Modifier.padding(horizontal = Space.l, vertical = Space.s), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                SweepButton(
                    stringResource(R.string.shop_scan_label),
                    { scan.launch(MainActivity.intent(context, MainActivity.Task.LOOKUP).putExtra(MainActivity.EXTRA_RETURN, true)) },
                    Modifier.fillMaxWidth().testTag("shop_scan"), icon = R.drawable.ic_scan, tall = true,
                )
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).border(1.5.dp, Palette.Mut, MaterialTheme.shapes.small),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f).padding(start = Space.m)) {
                        if (code.isEmpty()) Text(stringResource(R.string.shop_or_type), style = MaterialTheme.typography.bodyLarge, color = Palette.Mut)
                        BasicTextField(
                            code, { onCode(it); model.typed(it) },
                            Modifier.fillMaxWidth().testTag("shop_code"),
                            textStyle = CodeStyle.copy(color = Palette.Ink), cursorBrush = SolidColor(Palette.Act), singleLine = true,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { model.ask(code.trim()) }),
                        )
                    }
                    if (code.isEmpty()) IconAction(R.drawable.ic_mic, stringResource(R.string.shop_say), tint = Palette.Mut) {
                        val ask = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
                            .putExtra(RecognizerIntent.EXTRA_PROMPT, context.getString(R.string.shop_say_prompt))
                        runCatching { speech.launch(ask) }.onFailure { Toast.makeText(context, R.string.voice_unavailable, Toast.LENGTH_LONG).show() }
                    } else TextButton(onClick = { model.ask(code.trim()) }, Modifier.testTag("shop_send"), enabled = !state.sending) {
                        Text(stringResource(R.string.shop_send), style = MaterialTheme.typography.titleSmall, color = Palette.Act)
                    }
                }
                when (val h = state.hint) {
                    is Hint.InDepot -> Text(stringResource(R.string.shop_in_depot, h.where), style = MaterialTheme.typography.bodyMedium, color = Palette.Ok)
                    Hint.NotOnMap -> Text(stringResource(R.string.shop_not_on_map), style = MaterialTheme.typography.bodyMedium, color = Palette.Mut)
                    null -> Unit
                }
            }
        }
        if (state.outbox.isNotEmpty()) {
            item { SectionLabel(stringResource(R.string.shop_outbox, state.outbox.size)) }
            items(state.outbox, key = { "q${it.time}" }) { q ->
                ListRow(q.what, null, Modifier.testTag("queued"), left = age(context, q.time), onLongClick = { model.dropQueued(q) }) { StateWord(stringResource(R.string.shop_status_queued)) }
            }
            if (!connected) item { EmptyNote(stringResource(R.string.shop_outbox_note)) }
        }
        item { SectionLabel(stringResource(R.string.shop_mine)) }
        if (state.requests.isEmpty()) item { EmptyNote(stringResource(R.string.shop_empty)) }
        items(state.requests, key = { it.id }) { r -> RequestRow(r) { if (r.status == Requests.Status.MISSING) model.askAgain(r) } }
    }

    editing?.let { e ->
        TextDialog(
            title = stringResource(if (e == Edit.NAME) R.string.shop_name_title else R.string.shop_address_title),
            initial = if (e == Edit.NAME) state.name else state.address.orEmpty(),
            keyboard = if (e == Edit.NAME) KeyboardType.Text else KeyboardType.Uri,
            onDone = { if (e == Edit.NAME) model.setName(it) else model.setAddress(it); editing = null },
            onDismiss = { editing = null },
        )
    }
}

private enum class Edit { NAME, ADDRESS }

@Composable
private fun UpdateRow(u: Update, onUpdate: () -> Unit) {
    Column(Modifier.padding(horizontal = Space.l, vertical = Space.s)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.update_title, u.version), style = MaterialTheme.typography.titleSmall)
                Text(
                    if (u.progress != null) stringResource(R.string.update_progress, u.progress) else stringResource(R.string.update_body),
                    style = MaterialTheme.typography.bodyMedium, color = Palette.Mut,
                )
            }
            SweepButton(stringResource(R.string.update_button), onUpdate, kind = ButtonKind.TEXT, enabled = u.progress == null)
        }
        if (u.progress != null) FlatBar(u.progress / 100f, Modifier.padding(top = Space.s))
    }
}

@Composable
private fun RequestRow(r: ShopRequest, onClick: () -> Unit) {
    val context = LocalContext.current
    val (label, color) = when (r.status) {
        Requests.Status.LOOKING -> R.string.shop_status_looking to Palette.Act
        Requests.Status.SENT -> R.string.shop_status_sent to Palette.Ok
        Requests.Status.MISSING -> R.string.shop_status_missing to Palette.Bad
        Requests.Status.NEW -> R.string.shop_status_new to Palette.Mut
    }
    val status = stringResource(label)
    ListRow(
        r.model, listOfNotNull(r.color, r.size).joinToString(" ").ifEmpty { r.where }, Modifier.semantics { contentDescription = "${r.what}, $status" },
        left = age(context, r.time),
        onClick = if (r.status == Requests.Status.MISSING) onClick else null,
    ) { StateWord(status, color) }
}

/** Which size: the ones seen in the depot, the others struck through (still askable). */
@Composable
private fun SizeScreen(a: Asking, onBack: () -> Unit, onAsk: (String?) -> Unit, onNear: (Near) -> Unit) {
    var size by remember(a.model, a.missing) { mutableStateOf<String?>(null) }
    var near by remember(a.model, a.missing) { mutableStateOf<Near?>(null) }
    val seen = a.seen
    SweepScreen(
        title = listOfNotNull(a.model, a.missing).joinToString(" · "),
        onBack = onBack,
        foot = {
            Foot {
                val n = near
                SweepButton(
                    n?.let { stringResource(R.string.shop_ask_model, "${it.model} · ${it.size}") }
                        ?: size?.let { stringResource(R.string.shop_ask_size, it) } ?: stringResource(R.string.shop_pick_size),
                    { if (n != null) onNear(n) else size?.let(onAsk) }, Modifier.fillMaxWidth().testTag("ask_size"), enabled = n != null || size != null,
                )
                if (a.missing == null) SweepButton(stringResource(R.string.shop_ask_any), { onAsk(null) }, Modifier.fillMaxWidth(), ButtonKind.TEXT)
            }
        },
    ) {
        if (a.missing != null) item { WarnBand(stringResource(R.string.shop_not_there), bad = true) }
        item {
            Column(Modifier.padding(Space.l), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                if (a.missing == null) BoxLabel(a.model, a.color, "?")
                Text(
                    stringResource(if (a.missing != null) R.string.shop_other_sizes else R.string.shop_which_size),
                    style = MaterialTheme.typography.titleMedium,
                )
                // After "not there" only what was seen is worth offering.
                val cells = if (a.missing != null) seen.filter { it != a.missing } else sizeCells(seen)
                for (row in cells.chunked(3)) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (s in row) SizeCell(s, s == size, Modifier.weight(1f).testTag("size_$s"), missing = seen.isNotEmpty() && s !in seen, tall = true) { size = s; near = null }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
                Say(
                    stringResource(
                        when {
                            a.missing != null && cells.isEmpty() -> R.string.shop_no_other_size
                            seen.isEmpty() -> R.string.shop_not_on_map
                            a.missing != null -> R.string.shop_other_say
                            else -> R.string.shop_struck_say
                        },
                    ),
                )
                Spacer(Modifier.height(Space.s))
            }
        }
        if (a.near.isNotEmpty()) {
            item { SectionLabel(stringResource(R.string.shop_near, a.missing.orEmpty())) }
            items(a.near, key = { it.text }) { n ->
                OptionRow(
                    listOfNotNull(n.model, n.color).joinToString(" · "), n == near,
                    Modifier.padding(horizontal = Space.l, vertical = Space.xs).testTag("near_${n.model}"), onClick = { near = n; size = null },
                )
            }
        }
    }
}

/** A run of whole sizes around the ones seen (halves as seen), at least six. */
private fun sizeCells(seen: List<String>): List<String> {
    val whole = seen.mapNotNull { it.replace(',', '.').toDoubleOrNull()?.toInt() }
    var from = whole.minOrNull() ?: 36
    var to = whole.maxOrNull() ?: 41
    while (to - from < 5) { if (from > 36) from-- else to++ }
    return ((from..to).map { it.toString() } + seen).distinct().sortedBy { it.replace(',', '.').toDoubleOrNull() ?: 99.0 }
}

@Composable
private fun PinDialog(address: String, onPin: (String) -> Unit, onDismiss: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.shop_pin_title)) },
        text = {
            Column {
                Text(stringResource(R.string.shop_pin_body, address.substringBefore(':')))
                Spacer(Modifier.height(Space.m))
                OutlinedTextField(
                    value = pin,
                    onValueChange = { pin = it.filter(Char::isDigit).take(6) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.headlineSmall,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (pin.length >= 4) onPin(pin) }),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onPin(pin) }, enabled = pin.length >= 4) { Text(stringResource(android.R.string.ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

@Composable
fun TextDialog(title: String, initial: String, keyboard: KeyboardType, onDone: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text, onValueChange = { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("dialog_text"),
                keyboardOptions = KeyboardOptions(keyboardType = keyboard, capitalization = KeyboardCapitalization.Words),
            )
        },
        confirmButton = { TextButton(onClick = { if (text.isNotBlank()) onDone(text) }) { Text(stringResource(android.R.string.ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}
