package com.sweepscan.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.sweepscan.R
import com.sweepscan.SweepScanApp
import com.sweepscan.location.LocationCode
import com.sweepscan.location.RouteFinder
import com.sweepscan.location.RowFlags
import com.sweepscan.location.RowPosition
import com.sweepscan.location.SightingWithModel
import com.sweepscan.location.SiteLayout
import com.sweepscan.request.BoxCheck
import com.sweepscan.request.Requests
import com.sweepscan.ui.theme.BoxLabel
import com.sweepscan.ui.theme.ButtonKind
import com.sweepscan.ui.theme.CodeStyle
import com.sweepscan.ui.theme.Elevation
import com.sweepscan.ui.theme.EmptyNote
import com.sweepscan.ui.theme.Foot
import com.sweepscan.ui.theme.IconAction
import com.sweepscan.ui.theme.ListRow
import com.sweepscan.ui.theme.NavTab
import com.sweepscan.ui.theme.NavTargets
import com.sweepscan.ui.theme.OptionRow
import com.sweepscan.ui.theme.Palette
import com.sweepscan.ui.theme.Plate
import com.sweepscan.ui.theme.PlateText
import com.sweepscan.ui.theme.RowTone
import com.sweepscan.ui.theme.Say
import com.sweepscan.ui.theme.SearchLine
import com.sweepscan.ui.theme.SectionLabel
import com.sweepscan.ui.theme.SizeCell
import com.sweepscan.ui.theme.Space
import com.sweepscan.ui.theme.SweepButton
import com.sweepscan.ui.theme.SweepTheme
import com.sweepscan.ui.theme.TopLine
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * "Where is this model?". Searching shows models as soon as three digits are typed, then the
 * places of one, nearest first, then one place: the box's label, the plate of its shelf, and where
 * along the row (the latest shelf photo, or the row from the front). Opened for a request it goes
 * straight to the nearest place, and the request is closed from here: by reading the box, or with
 * a reason when it is not there.
 *
 * The map screen ([LocationActivity]) stays for the plan, editing rows, labels and pick lists.
 */
class FindActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val query = intent.getStringExtra(LocationActivity.EXTRA_QUERY).orEmpty()
        val request = intent.getLongExtra(LocationActivity.EXTRA_REQUEST, 0L)
        val focus = intent.getBooleanExtra(LocationActivity.EXTRA_FOCUS, query.isEmpty())
        val missing = intent.getBooleanExtra(EXTRA_MISSING, false)
        setContent { SweepTheme { FindScreen(query, focus, request, missing, onBack = ::finish) } }
    }

    companion object {
        private const val EXTRA_MISSING = "missing"

        fun intent(c: Context, query: String?, request: Long = 0L): Intent =
            Intent(c, FindActivity::class.java)
                .putExtra(LocationActivity.EXTRA_QUERY, query)
                .putExtra(LocationActivity.EXTRA_FOCUS, query.isNullOrEmpty())
                .apply { if (request != 0L) putExtra(LocationActivity.EXTRA_REQUEST, request) }

        /** The request's "not there" screen: other places first, then why. */
        fun missingIntent(c: Context, query: String?, request: Long): Intent = intent(c, query, request).putExtra(EXTRA_MISSING, true)
    }
}

/** One place a model was seen, with what its screen needs. */
private data class Place(
    val code: LocationCode,
    val items: List<SightingWithModel>,
    val distance: Float,
    /** Where along the row, 0 = left end (for a row without columns). */
    val along: Float,
    /** Which model from the left in the row, 0 = not known. */
    val nth: Int,
    /** 1 = bottom shelf, null = not known. */
    val level: Int?,
    val seen: Long,
)

/** One model in one colour, and where it was seen, nearest first. */
private data class Model(val key: String, val model: String, val color: String?, val sizes: List<String>, val places: List<Place>) {
    val sizeRange: String get() = sizeRange(sizes)
}

private sealed interface Answer {
    data object Typing : Answer
    data object Busy : Answer
    data class None(val similar: List<String>, val unmapped: Int, val stale: Int) : Answer
    data class Found(val models: List<Model>, val size: String?) : Answer
}

private fun sizeRange(sizes: List<String>): String = when {
    sizes.isEmpty() -> ""
    sizes.size == 1 -> sizes.first()
    else -> sizes.first() + "–" + sizes.last()
}

