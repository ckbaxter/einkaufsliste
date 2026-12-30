package de.ckbaxter.einkaufsliste.ui

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.ckbaxter.einkaufsliste.MainActivity
import de.ckbaxter.einkaufsliste.data.InstalledApp
import de.ckbaxter.einkaufsliste.data.cardBitmap
import de.ckbaxter.einkaufsliste.data.readCardImage
import de.ckbaxter.einkaufsliste.domain.CustomerCard
import de.ckbaxter.einkaufsliste.domain.Store
import de.ckbaxter.einkaufsliste.domain.suggestApp
import kotlinx.coroutines.launch
import java.io.IOException

/** Übergibt [text] an das Auswahlfenster von Android. Die Einkaufsliste selbst steht dort nicht zur Wahl. */
fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(
        Intent.createChooser(send, null)
            .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, MainActivity::class.java))),
    )
}

/** Öffnet die App der Karte oder zeigt ihr Bild. [onSetup]: Karte neu einrichten, wenn die App fehlt. */
fun openCard(app: AppScope, context: Context, store: Store, card: CustomerCard, onSetup: () -> Unit) {
    val target = card.app ?: return app.open("karte/${store.id}")
    val intent = context.packageManager.getLaunchIntentForPackage(target)
    try {
        if (intent != null) return context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        // gerade deinstalliert, weiter wie bei einer fehlenden App
    }
    app.notify("Die App für die Kundenkarte ist nicht mehr installiert.", "Ändern", onSetup)
}

private enum class CardKind { APP, IMAGE, NONE }

/** Kundenkarte eines Ladens einrichten. Gilt nur auf diesem Handy und geht auch offline. */
@Composable
fun CardSheet(app: AppScope, store: Store, onDismiss: () -> Unit) {
    val cards = app.c.cards
    val current = remember { app.c.prefs.cards[store.id] }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var kind by remember { mutableStateOf(if (current?.image != null) CardKind.IMAGE else CardKind.APP) }
    val apps by produceState<List<InstalledApp>?>(null) { value = cards.installedApps() }
    var chosen by remember { mutableStateOf(current?.app) }
    LaunchedEffect(apps) {
        if (chosen == null) chosen = suggestApp(store.name, apps.orEmpty()) { it.label }?.packageName
    }
    var choosing by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<ByteArray?>(null) }
    var preview by remember { mutableStateOf<ImageBitmap?>(null) }
    var pickFailed by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (current?.image != null) preview = cards.image(current) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = runCatching { readCardImage(context, uri) }.getOrNull()
            val bitmap = bytes?.let(::cardBitmap)
            pickFailed = bitmap == null
            if (bitmap != null) {
                picked = bytes
                preview = bitmap
            }
        }
    }
    val installed = apps?.firstOrNull { it.packageName == chosen }

    fun save() {
        saving = true
        scope.launch {
            try {
                val image = picked
                when (kind) {
                    CardKind.APP -> installed?.let { cards.useApp(store.id, it.packageName) }
                    CardKind.IMAGE -> if (image != null) cards.useImage(store.id, image) // sonst bleibt das bisherige Bild
                    CardKind.NONE -> cards.remove(store.id)
                }
                onDismiss()
            } catch (_: IOException) {
                saving = false
                onDismiss()
                app.notify("Das Bild lässt sich nicht speichern.")
            }
        }
    }

    SheetWithFooter(onDismiss, footer = {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onDismiss, Modifier.weight(1f)) { Text("Abbrechen") }
            Button(
                ::save, Modifier.weight(1f),
                enabled = !saving && when (kind) {
                    CardKind.APP -> installed != null
                    CardKind.IMAGE -> preview != null
                    CardKind.NONE -> true
                },
            ) { Text("Speichern") }
        }
    }) {
        Text("Kundenkarte für ${store.name}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            KindRow("App öffnen", "${installed?.label ?: "App des Ladens"} · Code und Coupons immer aktuell", kind == CardKind.APP) { kind = CardKind.APP }
            KindRow("Bild anzeigen", "Screenshot oder Foto einer festen Karte", kind == CardKind.IMAGE) { kind = CardKind.IMAGE }
            KindRow("Keine Karte", "Das Symbol oben in der Liste wird nicht angezeigt", kind == CardKind.NONE) { kind = CardKind.NONE }
        }
        when (kind) {
            CardKind.APP -> OutlinedButton({ choosing = true }, enabled = apps != null) {
                Text(if (installed == null) "App wählen" else "Andere App wählen")
            }
            CardKind.IMAGE -> {
                preview?.let {
                    Image(
                        it, "Bild der Kundenkarte",
                        Modifier.fillMaxWidth().height(200.dp).background(Color.White, RoundedCornerShape(12.dp)).padding(8.dp),
                        contentScale = ContentScale.Fit,
                    )
                }
                OutlinedButton({ picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                    Text(if (preview == null) "Bild wählen" else "Anderes Bild wählen")
                }
                if (pickFailed) Hint("Dieses Bild lässt sich nicht öffnen.")
                Hint("Schneide den Screenshot vorher auf den Code zu, dann ist er an der Kasse größer. Keine Bezahlcodes speichern, sie laufen nach wenigen Minuten ab.")
            }
            CardKind.NONE -> {}
        }
        Hint("Gilt nur auf diesem Handy.")
    }

    if (choosing) {
        AppDialog(apps.orEmpty(), { choosing = false }) {
            chosen = it.packageName
            choosing = false
        }
    }
}

