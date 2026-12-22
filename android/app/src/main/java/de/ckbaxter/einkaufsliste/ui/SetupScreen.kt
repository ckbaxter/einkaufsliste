package de.ckbaxter.einkaufsliste.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import de.ckbaxter.einkaufsliste.Container
import de.ckbaxter.einkaufsliste.data.ApiException
import de.ckbaxter.einkaufsliste.data.serverUrlOrNull
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Kopplung: Server-Adresse, Kopplungscode und Gerätename. */
@Composable
fun SetupScreen(c: Container) {
    val scope = rememberCoroutineScope()
    var server by rememberSaveable { mutableStateOf(c.prefs.serverUrl ?: "https://") }
    var code by rememberSaveable { mutableStateOf("") }
    var device by rememberSaveable { mutableStateOf(c.prefs.deviceName) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val url = serverUrlOrNull(server)

    fun pair() {
        busy = true
        error = null
        scope.launch {
            try {
                c.prefs.deviceName = device.trim()
                val token = c.api.pair(url!!, buildJsonObject {
                    put("code", code)
                    put("name", device.trim())
                })
                c.onPaired(url, token)
            } catch (e: ApiException) {
                error = e.message
            } catch (_: Exception) {
                error = "Der Server ist nicht erreichbar. Stimmt die Adresse, und ist das VPN an?"
            } finally {
                busy = false
            }
        }
    }

    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Einkaufsliste einrichten", style = MaterialTheme.typography.headlineSmall)
            c.setupNotice?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Text(
                "Den Kopplungscode zeigt ein schon gekoppeltes Handy unter Einstellungen, Geräte. " +
                    "Beim ersten Handy steht er im Log des Servers, oder du erzeugst ihn dort mit „make new-code“.",
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedTextField(
                server, { server = it.trim() }, Modifier.fillMaxWidth(),
                label = { Text("Server-Adresse") },
                supportingText = { Text("Mit https:// am Anfang") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                singleLine = true,
            )
            OutlinedTextField(
                code, { code = it.filter(Char::isDigit).take(6) }, Modifier.fillMaxWidth(),
                label = { Text("Kopplungscode") },
                supportingText = { Text("6 Ziffern, 5 Minuten gültig") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
            )
            OutlinedTextField(
                device, { device = it.take(40) }, Modifier.fillMaxWidth(),
                label = { Text("Gerätename") },
                supportingText = { Text("Steht nur in der Geräteliste") },
                singleLine = true,
            )
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(::pair, Modifier.fillMaxWidth().height(52.dp), enabled = !busy && url != null && code.length == 6 && device.isNotBlank()) {
                Text(if (busy) "Kopple …" else "Koppeln")
            }
        }
    }
}