@Composable
private fun FindScreen(initial: String, focus: Boolean, requestId: Long, startMissing: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as SweepScanApp
    val layout = app.locations.layout
    var query by remember { mutableStateOf(initial) }
    var answer by remember { mutableStateOf<Answer>(Answer.Typing) }
    var sizeFilter by remember { mutableStateOf<String?>(null) }
    var modelKey by remember { mutableStateOf<String?>(null) }
    var chosen by remember { mutableStateOf<LocationCode?>(null) }
    var missing by remember { mutableStateOf(startMissing) }
    val changes by Requests.changes.collectAsState()
    val request = remember(changes) { if (requestId == 0L) null else Requests.recent(context).firstOrNull { it.id == requestId } }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }

    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val said = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (r.resultCode == Activity.RESULT_OK && said != null) query = said.filter { it.isDigit() || it == ' ' }.trim().ifEmpty { said }
    }

    LaunchedEffect(Unit) { if (focus) runCatching { focusRequester.requestFocus() } }
    LaunchedEffect(query) {
        val digits = query.filter { it.isDigit() }
        if (digits.length < 3) {
            answer = Answer.Typing
            return@LaunchedEffect
        }
        if (answer !is Answer.Found) answer = Answer.Busy
        delay(220)
        val asked = query
        search(context, asked) { found ->
            // A late answer never replaces what was typed since.
            if (asked != query) return@search
            answer = found
            val models = (found as? Answer.Found)?.models.orEmpty()
            val one = models.singleOrNull() ?: request?.let { r ->
                // A request's colour picks the model by itself.
                models.filter { m -> r.color != null && m.color != null && BoxCheck.sameColor(r.color, m.color) }.singleOrNull()
            }
            modelKey = one?.key
            // A box's own size, or the size the request asks for.
            sizeFilter = (found as? Answer.Found)?.size ?: request?.size?.takeIf { it in one?.sizes.orEmpty() }
            chosen = null
        }
    }

    val found = answer as? Answer.Found
    val model = found?.models?.firstOrNull { it.key == modelKey }
    val places = model?.places?.filter { p -> sizeFilter == null || p.items.any { it.size == sizeFilter } }.orEmpty()
    // A request goes straight to the nearest place; a search with several places lists them first.
    val place = places.firstOrNull { it.code == chosen } ?: places.firstOrNull()?.takeIf { request != null || places.size == 1 }
    val open = request?.status?.open == true

    BackHandler(enabled = (missing && !startMissing) || (chosen != null) || (modelKey != null && (found?.models?.size ?: 0) > 1)) {
        when {
            missing && !startMissing -> missing = false
            chosen != null -> chosen = null
            else -> modelKey = null
        }
    }

    Surface(Modifier.fillMaxSize(), color = Palette.Bg, contentColor = Palette.Ink) {
        val sides = WindowInsetsSides.Top + WindowInsetsSides.Horizontal
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(sides)).imePadding()) {
            if (missing && request != null) {
                MissingScreen(request, model, places, layout, onBack = { if (startMissing) onBack() else missing = false }, onPlace = { chosen = it; missing = false })
                return@Column
            }
            if (request != null) {
                TopLine(request.sender.ifBlank { stringResource(R.string.req_one) }, onBack, note = age(context, request.time)) {
                    if (request.status == Requests.Status.NEW) TextButton(onClick = { tellLooking(context, request) }) {
                        Text(stringResource(R.string.req_looking), style = MaterialTheme.typography.labelMedium, color = Palette.Act)
                    }
                }
            } else {
                TopLine(stringResource(R.string.find_title_bar), onBack)
                SearchLine(onScan = { context.startActivity(MainActivity.intent(context, MainActivity.Task.LOOKUP)) }) {
                    Box(Modifier.weight(1f).padding(start = Space.m)) {
                        if (query.isEmpty()) Text(stringResource(R.string.home_search_hint), color = Palette.Mut, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        BasicTextField(
                            query, { query = it },
                            Modifier.fillMaxWidth().focusRequester(focusRequester).testTag("find_query"),
                            textStyle = CodeStyle.copy(color = Palette.Ink),
                            cursorBrush = SolidColor(Palette.Act),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                        )
                    }
                    if (query.isNotEmpty()) IconAction(R.drawable.ic_close, stringResource(R.string.clear), tint = Palette.Mut) { query = "" }
                    else IconAction(R.drawable.ic_mic, stringResource(R.string.find_voice), tint = Palette.Mut) {
                        runCatching {
                            speech.launch(
                                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
                                    .putExtra(RecognizerIntent.EXTRA_PROMPT, context.getString(R.string.find_voice)),
                            )
                        }.onFailure { context.startActivity(Intent(context, com.sweepscan.request.VoiceRequestActivity::class.java)) }
                    }
                }
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = Space.xl)) {
                when (val a = answer) {
                    Answer.Typing -> {
                        item { EmptyNote(stringResource(R.string.find_typing)) }
                        val recent = HomeActivity.recentSearches(context)
                        if (recent.isNotEmpty()) {
                            item { SectionLabel(stringResource(R.string.find_recent)) }
                            items(recent) { entry -> RecentRow(entry, layout) { query = entry.substringBefore('\t') } }
                        }
                    }
                    Answer.Busy -> item { EmptyNote("…") }
                    is Answer.None -> notFound(a, request, query, context, layout) { query = it }
                    is Answer.Found -> when {
                        model == null -> {
                            item { SectionLabel(context.resources.getQuantityString(R.plurals.models_found, a.models.size, a.models.size)) }
                            items(a.models, key = { it.key }) { m ->
                                ListRow(m.model, listOfNotNull(m.color, m.sizeRange.ifEmpty { null }).joinToString(" · "), onClick = { modelKey = m.key; keyboard?.hide() }) {
                                    Plate(plateOf(layout, m.places.first().code))
                                }
                            }
                        }
                        place == null -> {
                            item {
                                Column(Modifier.padding(horizontal = Space.l, vertical = Space.s)) { BoxLabel(model.model, model.color, sizeFilter ?: model.sizeRange.ifEmpty { null }) }
                            }
                            if (model.sizes.size > 1) item { SizeRow(model.sizes, sizeFilter) { sizeFilter = it } }
                            if (places.isEmpty()) item { EmptyNote(stringResource(R.string.size_none, sizeFilter.orEmpty())) }
                            else {
                                item {
                                    SectionLabel(
                                        if (sizeFilter == null) stringResource(R.string.places_count, places.size)
                                        else stringResource(R.string.places_for_size, sizeFilter.orEmpty(), places.size),
                                    )
                                }
                                items(places, key = { it.code.text }) { p -> PlaceRow(p, layout, first = p === places.first()) { chosen = p.code; keyboard?.hide() } }
                            }
                        }
                        else -> {
                            if (request == null && model.sizes.size > 1) item { SizeRow(model.sizes, sizeFilter) { sizeFilter = it; chosen = null } }
                            item(key = "place") { PlaceView(model, place, sizeFilter ?: request?.size, layout) }
                            val others = places.filter { it !== place }
                            if (others.isNotEmpty()) {
                                item { SectionLabel(stringResource(R.string.answer_other_places, others.size)) }
                                items(others, key = { it.code.text }) { p -> PlaceRow(p, layout, first = false) { chosen = p.code } }
                            }
                        }
                    }
                }
            }
            // What to do here, in thumb reach.
            when {
                request != null && open -> Foot {
                    if (Requests.verifies(context)) {
                        SweepButton(stringResource(R.string.verify_scan), { context.startActivity(MainActivity.verifyIntent(context, request.id)) }, Modifier.fillMaxWidth().testTag("btn_verify"), icon = R.drawable.ic_scan)
                    } else {
                        SweepButton(stringResource(R.string.req_sent), { markSent(context, request.id); onBack() }, Modifier.fillMaxWidth().testTag("btn_sent"))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                        SweepButton(stringResource(R.string.req_missing), { missing = true }, Modifier.weight(1f).testTag("btn_missing"), ButtonKind.OUTLINED)
                        if (place != null) SweepButton(stringResource(R.string.find_on_map), { openOnPlan(context, place) }, Modifier.weight(1f).testTag("btn_map"), ButtonKind.OUTLINED)
                    }
                }
                place != null && model != null -> Foot {
                    SweepButton(
                        stringResource(R.string.find_in_camera),
                        { findInCamera(context, place.items.map { it.barcode }, listOfNotNull(model.model, model.color).joinToString(" · ")) },
                        Modifier.fillMaxWidth().testTag("btn_camera"), icon = R.drawable.ic_scan,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                        SweepButton(stringResource(R.string.not_there), {
                            RowFlags.flag(context, place.code, model.model)
                            Toast.makeText(context, context.getString(R.string.not_there_done, layout.short(place.code)), Toast.LENGTH_LONG).show()
                        }, Modifier.weight(1f), ButtonKind.OUTLINED)
                        SweepButton(stringResource(R.string.find_on_map), { openOnPlan(context, place) }, Modifier.weight(1f).testTag("btn_map"), ButtonKind.OUTLINED)
                    }
                }
                answer is Answer.None -> Foot {
                    SweepButton(stringResource(R.string.find_sweep_rows), { context.startActivity(Intent(context, RowListActivity::class.java)) }, Modifier.fillMaxWidth())
                }
                else -> Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars))
            }
        }
    }
}

