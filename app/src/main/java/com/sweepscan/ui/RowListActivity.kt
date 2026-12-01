package com.sweepscan.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.sweepscan.R
import com.sweepscan.SweepScanApp
import com.sweepscan.location.ColumnScan
import com.sweepscan.location.LocationCode
import com.sweepscan.location.RowFlags
import com.sweepscan.location.SiteLayout
import com.sweepscan.request.Requests
import com.sweepscan.ui.theme.EmptyNote
import com.sweepscan.ui.theme.FlatBar
import com.sweepscan.ui.theme.IconAction
import com.sweepscan.ui.theme.ListRow
import com.sweepscan.ui.theme.NavTab
import com.sweepscan.ui.theme.Plate
import com.sweepscan.ui.theme.RowTone
import com.sweepscan.ui.theme.SectionLabel
import com.sweepscan.ui.theme.Space
import com.sweepscan.ui.theme.SweepScreen
import com.sweepscan.ui.theme.SweepTheme
import com.sweepscan.ui.theme.WarnBand

/**
 * "Raflar": which row to sweep. Every row of every depot with its plate and how fresh its last
 * sweep is, in words (red only for what needs a look: old, never swept, found wrong), the suggested
 * next one on top. Tapping a row opens the camera on it (or, when the camera asked, returns the row
 * to it). The map and the labels to print are a tap away.
 */
class RowListActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val suggest = intent.getStringExtra(EXTRA_SUGGEST)
        val forResult = intent.getBooleanExtra(EXTRA_FOR_RESULT, false)
        setContent {
            SweepTheme {
                RowsScreen(suggest, onBack = if (forResult) ::finish else null) { layout, code ->
                    if (forResult) {
                        setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_CHOSEN, layout.short(code)))
                        finish()
                    } else {
                        startActivity(MainActivity.intent(this, MainActivity.Task.MAP).putExtra(MainActivity.EXTRA_ROW, layout.short(code)))
                    }
                }
            }
        }
    }

    companion object {
        const val EXTRA_FOR_RESULT = "for_result"
        const val EXTRA_SUGGEST = "suggest"
        const val EXTRA_CHOSEN = "chosen"

        fun codes(layout: SiteLayout): List<LocationCode> =
            layout.depots.flatMap { d -> d.rows.flatMap { r -> (1..r.columns).map { LocationCode(d.code, r.name.uppercase(), it) } } }

        /** The row after [code] in the layout's order (the usual next step of a walk), or null. */
        fun nextAfter(layout: SiteLayout, code: LocationCode): LocationCode? {
            val all = codes(layout)
            val i = all.indexOf(code)
            return if (i < 0) null else all.getOrNull(i + 1)
        }
    }
}

private data class RowsState(
    val layout: SiteLayout,
    val last: Map<LocationCode, ColumnScan>,
    val flags: Map<LocationCode, Long>,
    val suggested: LocationCode?,
    val demo: Boolean,
)

@Composable
private fun RowsScreen(suggest: String?, onBack: (() -> Unit)?, onChoose: (SiteLayout, LocationCode) -> Unit) {
    val context = LocalContext.current
    var state by remember { mutableStateOf<RowsState?>(null) }
    LifecycleResumeEffect(Unit) {
        val store = (context.applicationContext as SweepScanApp).locations
        val layout = store.layout
        store.query({ it.scans() }) { scans ->
            val last = scans.associateBy { LocationCode(it.depot, it.row, it.col) }
            val all = RowListActivity.codes(layout)
            val flags = RowFlags.flagged(context, last.mapValues { it.value.scannedAt })
            val suggested = suggest?.let { LocationCode.parseText(it) }?.takeIf { layout.contains(it) }
                ?: flags.keys.firstOrNull { layout.contains(it) }
                ?: all.firstOrNull { it !in last }
                ?: all.minByOrNull { last[it]?.scannedAt ?: 0L }
            state = RowsState(layout, last, flags, suggested, store.demo && !com.sweepscan.request.Presentation.isOn(context))
        }
        onPauseOrDispose { }
    }
    val s = state
    val all = s?.let { RowListActivity.codes(it.layout) }.orEmpty()
    val now = System.currentTimeMillis()
    val fresh = all.count { c -> s?.last?.get(c)?.let { now - it.scannedAt < LocationActivity.FRESH_MS } == true }

    SweepScreen(
        title = stringResource(if (onBack == null) R.string.tab_racks else R.string.home_rows),
        note = if (s == null) null else stringResource(R.string.rows_fresh, fresh, all.size),
        onBack = onBack,
        tab = if (onBack == null) NavTab.RACKS else null,
        waiting = if (onBack == null) Requests.recent(context).count { it.status.open && it.id != Requests.pending.value?.id } else 0,
        actions = {
            if (onBack == null) {
                IconAction(R.drawable.ic_route, stringResource(R.string.home_map)) { context.startActivity(Intent(context, LocationActivity::class.java)) }
                IconAction(R.drawable.ic_print, stringResource(R.string.loc_labels)) {
                    context.startActivity(Intent(context, LocationActivity::class.java).putExtra(LocationActivity.EXTRA_ACTION, LocationActivity.ACTION_LABELS))
                }
            }
        },
    ) {
        if (s == null) {
            // The rows come from the database: a short wait, shown as one, never as an empty screen.
            item { EmptyNote("…") }
            return@SweepScreen
        }
        if (s.demo) item { WarnBand(stringResource(R.string.demo_banner)) }
        item { FlatBar(fresh / all.size.coerceAtLeast(1).toFloat(), Modifier.padding(horizontal = Space.l, vertical = Space.s)) }
        s.suggested?.let { code ->
            item { SectionLabel(stringResource(R.string.rows_suggested)) }
            item { RowItem(s, code, first = true) { onChoose(s.layout, code) } }
        }
        for (d in s.layout.depots) {
            item(key = "depot-${d.code}") { SectionLabel(d.name) }
            items(all.filter { it.depot == d.code }, key = { it.text }) { code -> RowItem(s, code, first = false) { onChoose(s.layout, code) } }
        }
        item { EmptyNote(stringResource(R.string.rows_help), Modifier.padding(top = Space.m)) }
    }
}

@Composable
private fun RowItem(s: RowsState, code: LocationCode, first: Boolean, onClick: () -> Unit) {
    val context = LocalContext.current
    val scan = s.last[code]
    val old = scan != null && System.currentTimeMillis() - scan.scannedAt >= LocationActivity.FRESH_MS
    val flagged = code in s.flags
    val label = when {
        flagged -> stringResource(R.string.rows_check)
        scan == null -> stringResource(R.string.ov_never)
        old -> ago(context, scan.scannedAt) + " · " + stringResource(R.string.rows_old)
        else -> ago(context, scan.scannedAt)
    }
    val describe = s.layout.describe(code)
    ListRow(
        title = if (first) describe else describe.substringAfter(" · "),
        sub = label,
        modifier = Modifier.semantics { contentDescription = "$describe, $label" },
        tone = if (first) RowTone.FIRST else if (flagged || old || scan == null) RowTone.LATE else RowTone.PLAIN,
        code = false,
        onClick = onClick,
    ) { Plate(plateOf(s.layout, code)) }
}
