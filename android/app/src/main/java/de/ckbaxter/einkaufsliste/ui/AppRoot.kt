package de.ckbaxter.einkaufsliste.ui

import androidx.activity.compose.BackHandler
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.flowWithLifecycle
import de.ckbaxter.einkaufsliste.Container
import de.ckbaxter.einkaufsliste.data.Api
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

val LocalContainer = staticCompositionLocalOf<Container> { error("Container fehlt") }

/** Alles, was die Bildschirme gemeinsam brauchen: Container, Navigation und Meldungen. */
class AppScope(
    val c: Container,
    val snackbar: SnackbarHostState,
    private val scope: CoroutineScope,
    private val stack: MutableState<List<String>>,
) {
    fun open(route: String) {
        stack.value += route
    }

    /** Öffnet die Liste eines Ladens, egal wo man gerade ist. Zurück führt zur Übersicht. */
    fun openList(storeId: String) {
        stack.value = listOf("stores", "list/$storeId")
    }

    /** Öffnet die Seite für den gerade geteilten Text, höchstens einmal. */
    fun openShared() {
        stack.value = stack.value - "teilen" + "teilen"
    }

    fun back() {
        if (stack.value.size > 1) stack.value = stack.value.dropLast(1)
    }

    fun notify(text: String, action: String? = null, onAction: () -> Unit = {}) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(text, action, duration = if (action == null) SnackbarDuration.Short else SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) onAction()
        }
    }

    /** Änderung, die eine Verbindung braucht. Fehler erscheinen als Meldung, [then] läuft nur nach Erfolg. */
    fun online(then: () -> Unit = {}, block: suspend Api.() -> Unit): Job = scope.launch {
        try {
            c.repo.online(block)
            then()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            notify(e.userMessage())
        }
    }
}

/** Wurzel der Oberfläche: Kopplung oder die Listen. */
@Composable
fun AppRoot(c: Container) = CompositionLocalProvider(LocalContainer provides c) {
    if (c.paired) Main(c) else SetupScreen(c)
}

@Composable
private fun Main(c: Container) {
    // Abgleich nur im Vordergrund: Beim Zurückkehren sofort, im Hintergrund bleibt keine Verbindung offen.
    // Nur was beim Verlassen noch wartet, wird später gesendet.
    LifecycleStartEffect(Unit) {
        c.sync.start()
        c.widgets.appOpened()
        onStopOrDispose { c.leave() }
    }

    val stack = rememberSaveable { mutableStateOf(listOfNotNull("stores", c.prefs.lastStore?.let { "list/$it" })) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val app = remember { AppScope(c, snackbar, scope, stack) }
    val view by c.repo.view.collectAsState()

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) { c.repo.messages.flowWithLifecycle(lifecycle).collect { app.notify(it) } }
    LaunchedEffect(c.startStore) {
        val id = c.startStore ?: return@LaunchedEffect
        if (id in c.repo.view.value.data.stores) {
            app.openList(id)
            if (c.startTyping) c.typeInto = id
        }
        c.startStore = null
    }
    LaunchedEffect(c.shared) {
        val shared = c.shared ?: return@LaunchedEffect
        if (!shared.shown) app.openShared()
        shared.shown = true
    }
    UpdateHost()
    BackHandler(enabled = stack.value.size > 1) { app.back() }

    val route = stack.value.last()
    val holder = rememberSaveableStateHolder()
    holder.SaveableStateProvider(route) {
        val data = view.data
        val id = route.substringAfter('/', "")
        when (route.substringBefore('/')) {
            "list" -> StoreGuard(app, data, id) { ListScreen(app, data, it) }
            "karte" -> StoreGuard(app, data, id) { CardScreen(app, it) }
            "order" -> StoreGuard(app, data, id) { WalkOrderScreen(app, data, it) }
            "settings" -> SettingsScreen(app, data)
            "manage" -> ManageStoresScreen(app, data)
            "categories" -> CategoriesScreen(app, data)
            "products" -> ProductsScreen(app, data)
            "devices" -> DevicesScreen(app)
            "teilen" -> {
                // Nach einem Neustart durch Android ist der Text weg
                val shared = c.shared
                if (shared != null) ShareScreen(app, data, shared) else LaunchedEffect(Unit) { app.back() }
            }
            "tipps" -> TipsScreen(app)
            "suche" -> SearchScreen(app, data)
            else -> StoresScreen(app, data)
        }
    }
}
