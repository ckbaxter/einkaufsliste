package de.ckbaxter.einkaufsliste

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
}