/** "Hepsi 36 37 38 …": one line that scrolls sideways, as many sizes as there are. */
@Composable
private fun SizeRow(sizes: List<String>, selected: String?, onPick: (String?) -> Unit) {
    LazyRow(
        Modifier.padding(vertical = Space.s).testTag("sizes"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(horizontal = Space.l),
    ) {
        item { SizeCell(stringResource(R.string.size_all), selected == null) { onPick(null) } }
        items(sizes) { s -> SizeCell(s, s == selected) { onPick(s) } }
    }
}

@Composable
private fun PlaceRow(p: Place, layout: SiteLayout, first: Boolean, onClick: () -> Unit) {
    val context = LocalContext.current
    val old = System.currentTimeMillis() - p.seen >= LocationActivity.FRESH_MS
    val where = if (layout.wholeRow(p.code)) zoneText(context, p.along) else layout.rowName(p.code.row)
    ListRow(
        title = layout.depot(p.code.depot)?.name ?: p.code.depot,
        sub = listOfNotNull(where, if (old) stringResource(R.string.rows_old) else null).joinToString(" · "),
        left = agoShort(context, p.seen),
        tone = if (first) RowTone.FIRST else if (old) RowTone.OLD else RowTone.PLAIN,
        code = false,
        onClick = onClick,
    ) { Plate(plateOf(layout, p.code)) }
}

/** One place: the label, the plate, where it is in words, and the photo or the row from the front. */
@Composable
private fun PlaceView(model: Model, p: Place, size: String?, layout: SiteLayout) {
    val context = LocalContext.current
    val app = context.applicationContext as SweepScanApp
    val row = layout.rowOf(p.code)
    val whole = layout.wholeRow(p.code)
    val levels = row?.levels ?: 1
    val level = p.level?.takeIf { levels > 1 }
    // Kept for this place and these boxes only: another model in the same row has its own photo.
    val photoKey = p.code to p.items.map { it.barcode }
    val shot = remember(photoKey) { mutableStateOf<Pair<Bitmap, Long>?>(null) }
    var bigPhoto by remember(photoKey) { mutableStateOf(false) }
    LaunchedEffect(photoKey) {
        val latest = app.shelf.latest(photoKey.second, p.code) ?: return@LaunchedEffect
        app.shelf.decode(latest) { b -> if (b != null) shot.value = b to latest.time }
    }
    val sizes = p.items.mapNotNull { it.size }.distinct().sortedBy { it.toFloatOrNull() ?: 999f }

    Column(Modifier.fillMaxWidth().padding(horizontal = Space.l, vertical = Space.s).testTag("answer"), verticalArrangement = Arrangement.spacedBy(Space.m)) {
        BoxLabel(model.model, model.color, size ?: sizeRange(sizes).ifEmpty { null })
        Plate(plateOf(layout, p.code, level), Modifier.testTag("answer_place"), big = true, target = true)
        val depot = layout.depot(p.code.depot)?.name ?: p.code.depot
        val shelf = level?.let { stringResource(R.string.answer_level, it) }
        val rest = listOfNotNull(
            if (whole) zoneText(context, p.along) else stringResource(R.string.say_column, p.code.column),
            p.nth.takeIf { it > 0 }?.let { stringResource(R.string.pos_nth_model, it) },
        )
        Text(
            buildAnnotatedString {
                append(listOf(depot, layout.rowName(p.code.row)).joinToString(", "))
                if (shelf != null) { append(", "); withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(shelf) } }
                if (rest.isNotEmpty()) append(", " + rest.joinToString(", "))
            },
            style = MaterialTheme.typography.bodyLarge, color = Palette.Ink,
        )
        val photo = shot.value
        if (photo != null) {
            Image(
                photo.first.asImageBitmap(), stringResource(R.string.answer_photo_desc),
                Modifier.fillMaxWidth().height(190.dp).clip(MaterialTheme.shapes.small).clickable { bigPhoto = true }.testTag("answer_photo"),
                contentScale = ContentScale.Crop,
            )
            Say(stringResource(R.string.answer_photo_seen, ago(context, photo.second)))
        } else if (row != null) {
            val (from, to) = if (whole) (p.along - 0.13f).coerceIn(0f, 0.74f) to (p.along + 0.13f).coerceIn(0.26f, 1f)
            else (p.code.column - 1f) / row.columns to p.code.column.toFloat() / row.columns
            Elevation(
                levels, level, from, to,
                if (whole) stringResource(R.string.find_left_end) else "1",
                if (whole) stringResource(R.string.find_right_end) else row.columns.toString(),
                stringResource(R.string.elevation_desc),
            )
        }
        val seen = stringResource(R.string.seen_ago, ago(context, p.seen))
        EmptyNote(
            if (sizes.isEmpty()) seen else stringResource(R.string.sizes_seen, sizes.joinToString(" ")) + " · " + seen,
            inset = false,
        )
    }
    val b = shot.value
    if (bigPhoto && b != null) Dialog(onDismissRequest = { bigPhoto = false }) {
        Surface(color = Palette.Bg, shape = MaterialTheme.shapes.small) {
            Column(Modifier.padding(Space.m)) {
                Image(b.first.asImageBitmap(), stringResource(R.string.find_photo_open), Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
                Text(stringResource(R.string.answer_photo_seen, ago(context, b.second)), Modifier.padding(top = Space.s), style = MaterialTheme.typography.bodyMedium, color = Palette.Mut)
            }
        }
    }
}

/** "Not there": other places of the model first, then why, then the answer. */
@Composable
private fun androidx.compose.foundation.layout.ColumnScope.MissingScreen(
    r: Requests.Request, model: Model?, places: List<Place>, layout: SiteLayout, onBack: () -> Unit, onPlace: (LocationCode) -> Unit,
) {
    val context = LocalContext.current
    var reason by remember { mutableStateOf<Requests.Reason?>(null) }
    val others = (places.drop(1) + model?.places.orEmpty()).distinctBy { it.code }.filter { it.code != places.firstOrNull()?.code }.take(3)
    TopLine(listOfNotNull(r.model ?: r.digits, r.size).joinToString(" · "), onBack, note = stringResource(R.string.req_missing))
    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
        if (others.isNotEmpty()) {
            item { SectionLabel(stringResource(R.string.missing_look_first)) }
            items(others, key = { it.code.text }) { p ->
                val sizes = p.items.mapNotNull { it.size }.distinct().sortedBy { it.toFloatOrNull() ?: 999f }
                ListRow(layout.depot(p.code.depot)?.name ?: p.code.depot, stringResource(R.string.sizes_seen, sizes.joinToString(" ")).takeIf { sizes.isNotEmpty() }, left = agoShort(context, p.seen), code = false, onClick = { onPlace(p.code) }) {
                    Plate(plateOf(layout, p.code))
                }
            }
        }
        item { SectionLabel(stringResource(R.string.missing_why)) }
        val options = listOf(
            Requests.Reason.NOT_ON_SHELF to context.getString(R.string.missing_not_on_shelf),
            Requests.Reason.OTHER_SIZES to (r.size?.let { context.getString(R.string.missing_other_sizes, it) } ?: context.getString(R.string.missing_other_sizes_any)),
            Requests.Reason.NOT_FOUND to context.getString(R.string.missing_not_found),
        )
        items(options) { (key, text) ->
            OptionRow(text, reason == key, Modifier.padding(horizontal = Space.l, vertical = Space.xs).testTag("why_${key.name.lowercase()}")) { reason = key }
        }
    }
    Foot {
        SweepButton(
            stringResource(R.string.missing_tell, r.sender.ifBlank { stringResource(R.string.req_one) }),
            {
                Requests.finishSoon(context, r.id, Requests.Status.MISSING, reason)
                NavTargets.go(context, NavTab.JOBS)
                (context as? Activity)?.finish()
            },
            Modifier.fillMaxWidth().testTag("btn_tell_missing"), enabled = reason != null,
        )
    }
}

