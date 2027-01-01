package de.ckbaxter.einkaufsliste.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import de.ckbaxter.einkaufsliste.domain.CustomerCard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Verschlüsselt den Gerätetoken mit einem Schlüssel, der den Android Keystore nie verlässt. */
private object TokenVault {
    private const val STORE = "AndroidKeyStore"
    private const val ALIAS = "geraetetoken"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_LENGTH = 12

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(STORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).apply { init(spec) }.generateKey()
    }

    fun encrypt(text: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()), Base64.NO_WRAP)
    }

    /** Null, wenn der Schlüssel fehlt oder nicht passt. Dann muss das Gerät neu gekoppelt werden. */
    fun decrypt(text: String): String? = runCatching {
        val bytes = Base64.decode(text, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_LENGTH))
        String(cipher.doFinal(bytes, IV_LENGTH, bytes.size - IV_LENGTH))
    }.getOrNull()
}

/** Hinweise, die auf jedem Handy nur anfangs erscheinen. */
enum class Tip { GESTURES, SWIPE_OPEN, SWIPE_DONE, PRICE }

private const val PRICE_TIP_LIMIT = 3

/** Einstellungen dieses Geräts. Nichts davon liegt auf dem Server. */
class Prefs(context: Context) {
    private val sp: SharedPreferences = context.getSharedPreferences("einkaufsliste", Context.MODE_PRIVATE)

    var serverUrl: String?
        get() = sp.getString("server", null)
        set(value) = sp.edit { putString("server", value) }

    @Volatile
    private var tokenCache: String? = sp.getString("token", null)?.let(TokenVault::decrypt)
    var token: String?
        get() = tokenCache
        set(value) {
            tokenCache = value
            sp.edit { putString("token", value?.let(TokenVault::encrypt)) }
        }

    var deviceName: String
        get() = sp.getString("device", null) ?: android.os.Build.MODEL.take(40)
        set(value) = sp.edit { putString("device", value) }

    /** "system", "hell" oder "dunkel". Beobachtbar, damit die Oberfläche sofort umschaltet. */
    private var themeState by mutableStateOf(sp.getString("theme", null) ?: "system")
    var theme: String
        get() = themeState
        set(value) {
            themeState = value
            sp.edit { putString("theme", value) }
        }

    /** Abhaken bei Artikeln auf mehreren Listen: "ask" (fragen), "all" (überall) oder "never" (nur hier). */
    private var duplicatesState by mutableStateOf(sp.getString("duplicates", null) ?: "ask")
    var duplicates: String
        get() = duplicatesState
        set(value) {
            duplicatesState = value
            sp.edit { putString("duplicates", value) }
        }

    /** Den Bildschirm anlassen, solange eine Liste offen ist. */
    private var keepScreenOnState by mutableStateOf(sp.getBoolean("keep_screen_on", true))
    var keepScreenOn: Boolean
        get() = keepScreenOnState
        set(value) {
            keepScreenOnState = value
            sp.edit { putBoolean("keep_screen_on", value) }
        }

    /** Eigene Gangfolge je Laden (Laden-ID → Kategorie-IDs). Fehlt ein Laden, gilt die gemeinsame. */
    private var walkOrdersState by mutableStateOf(
        sp.getString("walk_orders", null)
            ?.let { runCatching { AppJson.decodeFromString(WALK_ORDERS, it) }.getOrNull() }.orEmpty(),
    )
    var walkOrders: Map<String, List<String>>
        get() = walkOrdersState
        set(value) {
            walkOrdersState = value
            sp.edit { putString("walk_orders", AppJson.encodeToString(WALK_ORDERS, value)) }
        }

    /** Kundenkarten (Laden-ID → Karte). Zu ändern nur über [Cards], das auch die Bilder verwaltet. */
    private var cardsState by mutableStateOf(
        sp.getString("cards", null)?.let { runCatching { AppJson.decodeFromString(CARDS, it) }.getOrNull() }.orEmpty(),
    )
    var cards: Map<String, CustomerCard>
        get() = cardsState
        set(value) {
            cardsState = value
            sp.edit { putString("cards", AppJson.encodeToString(CARDS, value)) }
        }

    /** Zuletzt geöffnete Liste, damit die App im Laden gleich dort startet. */
    var lastStore: String?
        get() = sp.getString("last_store", null)
        set(value) = sp.edit { putString("last_store", value) }

    /** Zuletzt geöffnete Listen (Laden-IDs, neueste zuerst) für das lange Drücken auf das App-Symbol. */
    private val _recentStores = MutableStateFlow(sp.getString("recent_stores", null)?.split(' ').orEmpty())
    val recentStores: StateFlow<List<String>> = _recentStores.asStateFlow()

    fun openedStore(id: String) = saveRecent((listOf(id) + _recentStores.value).distinct().take(10))

    fun forgetRecentStores() = saveRecent(emptyList())

    private fun saveRecent(ids: List<String>) {
        _recentStores.value = ids
        sp.edit { putString("recent_stores", ids.joinToString(" ").ifEmpty { null }) }
    }

    /** Hinweise, die schon ihren Zweck erfüllt haben und nicht wiederkommen. */
    private var tipsDone by mutableStateOf(sp.getString("tips_done", null)?.split(' ').orEmpty().toSet())

    fun tipDue(tip: Tip): Boolean = tip.name !in tipsDone

    fun tipDone(tip: Tip) {
        if (!tipDue(tip)) return
        tipsDone = tipsDone + tip.name
        sp.edit { putString("tips_done", tipsDone.joinToString(" ")) }
    }

    /** Der Tipp zum Preis verschwindet, wenn man ihn genutzt hat, spätestens aber nach dreimal Anzeigen. */
    fun priceTipShown() {
        val count = sp.getInt("price_tip_shown", 0) + 1
        sp.edit { putInt("price_tip_shown", count) }
        if (count >= PRICE_TIP_LIMIT) tipDone(Tip.PRICE)
    }

    /** Beim Öffnen einmal am Tag auf GitHub nach einer neuen App-Version suchen. */
    var autoUpdateCheck: Boolean
        get() = sp.getBoolean("update_auto", true)
        set(value) = sp.edit { putBoolean("update_auto", value) }

    /** Zeitpunkt der letzten erfolgreichen Update-Prüfung (Millisekunden). */
    var lastUpdateCheck: Long
        get() = sp.getLong("update_checked", 0L)
        set(value) = sp.edit { putLong("update_checked", value) }

    /** Bei der letzten Prüfung gefundene neuere Version (null = keine). */
    var lastFoundVersion: String?
        get() = sp.getString("update_found", null)
        set(value) = sp.edit { putString("update_found", value) }

    /** Version, für die „Überspringen“ gewählt wurde. */
    var skippedUpdateVersion: String?
        get() = sp.getString("update_skipped", null)
        set(value) = sp.edit { putString("update_skipped", value) }

    /** Wann der Update-Hinweis zuletzt mit „Später“ weggeklickt wurde. */
    var lastUpdatePrompt: Long
        get() = sp.getLong("update_prompt", 0L)
        set(value) = sp.edit { putLong("update_prompt", value) }

    /** Version, deren Neuerungen zuletzt gezeigt wurden (null = noch nie festgehalten). */
    var seenVersion: String?
        get() = sp.getString("seen_version", null)
        set(value) = sp.edit { putString("seen_version", value) }

    private companion object {
        val WALK_ORDERS = MapSerializer(String.serializer(), ListSerializer(String.serializer()))
        val CARDS = MapSerializer(String.serializer(), CustomerCard.serializer())
    }
}
