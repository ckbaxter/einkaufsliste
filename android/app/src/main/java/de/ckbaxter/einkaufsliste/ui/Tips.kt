package de.ckbaxter.einkaufsliste.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import de.ckbaxter.einkaufsliste.R
import de.ckbaxter.einkaufsliste.Variant

/** Hervorgehobener Kasten für einen Hinweis, der nur einmal kommt. */
@Composable
fun TipBox(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Surface(
    modifier.fillMaxWidth(),
    shape = MaterialTheme.shapes.large,
    color = MaterialTheme.colorScheme.primaryContainer,
    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        content()
    }
}

/** Steht einmal je Handy über der Liste, sobald Artikel darauf sind: die Gesten, die man ihr nicht ansieht. */
@Composable
fun GestureTip(onMore: () -> Unit, onDone: () -> Unit) = TipBox("Gut zu wissen", Modifier.padding(bottom = 4.dp)) {
    GestureRow(painterResource(R.drawable.ic_clock), "Lange drücken", "bearbeiten")
    GestureRow(rememberVectorPainter(Icons.AutoMirrored.Filled.ArrowBack), "Nach links wischen", "heute nicht bekommen")
    Text("Später findest du alles über ⋮ → Tipps.", style = MaterialTheme.typography.bodySmall)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        val colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onPrimaryContainer)
        val padding = PaddingValues(0.dp) // bündig mit dem Text darüber
        TextButton(onMore, colors = colors, contentPadding = padding) { Text("Weitere Tipps") }
        TextButton(onDone, colors = colors, contentPadding = padding) { Text("Verstanden") }
    }
}

@Composable
private fun GestureRow(icon: Painter, gesture: String, effect: String) = Row(
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Icon(icon, null, Modifier.size(20.dp))
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append("$gesture:") }
            append(" $effect")
        },
        style = MaterialTheme.typography.bodyMedium,
    )
}

/** Erklärt beim ersten Wischen eines offenen Artikels, was „Morgen wieder zeigen“ bewirkt. */
@Composable
fun MissedTip() = TipBox("Was passiert bei „Morgen wieder zeigen“?") {
    listOfNotNull(
        "Heute steht der Artikel grau unten, der Pfeil holt ihn zurück.",
        "Morgen steht er wieder an seinem Platz.",
        if (Variant.SOLO) null else "Das gilt auf allen Handys.",
        "Ohne Auswahl unten ändert sich nichts.",
    ).forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
}

/** Alles, was man der App nicht ansieht, jederzeit über das Menü der Liste. */
@Composable
fun TipsScreen(app: AppScope) = Screen(app, "Tipps") {
    ScrollBody {
        Heading("In der App")
        TipRow(rememberVectorPainter(Icons.Filled.CheckCircle), "Antippen", "Artikel abhaken")
        TipRow(painterResource(R.drawable.ic_clock), "Lange drücken", "Menge, Notiz, Angebot, Laden und Kategorie ändern")
        TipRow(
            rememberVectorPainter(Icons.AutoMirrored.Filled.ArrowBack), "Offenen Artikel nach links wischen",
            "Morgen wieder zeigen oder in einen anderen Laden verschieben",
        )
        TipRow(
            rememberVectorPainter(Icons.Filled.Delete), "Abgehakten nach links wischen",
            "Aus „Zuletzt abgehakt“ entfernen, ohne „Rückgängig“",
        )
        TipRow(rememberVectorPainter(Icons.Filled.Edit), "Angebotspreis gleich mit angeben", "Beim Eintippen, z. B. „Butter 1,49“")

        Heading("Außerhalb der App")
        TipRow(rememberVectorPainter(Icons.Filled.Home), "App-Symbol lange drücken", "Direkt zu einem der letzten drei Läden")
        TipRow(rememberVectorPainter(Icons.Filled.Share), "Text an die App teilen", "Aus anderen Apps, je Zeile ein Artikel")
        TipRow(
            rememberVectorPainter(Icons.Filled.Add), "Widget auf dem Startbildschirm",
            "In den Einstellungen hinzufügen, abhaken ohne die App zu öffnen",
        )
    }
}

@Composable
private fun TipRow(icon: Painter, title: String, detail: String) = Panel {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(icon, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