/** A recent search: what was typed, where it was ("B-3"). */
@Composable
fun RecentRow(entry: String, layout: SiteLayout, onClick: () -> Unit) {
    val (q, place) = entry.split('\t').let { it[0] to it.getOrNull(1) }
    val code = place?.let { LocationCode.parseText(it) }?.takeIf { layout.contains(it) }
    ListRow(q, null, onClick = onClick) { if (code != null) Plate(plateOf(layout, code)) }
}

private fun LazyListScope.notFound(a: Answer.None, request: Requests.Request?, query: String, context: Context, layout: SiteLayout, onPick: (String) -> Unit) {
    item {
        Column(Modifier.fillMaxWidth().padding(horizontal = Space.l, vertical = Space.s).testTag("not_found"), verticalArrangement = Arrangement.spacedBy(Space.m)) {
            if (request != null) BoxLabel(request.model ?: query, request.color, request.size)
            Text(context.getString(R.string.not_found_title, request?.model ?: query.trim()), style = MaterialTheme.typography.titleMedium, color = Palette.Ink)
            Say(if (a.stale > 0) context.getString(R.string.not_found_stale, a.stale) else context.getString(R.string.loc_not_found))
            if (a.unmapped > 0) EmptyNote(context.getString(R.string.loc_unmapped, a.unmapped), inset = false)
        }
    }
    if (a.similar.isNotEmpty() && request == null) {
        item { SectionLabel(context.getString(R.string.similar_codes)) }
        items(a.similar) { m -> ListRow(m, null, onClick = { onPick(m) }) }
    }
}

