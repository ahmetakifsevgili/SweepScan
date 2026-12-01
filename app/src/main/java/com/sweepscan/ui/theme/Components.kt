package com.sweepscan.ui.theme

import android.content.Context
import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sweepscan.R

private val Corner = RoundedCornerShape(4.dp)

/** A line along the top edge: what separates the items of a list. */
fun Modifier.topLine(color: Color): Modifier = drawBehind { drawLine(color, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) }

// ---- The two signs: plate and label --------------------------------------------------------------

/** What a plate says: depot, row, a column where the row has them, and the shelf where it is known. */
data class PlateText(val depot: String, val row: String, val column: String? = null, val level: String? = null)

/**
 * The sign at the end of a row. Small in lists; [big] fills the width with captions, and [target]
 * paints its last cell yellow (the one looked for).
 */
@Composable
fun Plate(p: PlateText, modifier: Modifier = Modifier, big: Boolean = false, target: Boolean = false) {
    val cells = listOfNotNull(
        p.depot to R.string.plate_depot,
        p.row to R.string.plate_row,
        p.column?.let { it to R.string.plate_column },
        p.level?.let { it to R.string.plate_level },
    )
    Row(
        modifier
            .then(if (big) Modifier.fillMaxWidth() else Modifier)
            .clip(RoundedCornerShape(3.dp))
            .background(Palette.Plate)
            .height(IntrinsicSize.Min)
            .semantics(mergeDescendants = true) {},
    ) {
        cells.forEachIndexed { i, (value, caption) ->
            val hit = target && i == cells.lastIndex
            val ink = if (hit) Palette.OnHit else Palette.OnPlate
            if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(Palette.OnPlate.copy(alpha = 0.35f)))
            Column(
                Modifier
                    .then(if (big) Modifier.weight(if (i == 1) 1.4f else 1f) else Modifier.widthIn(min = 30.dp))
                    .fillMaxHeight()
                    .then(if (hit) Modifier.background(Palette.Hit) else Modifier)
                    .padding(horizontal = Space.s, vertical = if (big) 8.dp else 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                if (big) Text(stringResource(caption), color = ink, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                Text(value, color = ink, style = SignStyle.copy(fontSize = if (big) 60.sp else 21.sp, lineHeight = if (big) 62.sp else 23.sp), maxLines = 1)
            }
        }
    }
}

/** The end of a box as it is printed: code, then colour and size. The eye matches it line by line. */
@Composable
fun BoxLabel(model: String, color: String?, size: String?, modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .border(1.5.dp, Palette.Ink)
            .background(Palette.Paper)
            .padding(horizontal = Space.m, vertical = Space.s),
    ) {
        Text(model, style = CodeStyle.copy(fontSize = 26.sp, lineHeight = 30.sp), color = Palette.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (color != null || size != null) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(color.orEmpty(), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = Palette.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (size != null) Text(size, style = CodeStyle.copy(fontSize = 26.sp, lineHeight = 30.sp), color = Palette.Ink, maxLines = 1)
        }
    }
}

/**
 * A row seen from the front: its shelves as lines, the part where the box is as a yellow band.
 * A sweep knows the part of the row, not the exact spot, so the band is wide and no box is drawn.
 * [from]..[to] are shares of the row's length; [level] null marks that part on every shelf, lightly.
 */
@Composable
fun Elevation(levels: Int, level: Int?, from: Float, to: Float, left: String, right: String, description: String, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val label = MaterialTheme.typography.bodySmall
    val ink = Palette.Ink
    val mut = Palette.Mut
    val n = levels.coerceIn(1, 6)
    Canvas(
        modifier
            .fillMaxWidth()
            .height((n * 26 + 26).dp)
            .semantics { contentDescription = description }
            .testTag("elevation"),
    ) {
        val x0 = 26.dp.toPx()
        val x1 = size.width - 1.dp.toPx()
        val h = 26.dp.toPx()
        val w = x1 - x0
        for (i in 0 until n) {
            val lv = n - i
            val y = i * h
            val on = level == lv || (level == null && n == 1)
            if (on || level == null) drawRect(
                if (on) Palette.Hit else Palette.Hit.copy(alpha = 0.45f),
                Offset(x0 + w * from, y + 3.dp.toPx()), Size(w * (to - from), h - 5.dp.toPx()),
            )
            drawLine(ink, Offset(x0, y + h), Offset(x1, y + h), 1.6.dp.toPx())
            val t = measurer.measure(lv.toString(), label.copy(color = if (on) ink else mut, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal))
            drawText(t, topLeft = Offset(10.dp.toPx() - t.size.width / 2f, y + (h - t.size.height) / 2))
        }
        drawLine(ink, Offset(x0, 0f), Offset(x0, n * h), 1.6.dp.toPx())
        drawLine(ink, Offset(x1, 0f), Offset(x1, n * h), 1.6.dp.toPx())
        val l = measurer.measure(left, label.copy(color = mut))
        val r = measurer.measure(right, label.copy(color = mut))
        drawText(l, topLeft = Offset(x0, n * h + 4.dp.toPx()))
        drawText(r, topLeft = Offset(x1 - r.size.width, n * h + 4.dp.toPx()))
    }
}

// ---- Buttons ------------------------------------------------------------------------------------

/** FILLED: the one thing to do. OUTLINED: the second. TEXT: the way out. */
enum class ButtonKind { FILLED, OUTLINED, TEXT }

@Composable
fun SweepButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.FILLED,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
    /** The shop floor's scan button. */
    tall: Boolean = false,
) {
    val ink = when {
        !enabled -> Palette.Mut
        kind == ButtonKind.FILLED -> Palette.OnAct
        kind == ButtonKind.TEXT -> Palette.Act
        else -> Palette.Ink
    }
    Row(
        modifier
            .heightIn(min = if (tall) 84.dp else if (kind == ButtonKind.TEXT) 48.dp else 56.dp)
            .clip(Corner)
            .then(
                when (kind) {
                    ButtonKind.FILLED -> Modifier.background(if (enabled) Palette.Act else Palette.Sub)
                    ButtonKind.OUTLINED -> Modifier.border(1.5.dp, if (enabled) Palette.Ink else Palette.Line, Corner)
                    ButtonKind.TEXT -> Modifier
                },
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = Space.m, vertical = Space.s),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(painterResource(icon), null, tint = ink, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(Space.s))
        }
        val style = MaterialTheme.typography.labelLarge
        Text(text, color = ink, style = if (tall) style.copy(fontSize = 20.sp, lineHeight = 24.sp) else style, maxLines = 2, textAlign = TextAlign.Center)
    }
}

