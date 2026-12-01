package com.sweepscan.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.sweepscan.R
import com.sweepscan.location.LocationCode
import com.sweepscan.location.LocationStore
import com.sweepscan.location.SiteLayout
import com.sweepscan.request.BoxCheck
import com.sweepscan.request.Requests
import com.sweepscan.ui.theme.BoxLabel
import com.sweepscan.ui.theme.ButtonKind
import com.sweepscan.ui.theme.Foot
import com.sweepscan.ui.theme.ListRow
import com.sweepscan.ui.theme.Palette
import com.sweepscan.ui.theme.Plate
import com.sweepscan.ui.theme.Say
import com.sweepscan.ui.theme.SectionLabel
import com.sweepscan.ui.theme.Space
import com.sweepscan.ui.theme.StateWord
import com.sweepscan.ui.theme.SumStrip
import com.sweepscan.ui.theme.SweepButton
import com.sweepscan.ui.theme.TopLine
import com.sweepscan.ui.theme.VerdictBand
import com.sweepscan.ui.theme.WarnBand

/** What the camera screen shows over the picture once it has an answer. */
sealed interface CameraResult {
    /** A box was read for a request: is it the one? [box] null = nothing known about the barcode. */
    data class Verdict(val request: Requests.Request, val result: BoxCheck.Result, val box: Box?) : CameraResult {
        data class Box(val model: String, val color: String?, val size: String?)
    }

    /** "The label cannot be read": compare by eye. */
    data class ByEye(val request: Requests.Request) : CameraResult

    /** Before a row is saved: labels seen but not read. */
    data class Unread(val code: LocationCode, val count: Int, val pictures: List<android.graphics.Bitmap> = emptyList()) : CameraResult

    /** A row was saved: what changed. */
    data class Changes(val saved: LocationStore.Saved, val lines: List<Line>, val next: LocationCode?) : CameraResult {
        /** [elsewhere]: the box is recorded in another row now, so it is not lost. */
        data class Line(val title: String, val sub: String?, val added: Boolean, val elsewhere: LocationCode?)
    }
}

private const val UNREAD_PICTURES = 3

/** A panel over the lower part of the camera picture; taps above it do nothing. */
@Composable
private fun OverCamera(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } }, verticalArrangement = Arrangement.Bottom) {
        Spacer(Modifier.weight(1f))
        Column(Modifier.fillMaxWidth().background(Palette.Bg)) { content() }
    }
}

@Composable
fun VerdictPanel(v: CameraResult.Verdict, onSent: (String?) -> Unit, onAgain: () -> Unit) {
    val r = v.request
    val box = v.box
    val asked = listOfNotNull(r.model ?: r.digits, r.color, r.size).joinToString(" · ")
    val read = box?.let { listOfNotNull(it.model, it.color, it.size).joinToString(" · ") }.orEmpty()
    val title = stringResource(
        when (v.result) {
            BoxCheck.Result.MATCH -> R.string.verdict_match
            BoxCheck.Result.SIZE_UNKNOWN -> R.string.verdict_size_unknown
            BoxCheck.Result.WRONG_SIZE -> R.string.verdict_wrong_size
            BoxCheck.Result.WRONG_COLOR -> R.string.verdict_wrong_color
            BoxCheck.Result.WRONG_MODEL -> R.string.verdict_wrong_model
            BoxCheck.Result.UNKNOWN -> R.string.verdict_unknown
        },
    )
    val sub = when (v.result) {
        BoxCheck.Result.MATCH -> read
        BoxCheck.Result.WRONG_SIZE -> stringResource(R.string.verdict_read_asked, box?.size.orEmpty(), r.size.orEmpty())
        BoxCheck.Result.WRONG_COLOR -> stringResource(R.string.verdict_read_asked, box?.color.orEmpty(), r.color.orEmpty())
        BoxCheck.Result.WRONG_MODEL -> stringResource(R.string.verdict_read_asked, box?.model.orEmpty(), r.model ?: r.digits.orEmpty())
        BoxCheck.Result.SIZE_UNKNOWN, BoxCheck.Result.UNKNOWN -> stringResource(R.string.verdict_asked, asked)
    }
    val say = stringResource(
        when (v.result) {
            BoxCheck.Result.MATCH -> R.string.verdict_match_say
            BoxCheck.Result.SIZE_UNKNOWN -> R.string.verdict_size_unknown_say
            BoxCheck.Result.WRONG_SIZE -> R.string.verdict_wrong_size_say
            BoxCheck.Result.WRONG_COLOR -> R.string.verdict_wrong_color_say
            BoxCheck.Result.WRONG_MODEL -> R.string.verdict_wrong_model_say
            BoxCheck.Result.UNKNOWN -> R.string.verdict_unknown_say
        },
    )
    OverCamera {
        VerdictBand(title, sub, v.result == BoxCheck.Result.MATCH, Modifier.testTag("verdict"))
        Say(say, Modifier.padding(horizontal = Space.l, vertical = Space.m))
        Foot {
            val wide = Modifier.fillMaxWidth()
            when (v.result) {
                BoxCheck.Result.MATCH -> {
                    SweepButton(stringResource(R.string.req_sent), { onSent(null) }, wide.testTag("btn_sent"))
                    SweepButton(stringResource(R.string.verdict_again), onAgain, wide.testTag("btn_again"), ButtonKind.TEXT)
                }
                BoxCheck.Result.SIZE_UNKNOWN, BoxCheck.Result.UNKNOWN -> {
                    SweepButton(stringResource(R.string.verdict_other_box), onAgain, wide.testTag("btn_again"))
                    SweepButton(stringResource(R.string.verdict_by_eye_yes), { onSent(null) }, wide.testTag("btn_sent"), ButtonKind.OUTLINED)
                }
                else -> {
                    SweepButton(stringResource(R.string.verdict_other_box), onAgain, wide.testTag("btn_again"), icon = R.drawable.ic_scan)
                    val size = box?.size
                    // Another size can be what the customer takes: the answer then names that size.
                    if (v.result == BoxCheck.Result.WRONG_SIZE && size != null) {
                        SweepButton(stringResource(R.string.verdict_send_size, size), { onSent(size) }, wide.testTag("btn_send_size"), ButtonKind.TEXT)
                    }
                }
            }
        }
    }
}

