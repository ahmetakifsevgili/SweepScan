package com.sweepscan.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.sweepscan.R
import com.sweepscan.SweepScanApp
import com.sweepscan.server.ShopClient
import com.sweepscan.ui.theme.ButtonKind
import com.sweepscan.ui.theme.Foot
import com.sweepscan.ui.theme.OptionRow
import com.sweepscan.ui.theme.Palette
import com.sweepscan.ui.theme.Say
import com.sweepscan.ui.theme.Space
import com.sweepscan.ui.theme.SweepButton
import com.sweepscan.ui.theme.SweepTheme
import com.sweepscan.ui.theme.TopLine

/**
 * First start: one question, where this phone is used. With [EXTRA_HOWTO] (Ayarlar → Nasıl
 * kullanılır): the three jobs, a few lines each.
 */
class OnboardingActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val howTo = intent.getBooleanExtra(EXTRA_HOWTO, false)
        setContent {
            SweepTheme {
                Surface(Modifier.fillMaxSize(), color = Palette.Bg, contentColor = Palette.Ink) {
                    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
                        if (howTo) HowTo() else Where()
                    }
                }
            }
        }
    }

    @Composable
    private fun androidx.compose.foundation.layout.ColumnScope.Where() {
        var shop by rememberSaveable { mutableStateOf(false) }
        BackHandler { done(shop = false) }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Space.l), verticalArrangement = Arrangement.spacedBy(Space.m)) {
            Spacer(Modifier.height(40.dp))
            Text(stringResource(R.string.setup_where), style = MaterialTheme.typography.headlineSmall)
            OptionRow(stringResource(R.string.setup_depot), !shop, Modifier.testTag("setup_depot"), stringResource(R.string.setup_depot_sub)) { shop = false }
            OptionRow(stringResource(R.string.setup_shop), shop, Modifier.testTag("setup_shop"), stringResource(R.string.setup_shop_sub)) { shop = true }
            Say(stringResource(R.string.setup_later))
        }
        Foot {
            SweepButton(stringResource(R.string.setup_go), { done(shop) }, Modifier.fillMaxWidth().testTag("setup_go"))
            if (!shop) SweepButton(stringResource(R.string.ob_demo), { (application as SweepScanApp).setDemoMode(true) { done(shop = false) } }, Modifier.fillMaxWidth(), ButtonKind.TEXT)
        }
    }

    @Composable
    private fun androidx.compose.foundation.layout.ColumnScope.HowTo() {
        TopLine(stringResource(R.string.set_howto), ::finish)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Space.l), verticalArrangement = Arrangement.spacedBy(Space.s)) {
            for ((title, body) in listOf(R.string.howto_jobs to R.string.howto_jobs_body, R.string.howto_racks to R.string.howto_racks_body, R.string.howto_ship to R.string.howto_ship_body)) {
                Text(stringResource(title), Modifier.padding(top = Space.m), style = MaterialTheme.typography.titleMedium)
                Say(stringResource(body))
            }
            Spacer(Modifier.height(Space.xl))
        }
    }

    private fun done(shop: Boolean) {
        HomeActivity.setOnboarded(this)
        if (shop) {
            ShopClient.setShopPhone(this, true)
            startActivity(Intent(this, ShopActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        finish()
    }

    companion object {
        const val EXTRA_HOWTO = "howto"
    }
}