/** The buttons at the bottom of a screen, clear of the navigation bar when [inset]. */
@Composable
fun Foot(inset: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(Palette.Bg)
            .then(if (inset) Modifier.windowInsetsPadding(WindowInsets.navigationBars) else Modifier)
            .padding(start = Space.l, end = Space.l, top = Space.m, bottom = Space.m),
        verticalArrangement = Arrangement.spacedBy(Space.s),
        content = content,
    )
}

// ---- Screen frame and bottom tabs ----------------------------------------------------------------

/** The three places of the app. */
enum class NavTab(val label: Int) { JOBS(R.string.tab_jobs), RACKS(R.string.tab_racks), SHIP(R.string.tab_ship) }

/** Where each tab lives; set once by the app (the screens are activities). */
object NavTargets {
    var open: (Context, NavTab) -> Unit = { _, _ -> }

    fun go(c: Context, tab: NavTab) = open(c, tab)

    /** An intent that brings an open tab back instead of stacking a new one, without a slide. */
    fun tabIntent(c: Context, cls: Class<*>): Intent =
        Intent(c, cls).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NO_ANIMATION)
}

/** Words only; the open one is bold under a line. */
@Composable
fun SweepTabs(selected: NavTab, waiting: Int = 0) {
    val context = LocalContext.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(Palette.Bg)
            .topLine(Palette.Line)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .testTag("navbar"),
    ) {
        for (tab in NavTab.entries) {
            val on = tab == selected
            val line = if (on) Palette.Ink else Color.Transparent
            Text(
                stringResource(tab.label) + if (tab == NavTab.JOBS && waiting > 0) " $waiting" else "",
                Modifier
                    .weight(1f)
                    .clickable(role = Role.Tab) { if (!on) NavTargets.go(context, tab) }
                    .semantics { this.selected = on }
                    .drawBehind { drawRect(line, size = Size(size.width, 3.dp.toPx())) }
                    .padding(vertical = 17.dp)
                    .testTag("tab_${tab.name.lowercase()}"),
                color = if (on) Palette.Ink else Palette.Mut,
                style = if (on) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
    }
}

/** Title line of a screen: back, the title, a note or actions on the right. */
@Composable
fun TopLine(title: String, onBack: (() -> Unit)? = null, note: String? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = if (onBack == null) Space.l else Space.xs, end = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) IconButton(onClick = onBack, Modifier.testTag("back")) {
            Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back), tint = Palette.Ink)
        }
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = Palette.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!note.isNullOrEmpty()) Text(note, Modifier.padding(horizontal = Space.s), style = MaterialTheme.typography.bodySmall, color = Palette.Mut, maxLines = 1)
        actions()
    }
}