@Composable
private fun KindRow(title: String, detail: String, on: Boolean, onSelect: () -> Unit) = Surface(
    shape = RoundedCornerShape(16.dp),
    color = MaterialTheme.colorScheme.surfaceContainerLowest,
    border = BorderStroke(if (on) 2.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
) {
    Row(
        Modifier.fillMaxWidth().selectable(on, role = Role.RadioButton, onClick = onSelect).heightIn(min = 64.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        RadioButton(on, null)
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Hint(detail)
        }
    }
}

@Composable
private fun AppDialog(apps: List<InstalledApp>, onDismiss: () -> Unit, onChoose: (InstalledApp) -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Welche App?") },
    text = {
        LazyColumn(Modifier.fillMaxWidth()) {
            items(apps, key = { it.packageName }) { entry ->
                Box(
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { onChoose(entry) }.heightIn(min = 48.dp).padding(vertical = 8.dp),
                    contentAlignment = Alignment.CenterStart,
                ) { Text(entry.label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface) }
            }
        }
    },
    confirmButton = { TextButton(onDismiss) { Text("Abbrechen") } },
)

/** Das Bild der Karte für die Kasse: auf Weiß, mit voller Helligkeit, und der Bildschirm bleibt an. */
@Composable
fun CardScreen(app: AppScope, store: Store) {
    val card = app.c.prefs.cards[store.id]
    var image by remember { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(card) {
        image = card?.let { app.c.cards.image(it) }
        failed = image == null
    }

    val view = LocalView.current
    val window = LocalActivity.current?.window
    DisposableEffect(view, window) {
        fun brightness(value: Float) {
            window?.attributes = window?.attributes?.apply { screenBrightness = value }
        }
        view.keepScreenOn = true
        brightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL)
        onDispose {
            view.keepScreenOn = false
            brightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
        }
    }

    Screen(app, store.name, symbol = { StoreTile(store, 32) }) {
        Box(Modifier.fillMaxSize().background(Color.White).padding(16.dp), contentAlignment = Alignment.Center) {
            image?.let { Image(it, "Kundenkarte ${store.name}", Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            if (failed) Text("Das Bild lässt sich nicht öffnen. Bitte die Kundenkarte in der Liste unter „Mehr“ neu einrichten.", color = Color.Black)
        }
    }
}
