package de.ckbaxter.einkaufsliste

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import de.ckbaxter.einkaufsliste.ui.AppRoot
import de.ckbaxter.einkaufsliste.ui.AppTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as EinkaufApp).container
        if (savedInstanceState == null) handle(intent)
        setContent {
            val dark = when (container.prefs.theme) {
                "hell" -> false
                "dunkel" -> true
                else -> isSystemInDarkTheme()
            }
            LaunchedEffect(dark) {
                val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            AppTheme(dark) { AppRoot(container) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    /** Aus der Übersicht der zuletzt genutzten Apps kommt der alte Auftrag noch einmal, er ist aber schon erledigt. */
    private fun handle(intent: Intent) {
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val container = (application as EinkaufApp).container
        if (intent.action == Intent.ACTION_SEND) {
            intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.let { container.shared = SharedText(it.toString()) }
        } else {
            intent.getStringExtra(EXTRA_STORE)?.let {
                container.startTyping = intent.getBooleanExtra(EXTRA_TYPE, true)
                container.startStore = it
            }
        }
    }

    companion object {
        const val EXTRA_STORE = "store"

        /** false: nur die Liste öffnen, ohne Tastatur. */
        const val EXTRA_TYPE = "type"
    }
}