/**
 * A screen: the title line, a list that runs to the edges (each item brings its own gutter), an
 * optional [foot] and, for the three main screens, the tabs.
 */
@Composable
fun SweepScreen(
    title: String,
    note: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    tab: NavTab? = null,
    waiting: Int = 0,
    foot: (@Composable () -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    Surface(Modifier.fillMaxSize(), color = Palette.Bg, contentColor = Palette.Ink) {
        val sides = WindowInsetsSides.Top + WindowInsetsSides.Horizontal
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(sides))) {
            TopLine(title, onBack, note, actions)
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = Space.xl), content = content)
            if (foot != null) foot()
            if (tab != null) SweepTabs(tab, waiting)
            else if (foot == null) Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars))
        }
    }
}

// ---- Building blocks ----------------------------------------------------------------------------

@Composable
fun SectionLabel(text: String, action: String? = null, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = Space.l, end = Space.l, top = Space.l, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = Palette.Mut)
        if (action != null) Text(
            action,
            Modifier.clickable(role = Role.Button, onClick = onAction).padding(vertical = Space.xs),
            style = MaterialTheme.typography.labelMedium, color = Palette.Act,
        )
    }
}

/** How a row of a list reads: [LATE] is red, [OLD] quiet, [FIRST] on a tinted ground. */
enum class RowTone { PLAIN, LATE, OLD, FIRST }

/**
 * One line of a list: a short note on the left (an age), the code with a line under it, and on the
 * right a plate, a word or a number.
 */
@Composable
fun ListRow(
    title: String,
    sub: String?,
    modifier: Modifier = Modifier,
    left: String? = null,
    tone: RowTone = RowTone.PLAIN,
    code: Boolean = true,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    right: @Composable () -> Unit = {},
) {
    Row(
        modifier
            .fillMaxWidth()
            .then(if (tone == RowTone.FIRST) Modifier.background(Palette.Sub) else Modifier)
            .topLine(Palette.Line)
            .then(if (onClick != null || onLongClick != null) Modifier.combinedClickable(role = Role.Button, onLongClick = onLongClick, onClick = onClick ?: {}) else Modifier)
            .heightIn(min = 64.dp)
            .padding(horizontal = Space.l, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val late = tone == RowTone.LATE
        if (left != null) Text(
            left, Modifier.widthIn(min = 56.dp).padding(end = Space.s),
            style = if (late) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodySmall,
            color = if (late) Palette.Bad else Palette.Mut, maxLines = 1,
        )
        Column(Modifier.weight(1f)) {
            Text(
                title, style = if (code) CodeStyle else MaterialTheme.typography.titleSmall,
                color = if (tone == RowTone.OLD) Palette.Mut else Palette.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (!sub.isNullOrEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = if (late) Palette.Bad else Palette.Mut, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(Space.m))
        right()
    }
}

/** A state as a word. */
@Composable
fun StateWord(text: String, color: Color = Palette.Mut) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = color, maxLines = 1)
}

/** A band across the screen: what needs a look first. */
@Composable
fun WarnBand(text: String, modifier: Modifier = Modifier, bad: Boolean = false, onClick: (() -> Unit)? = null) {
    Text(
        text,
        modifier
            .fillMaxWidth()
            .background(if (bad) Palette.BadBand else Palette.Warn)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = Space.l, vertical = Space.m),
        style = MaterialTheme.typography.titleSmall,
        color = if (bad) Color.White else Palette.OnWarn,
    )
}

/** The result of reading a box: a word and what differs, on green or red. */
@Composable
fun VerdictBand(title: String, sub: String, ok: Boolean, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().background(if (ok) Palette.OkBand else Palette.BadBand).padding(horizontal = Space.l, vertical = 14.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall, color = Color.White)
        if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodyLarge, color = Color.White)
    }
}

/** Plain guidance, as it would be said. */
@Composable
fun Say(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodyLarge, color = Palette.Ink)
}

/** A choice in a list of choices. */
@Composable
fun OptionRow(title: String, selected: Boolean, modifier: Modifier = Modifier, sub: String? = null, onClick: () -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(Corner)
            .border(if (selected) 2.5.dp else 1.5.dp, if (selected) Palette.Act else Palette.Line, Corner)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 14.dp, vertical = 15.dp),
    ) {
        Text(title, style = if (selected) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyLarge, color = Palette.Ink)
        if (sub != null) Text(sub, style = MaterialTheme.typography.bodyMedium, color = Palette.Mut)
    }
}