// ---- Search -------------------------------------------------------------------------------------

/** The plate of a place. */
fun plateOf(layout: SiteLayout, code: LocationCode, level: Int? = null): PlateText =
    PlateText(code.depot, code.row, if (layout.wholeRow(code)) null else code.column.toString(), level?.toString())

private fun zoneText(c: Context, along: Float): String = c.getString(
    when (RowPosition.zone(along)) {
        RowPosition.Zone.LEFT -> R.string.pos_left
        RowPosition.Zone.MIDDLE -> R.string.pos_middle
        RowPosition.Zone.RIGHT -> R.string.pos_right
    },
)

private fun search(c: Context, text: String, done: (Answer) -> Unit) {
    val app = c.applicationContext as SweepScanApp
    val store = app.locations
    val digits = text.filter { it.isDigit() }
    store.query({ dao ->
        // A box's barcode: its whole model (every size), with that size chosen.
        val model = if (digits.length == 8 || digits.length == 13) dao.model(digits) else null
        val rows = when {
            model != null -> dao.findByModel(model.modelDigits)
            digits.length == 8 || digits.length == 13 -> dao.findByBarcode(digits).ifEmpty { dao.findByModel(digits) }
            else -> dao.findByModel(digits)
        }
        if (rows.isEmpty()) {
            val swept = dao.scans().associate { LocationCode(it.depot, it.row, it.col) to it.scannedAt }
            val now = System.currentTimeMillis()
            val stale = RowListActivity.codes(store.layout).count { code -> swept[code].let { it == null || now - it >= LocationActivity.FRESH_MS } }
            Answer.None(if (digits.length >= 6) dao.similarModels(digits.take(4)) else emptyList(), dao.unmappedCount(), stale)
        } else {
            val contents = rows.map { it.code }.distinct().associateWith { code -> dao.column(code.depot, code.row, code.column) }
            build(c, store.layout, rows, contents, model?.size)
        }
    }) { answer ->
        // Half-typed codes are not worth remembering.
        if (answer is Answer.Found && digits.length >= 6) {
            HomeActivity.addRecent(c, text, answer.models.singleOrNull()?.places?.firstOrNull()?.let { store.layout.short(it.code) })
        }
        done(answer)
    }
}

