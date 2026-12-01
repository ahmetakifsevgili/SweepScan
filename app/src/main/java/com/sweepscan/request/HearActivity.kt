package com.sweepscan.request

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.widget.Toast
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sweepscan.R
import com.sweepscan.ui.FindActivity
import com.sweepscan.ui.theme.ButtonKind
import com.sweepscan.ui.theme.CodeStyle
import com.sweepscan.ui.theme.FlatBar
import com.sweepscan.ui.theme.Foot
import com.sweepscan.ui.theme.IconAction
import com.sweepscan.ui.theme.ListRow
import com.sweepscan.ui.theme.OptionRow
import com.sweepscan.ui.theme.Palette
import com.sweepscan.ui.theme.Say
import com.sweepscan.ui.theme.SectionLabel
import com.sweepscan.ui.theme.Space
import com.sweepscan.ui.theme.SweepButton
import com.sweepscan.ui.theme.SweepScreen
import com.sweepscan.ui.theme.SweepTheme
import com.sweepscan.ui.theme.WarnBand

/**
 * Gives a request its code. WhatsApp → long press a voice note → Paylaş → SweepScan lands here: the
 * note is written down on the phone, the models it could mean are offered, one tap confirms. Also
 * opened from the queue for a voice message or a message without a code.
 */
class HearActivity : AppCompatActivity() {

    private val model: HearViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        model.start(intent.getLongExtra(EXTRA_REQUEST, 0L), VoiceNote.uri(intent))
        setContent {
            SweepTheme {
                HearScreen(model, onBack = ::finish) { digits, id ->
                    startActivity(FindActivity.intent(this, digits, id))
                    finish()
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        model.stopPlaying()
    }

    companion object {
        const val EXTRA_REQUEST = "request"

        fun intent(c: Context, request: Long): Intent = Intent(c, HearActivity::class.java).putExtra(EXTRA_REQUEST, request)
    }
}

@Composable
private fun HearScreen(model: HearViewModel, onBack: () -> Unit, onFound: (String, Long) -> Unit) {
    val s by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val r = s.request
    val codeless = r != null && !r.voice
    SweepScreen(
        title = stringResource(if (codeless) R.string.hear_title_codeless else R.string.hear_title),
        note = r?.let { stringResource(R.string.req_who, it.sender, Requests.clock(it.time)) },
        onBack = onBack,
        foot = {
            Foot {
                SweepButton(stringResource(R.string.hear_confirm), { model.confirm(onFound) }, Modifier.fillMaxWidth().testTag("hear_confirm"), enabled = s.chosen != null)
                if (r != null) SweepButton(stringResource(R.string.hear_drop), { model.drop(); onBack() }, Modifier.fillMaxWidth().testTag("hear_drop"), ButtonKind.TEXT)
            }
        },
    ) {
        if (codeless) item {
            Text("“${r!!.text}”", Modifier.padding(horizontal = Space.l, vertical = Space.s), style = MaterialTheme.typography.titleMedium, color = Palette.Ink)
        }
        if (s.broken) item { WarnBand(stringResource(R.string.hear_broken), bad = true) }
        if (s.hasNote) item {
            ListRow(
                stringResource(if (s.playing) R.string.hear_stop else R.string.hear_play), s.seconds?.let { stringResource(R.string.hear_seconds, it) },
                Modifier.testTag("hear_play"), code = false, onClick = model::togglePlay,
            ) { Icon(painterResource(if (s.playing) R.drawable.ic_pause else R.drawable.ic_play), null, tint = Palette.Act) }
        }
        if (s.hasNote) item { Progress(s.step) }
        else if (r?.voice == true && !s.broken) item {
            Column(Modifier.padding(horizontal = Space.l, vertical = Space.s), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                Say(stringResource(R.string.hear_how))
                SweepButton(stringResource(R.string.hear_whatsapp), { Requests.openWhatsApp(context) }, Modifier.fillMaxWidth(), ButtonKind.OUTLINED)
            }
        }
        if (s.offers.isNotEmpty()) {
            item { SectionLabel(stringResource(R.string.hear_which)) }
            items(s.offers, key = { it.wanted.digits }) { o -> OfferRow(o, o == s.chosen) { model.choose(o) } }
        } else if (s.step is Transcriber.Step.Heard && s.typed.isBlank()) item {
            Say(stringResource(R.string.hear_no_code), Modifier.padding(horizontal = Space.l, vertical = Space.s).testTag("hear_no_code"))
        }
        item { SectionLabel(stringResource(R.string.hear_type)) }
        item { CodeField(s.typed, model::type) { if (s.chosen != null) model.confirm(onFound) } }
    }
}

/** What the recogniser is doing, or what it heard. */
@Composable
private fun Progress(step: Transcriber.Step?) {
    Column(Modifier.padding(horizontal = Space.l, vertical = Space.s).testTag("hear_step"), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        when (step) {
            null, Transcriber.Step.Preparing -> Say(stringResource(R.string.hear_preparing))
            is Transcriber.Step.Downloading -> {
                Say(stringResource(R.string.hear_downloading))
                step.share?.let { FlatBar(it) }
            }
            is Transcriber.Step.Partial -> Text("“${step.text}…”", style = MaterialTheme.typography.titleMedium, color = Palette.Mut)
            is Transcriber.Step.Heard -> {
                Text(stringResource(R.string.hear_heard), style = MaterialTheme.typography.bodyMedium, color = Palette.Mut)
                Text("“${step.text}”", style = MaterialTheme.typography.titleMedium, color = Palette.Ink)
            }
            Transcriber.Step.Unavailable -> Say(stringResource(R.string.hear_unavailable))
        }
    }
}

@Composable
private fun OfferRow(o: Offer, selected: Boolean, onClick: () -> Unit) {
    val w = o.wanted
    val note = stringResource(if (o.close) R.string.hear_close else if (o.known) R.string.hear_known else R.string.hear_unknown)
    OptionRow(
        listOfNotNull(w.model, w.color, w.size).joinToString(" · "), selected,
        Modifier.padding(horizontal = Space.l, vertical = Space.xs).testTag("offer_${w.digits}"), sub = note, onClick = onClick,
    )
}

@Composable
private fun CodeField(text: String, onText: (String) -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val heard = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS).orEmpty()
        (heard.firstOrNull { RequestParser.parseSpoken(it) != null } ?: heard.firstOrNull())?.let(onText)
    }
    Row(
        Modifier.padding(horizontal = Space.l).fillMaxWidth().heightIn(min = 56.dp).border(1.5.dp, Palette.Mut, MaterialTheme.shapes.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f).padding(start = Space.m)) {
            if (text.isEmpty()) Text(stringResource(R.string.hear_field), style = MaterialTheme.typography.bodyLarge, color = Palette.Mut)
            BasicTextField(
                text, onText, Modifier.fillMaxWidth().testTag("hear_code"),
                textStyle = CodeStyle.copy(color = Palette.Ink), cursorBrush = SolidColor(Palette.Act), singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { onDone() }),
            )
        }
        IconAction(R.drawable.ic_mic, stringResource(R.string.req_say), tint = Palette.Mut) {
            val ask = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
                .putExtra(RecognizerIntent.EXTRA_PROMPT, context.getString(R.string.voice_prompt))
            runCatching { speech.launch(ask) }.onFailure { Toast.makeText(context, R.string.voice_unavailable, Toast.LENGTH_LONG).show() }
        }
    }
}