/** A size to pick. [missing]: not seen in the last sweep (struck through, still pickable). */
@Composable
fun SizeCell(text: String, selected: Boolean, modifier: Modifier = Modifier, missing: Boolean = false, tall: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier
            .heightIn(min = if (tall) 60.dp else 48.dp)
            .clip(Corner)
            .then(if (selected) Modifier.background(Palette.Ink) else Modifier.border(1.5.dp, Palette.Line, Corner))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = Space.m),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, style = CodeStyle.copy(fontSize = if (tall) 20.sp else 17.sp),
            color = if (selected) Palette.Bg else if (missing) Palette.Mut else Palette.Ink,
            textDecoration = if (missing) TextDecoration.LineThrough else null, maxLines = 1,
        )
    }
}

/** Something to check before going on: a square to tick, the whole line tappable. */
@Composable
fun CheckRow(text: String, checked: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier
            .fillMaxWidth()
            .topLine(Palette.Line)
            .clickable(role = Role.Checkbox, onClick = onClick)
            .heightIn(min = 60.dp)
            .padding(horizontal = Space.l, vertical = Space.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(24.dp).then(if (checked) Modifier.background(Palette.Act) else Modifier.border(2.dp, Palette.Ink)),
            contentAlignment = Alignment.Center,
        ) { if (checked) Icon(painterResource(R.drawable.ic_done), null, tint = Palette.OnAct, modifier = Modifier.size(18.dp)) }
        Spacer(Modifier.width(Space.m))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = Palette.Ink)
    }
}

/** Numbers side by side between two lines: value, then what it is. */
@Composable
fun SumStrip(vararg parts: Pair<String, String>) {
    val line = Palette.Line
    Row(
        Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .topLine(line)
            .drawBehind { drawLine(line, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx()) },
    ) {
        parts.forEachIndexed { i, (value, label) ->
            if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(line))
            Column(Modifier.weight(1f).padding(horizontal = Space.l, vertical = Space.m)) {
                Text(value, style = CodeStyle.copy(fontSize = 26.sp, lineHeight = 30.sp), color = Palette.Ink, maxLines = 1)
                Text(label, style = MaterialTheme.typography.bodySmall, color = Palette.Mut, maxLines = 2)
            }
        }
    }
}

/** A flat bar: [share] 0..1 of it is done. */
@Composable
fun FlatBar(share: Float, modifier: Modifier = Modifier, thick: Boolean = false) {
    val track = Palette.Line
    val fill = Palette.Ink
    Canvas(modifier.fillMaxWidth().height(if (thick) 14.dp else 6.dp)) {
        drawRect(track)
        drawRect(fill, size = Size(size.width * share.coerceIn(0f, 1f), size.height))
    }
}

/** Title, a line under it, the whole row tappable; a line above. */
@Composable
fun SettingRow(title: String, subtitle: String?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .topLine(Palette.Line)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = Space.l, vertical = 14.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = Palette.Ink)
        if (!subtitle.isNullOrEmpty()) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = Palette.Mut)
    }
}

/** Muted text: an empty list, a hint. */
@Composable
fun EmptyNote(text: String, modifier: Modifier = Modifier, inset: Boolean = true) {
    Text(text, if (inset) modifier.padding(horizontal = Space.l, vertical = Space.m) else modifier, style = MaterialTheme.typography.bodyMedium, color = Palette.Mut)
}

/** An icon button from the app's drawables. */
@Composable
fun IconAction(@DrawableRes icon: Int, description: String, modifier: Modifier = Modifier, tint: Color = Palette.Ink, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier) { Icon(painterResource(icon), description, tint = tint) }
}

/** The search field's frame and the scan button beside it; [field] is what is inside the frame. */
@Composable
fun SearchLine(onScan: () -> Unit, modifier: Modifier = Modifier, field: @Composable RowScope.() -> Unit) {
    Row(modifier.fillMaxWidth().padding(horizontal = Space.l, vertical = Space.xs).height(IntrinsicSize.Min)) {
        Row(
            Modifier.weight(1f).heightIn(min = 54.dp).border(1.5.dp, Palette.Mut, Corner).clip(Corner),
            verticalAlignment = Alignment.CenterVertically,
            content = field,
        )
        Spacer(Modifier.width(Space.s))
        Row(
            Modifier
                .fillMaxHeight()
                .clip(Corner)
                .background(Palette.Act)
                .clickable(role = Role.Button, onClick = onScan)
                .padding(horizontal = 14.dp)
                .testTag("scan"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_scan), null, tint = Palette.OnAct, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.scan_short), style = MaterialTheme.typography.labelLarge, color = Palette.OnAct)
        }
    }
}