private fun build(c: Context, layout: SiteLayout, rows: List<SightingWithModel>, contents: Map<LocationCode, List<SightingWithModel>>, size: String?): Answer.Found {
    val app = c.applicationContext as SweepScanApp
    fun key(s: SightingWithModel) = s.model?.let { m -> listOfNotNull(m, s.color).joinToString(" · ") } ?: s.barcode
    val models = rows.groupBy { key(it) }.map { (name, all) ->
        val places = all.groupBy { it.code }.map { (code, items) ->
            val along = RowPosition.fraction(items.minOf { it.firstOrder }, items.maxOf { maxOf(it.lastOrder, it.firstOrder) }, items.first().total ?: 0)
            val ordinals = RowPosition.modelOrdinals(contents[code].orEmpty().map { Triple(it.barcode, key(it), it.firstOrder) })
            val route = layout.rowOf(code)?.let { r -> if (layout.wholeRow(code)) RouteFinder.route(layout, r.pointAlong(along)) else RouteFinder.route(layout, code) }
            Place(
                code, items, route?.length ?: Float.MAX_VALUE, along, items.mapNotNull { ordinals[it.barcode] }.minOrNull() ?: 0,
                app.shelf.level(items.map { it.barcode }, code), items.maxOf { it.seenAt },
            )
        }.sortedBy { it.distance }
        val sizes = all.mapNotNull { it.size }.distinct().sortedBy { it.toFloatOrNull() ?: 999f }
        Model(name, all.first().model ?: all.first().barcode, all.first().color, sizes, places)
    }
    return Answer.Found(models, size?.takeIf { s -> rows.any { it.size == s } })
}