@Composable
fun ByEyePanel(r: Requests.Request, onSent: () -> Unit, onBack: () -> Unit) = OverCamera {
    Column(Modifier.padding(start = Space.l, end = Space.l, top = Space.l), verticalArrangement = Arrangement.spacedBy(Space.m)) {
        Text(stringResource(R.string.by_eye_title), style = MaterialTheme.typography.titleMedium, color = Palette.Ink)
        BoxLabel(r.model ?: r.digits.orEmpty(), r.color, r.size)
    }
    Foot {
        SweepButton(stringResource(R.string.by_eye_yes), onSent, Modifier.fillMaxWidth().testTag("btn_sent"))
        SweepButton(stringResource(R.string.by_eye_back), onBack, Modifier.fillMaxWidth(), ButtonKind.TEXT)
    }
}

@Composable
fun UnreadPanel(u: CameraResult.Unread, layout: SiteLayout, onShow: () -> Unit, onSkip: () -> Unit) = OverCamera {
    Column(Modifier.padding(start = Space.l, end = Space.l, top = Space.l), verticalArrangement = Arrangement.spacedBy(Space.m)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                androidx.compose.ui.res.pluralStringResource(R.plurals.unread_title, u.count, u.count), Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium, color = Palette.Ink,
            )
            Plate(plateOf(layout, u.code))
        }
        if (u.pictures.isNotEmpty()) Row(Modifier.fillMaxWidth().testTag("unread_pictures"), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            val label = stringResource(R.string.unread_picture)
            for (p in u.pictures.takeLast(UNREAD_PICTURES)) Image(
                p.asImageBitmap(), label, Modifier.weight(1f).height(96.dp).border(1.dp, Palette.Line), contentScale = ContentScale.Crop,
            )
            // One or two keep their size instead of filling the line.
            repeat(UNREAD_PICTURES - u.pictures.size) { Spacer(Modifier.weight(1f)) }
        }
        Say(stringResource(R.string.unread_say))
    }
    Foot {
        SweepButton(stringResource(R.string.unread_show), onShow, Modifier.fillMaxWidth().testTag("btn_show"), icon = R.drawable.ic_scan)
        SweepButton(stringResource(R.string.unread_skip), onSkip, Modifier.fillMaxWidth().testTag("btn_skip"), ButtonKind.TEXT)
    }
}

@Composable
fun ChangesPanel(c: CameraResult.Changes, layout: SiteLayout, onNext: () -> Unit, onAgain: () -> Unit, onDone: () -> Unit) {
    val saved = c.saved
    val diff = saved.diff
    Column(
        Modifier
            .fillMaxSize()
            .background(Palette.Bg)
            .pointerInput(Unit) { detectTapGestures { } }
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .testTag("changes"),
    ) {
        TopLine(layout.describe(saved.code)) { Plate(plateOf(layout, saved.code), Modifier.padding(end = Space.m)) }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            item {
                if (diff.firstSweep) SumStrip(saved.labels.toString() to stringResource(R.string.diff_labels))
                else SumStrip(
                    diff.added.size.toString() to stringResource(R.string.diff_new),
                    diff.removed.size.toString() to stringResource(R.string.diff_gone),
                    (diff.unchanged + diff.changed.size).toString() to stringResource(R.string.diff_same),
                )
            }
            if (saved.unknown > 0) item { WarnBand(stringResource(R.string.row_unknown_models, saved.unknown)) }
            if (diff.firstSweep) item { Say(stringResource(R.string.diff_first), Modifier.padding(Space.l)) }
            else {
                section(R.string.diff_gone, c.lines.filter { !it.added }, layout)
                section(R.string.diff_new, c.lines.filter { it.added }, layout)
            }
        }
        Foot {
            SweepButton(
                c.next?.let { stringResource(R.string.row_next, layout.short(it)) } ?: stringResource(R.string.row_pick_other),
                onNext, Modifier.fillMaxWidth().testTag("btn_next"),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                SweepButton(stringResource(R.string.diff_again), onAgain, Modifier.weight(1f).testTag("btn_again"), ButtonKind.OUTLINED)
                SweepButton(stringResource(R.string.row_done), onDone, Modifier.weight(1f).testTag("btn_done"), ButtonKind.OUTLINED)
            }
        }
    }
}

private fun LazyListScope.section(title: Int, lines: List<CameraResult.Changes.Line>, layout: SiteLayout) {
    if (lines.isEmpty()) return
    item { SectionLabel(stringResource(title)) }
    items(lines) { l ->
        ListRow(l.title, l.sub) {
            when {
                // Found in another row: moved, not lost.
                l.elsewhere != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    StateWord(stringResource(if (l.added) R.string.diff_was else R.string.diff_now))
                    Spacer(Modifier.padding(3.dp))
                    Plate(plateOf(layout, l.elsewhere))
                }
                l.added -> StateWord(stringResource(R.string.diff_word_new), Palette.Ok)
                else -> StateWord(stringResource(R.string.diff_word_gone), Palette.Bad)
            }
        }
    }
}
