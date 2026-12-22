package de.ckbaxter.einkaufsliste.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import de.ckbaxter.einkaufsliste.domain.*

private enum class SearchMode(val label: String) { ALL("Alle"), NAMES("Artikel"), NOTES("Notizen") }

/** Suche über alle Läden, in Artikelnamen und Notizen. Läuft auf dem lokalen Stand, also auch offline. */
@Composable
fun SearchScreen(app: AppScope, data: Snapshot) {
    var query by rememberSaveable { mutableStateOf("") }
    var mode by rememberSaveable { mutableStateOf(SearchMode.ALL) }
    val hits = remember(query, data) { data.search(query) }
    val shown = hits.filter {
        when (mode) {
            SearchMode.ALL -> true
            SearchMode.NAMES -> it.inName
            SearchMode.NOTES -> it.inNote
        }
    }
    val counts = mapOf(
        SearchMode.ALL to hits.size,
        SearchMode.NAMES to hits.count { it.inName },
        SearchMode.NOTES to hits.count { it.inNote },
    )

    Screen(app, "Suche") {
        OutlinedTextField(
            query, { query = it.take(100) },
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            label = { Text("Artikel oder Notiz") },
            singleLine = true,
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Filled.Close, "Eingabe löschen") }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        )
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SearchMode.values().forEach { m ->
                FilterChip(mode == m, { mode = m }, { Text("${m.label} · ${counts.getValue(m)}") })
            }
        }
        when {
            query.isBlank() -> Hint("Sucht in Artikelnamen und Notizen aller Läden.", Modifier.padding(16.dp))
            shown.isEmpty() -> Text("Nichts gefunden.", Modifier.padding(16.dp))
            else -> LazyColumn(
                Modifier.weight(1f),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
            ) {
                shown.groupBy { it.item.storeId }.forEach { (storeId, group) ->
                    item(key = "s-$storeId") {
                        Heading(data.stores[storeId]?.name ?: "Liste", Modifier.padding(top = 12.dp, bottom = 4.dp))
                    }
                    items(group, key = { it.item.id }) { hit ->
                        HitRow(hit, query.trim()) { app.open("list/${hit.item.storeId}") }
                    }
                }
            }
        }
    }
}

@Composable
private fun HitRow(hit: SearchHit, needle: String, onOpen: () -> Unit) {
    val mark = MaterialTheme.colorScheme.tertiaryContainer
    val markText = MaterialTheme.colorScheme.onTertiaryContainer
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(highlight(hit.name, needle, mark, markText), fontWeight = FontWeight.SemiBold)
            hit.item.note?.let { note ->
                Text(highlight("Notiz: $note", needle, mark, markText), style = MaterialTheme.typography.bodySmall)
            }
            if (hit.item.done) Hint("abgehakt")
        }
        Text(
            if (hit.inName) "Artikel" else "in Notiz",
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier
                .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(10.dp))
                .padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

/** Markiert jeden Treffer des Suchbegriffs im Text, ohne Groß- und Kleinschreibung. */
private fun highlight(text: String, needle: String, mark: Color, markText: Color): AnnotatedString =
    buildAnnotatedString {
        val lower = text.lowercase()
        val key = needle.lowercase()
        var from = 0
        if (key.isNotEmpty()) {
            while (true) {
                val at = lower.indexOf(key, from)
                if (at < 0) break
                append(text.substring(from, at))
                withStyle(SpanStyle(background = mark, color = markText)) { append(text.substring(at, at + key.length)) }
                from = at + key.length
            }
        }
        append(text.substring(from))
    }