// ---- Actions ------------------------------------------------------------------------------------

/** The model's own search on the plan, this place chosen: route and pick list. */
private fun openOnPlan(c: Context, p: Place) {
    val first = p.items.first()
    c.startActivity(
        Intent(c, LocationActivity::class.java)
            .putExtra(LocationActivity.EXTRA_QUERY, first.model ?: first.barcode)
            .putExtra(LocationActivity.EXTRA_PLACE, p.code.text),
    )
}

private fun findInCamera(c: Context, barcodes: List<String>, label: String) {
    if (barcodes.isEmpty()) return
    c.startActivity(
        MainActivity.intent(c, MainActivity.Task.FIND)
            .putStringArrayListExtra(MainActivity.EXTRA_FIND_BARCODES, ArrayList(barcodes.distinct()))
            .putExtra(MainActivity.EXTRA_FIND_LABEL, label),
    )
}

/** Sent, with the seconds to take it back; the job list comes up with the next one. */
fun markSent(c: Context, id: Long) {
    Requests.finishSoon(c, id, Requests.Status.SENT)
    NavTargets.go(c, NavTab.JOBS)
}

/** "Bakıyorum": told to the asker at once. */
private fun tellLooking(c: Context, r: Requests.Request) {
    val replied = Requests.setStatus(c, r.id, Requests.Status.LOOKING)
    if (!replied && Requests.replies(c)) {
        Requests.copyReply(c, Requests.replyText(c, r, Requests.Status.LOOKING))
        Toast.makeText(c, R.string.reply_copied, Toast.LENGTH_LONG).show()
    }
}

private val tr = Locale.forLanguageTag("tr")
private const val DAY_MS = 24L * 3600 * 1000

private fun daysSince(ms: Long): Long {
    val start = java.util.Calendar.getInstance().apply {
        set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
    }.timeInMillis
    return if (ms >= start) -1 else (start - ms) / DAY_MS
}

/** "bugün 14:20", "dün", "3 gün önce". */
fun ago(c: Context, ms: Long): String {
    val days = daysSince(ms)
    return when {
        days < 0 -> c.getString(R.string.ago_today, SimpleDateFormat("HH:mm", tr).format(Date(ms)))
        days == 0L -> c.getString(R.string.ago_yesterday)
        days < 14 -> c.getString(R.string.ago_days, days + 1)
        else -> SimpleDateFormat("d MMM", tr).format(Date(ms))
    }
}

/** "14:20", "dün", "3 gün": the left column of a list. */
private fun agoShort(c: Context, ms: Long): String {
    val days = daysSince(ms)
    return when {
        days < 0 -> SimpleDateFormat("HH:mm", tr).format(Date(ms))
        days == 0L -> c.getString(R.string.ago_yesterday)
        days < 14 -> c.getString(R.string.days_short, days + 1)
        else -> SimpleDateFormat("d MMM", tr).format(Date(ms))
    }
}

/** "4 dk" since the request. */
fun age(c: Context, time: Long): String {
    val min = ((System.currentTimeMillis() - time) / 60000).toInt().coerceAtLeast(0)
    return if (min < 60) c.getString(R.string.req_age_min, min) else c.getString(R.string.req_age_hour, min / 60)
}
