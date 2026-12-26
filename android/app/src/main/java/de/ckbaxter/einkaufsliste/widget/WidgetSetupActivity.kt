package de.ckbaxter.einkaufsliste.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.ckbaxter.einkaufsliste.Container
import de.ckbaxter.einkaufsliste.EinkaufApp
import de.ckbaxter.einkaufsliste.MainActivity
import de.ckbaxter.einkaufsliste.domain.storeList
import de.ckbaxter.einkaufsliste.ui.AppTheme
import de.ckbaxter.einkaufsliste.ui.LocalContainer
import de.ckbaxter.einkaufsliste.ui.StoreTile

/** Fragt beim Ablegen des Widgets nach dem Laden, und später noch einmal, wenn man ihn ändern möchte. */
class WidgetSetupActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as EinkaufApp).container
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        // Gilt, solange nichts gewählt ist: Der Startbildschirm legt das Widget dann nicht ab
        setResult(Activity.RESULT_CANCELED, result)
        // Der Startbildschirm muss die Seite öffnen können, andere Apps könnten es also auch
        if (!container.widgets.owns(id)) return finish()

        enableEdgeToEdge()
        setContent {
            val dark = when (container.prefs.theme) {
                "hell" -> false
                "dunkel" -> true
                else -> isSystemInDarkTheme()
            }
            AppTheme(dark) {
                CompositionLocalProvider(LocalContainer provides container) {
                    StoreChoice(container, container.widgets.storeOf(id), onClose = ::finish, onOpenApp = {
                        startActivity(Intent(this, MainActivity::class.java))
                        finish()
                    }) { storeId ->
                        container.widgets.assign(id, storeId)
                        container.widgets.launch { render() }
                        setResult(Activity.RESULT_OK, result)
                        finish()
                    }
                }
            }
        }
    }
}

@Composable
private fun StoreChoice(c: Container, current: String?, onClose: () -> Unit, onOpenApp: () -> Unit, onChoose: (String) -> Unit) {
    val view by c.repo.view.collectAsState()
    val stores = if (c.paired) view.data.storeList() else emptyList()
    var picked by rememberSaveable { mutableStateOf(current) }
    val chosen = stores.firstOrNull { it.id == picked } ?: stores.firstOrNull()
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)), contentAlignment = Alignment.BottomCenter) {
        Box(Modifier.fillMaxSize().clickable(interactionSource = null, indication = null, onClick = onClose).clearAndSetSemantics {})
        Surface(shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(Modifier.fillMaxWidth().safeDrawingPadding().padding(horizontal = 24.dp, vertical = 20.dp)) {
                Text(
                    if (stores.isEmpty()) "Noch keine Läden" else "Welcher Laden?", Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                )
                if (stores.isEmpty()) Text("Öffne zuerst die App und lege dort einen Laden an.", Modifier.padding(top = 8.dp))
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                    stores.forEach { store ->
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                                .selectable(store.id == chosen?.id, role = Role.RadioButton) { picked = store.id },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            RadioButton(store.id == chosen?.id, null)
                            Box(Modifier.clearAndSetSemantics {}) { StoreTile(store, 36) }
                            Text(store.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (chosen == null) {
                    Button(onOpenApp, Modifier.fillMaxWidth().height(48.dp)) { Text("App öffnen") }
                } else {
                    Button({ onChoose(chosen.id) }, Modifier.fillMaxWidth().height(48.dp)) {
                        Text(if (current == null) "Widget hinzufügen" else "Übernehmen")
                    }
                }
            }
        }
    }
}
