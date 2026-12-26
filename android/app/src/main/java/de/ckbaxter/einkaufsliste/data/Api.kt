package de.ckbaxter.einkaufsliste.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

val AppJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

@Serializable
private data class ErrorBody(val error: String = "", val message: String = "", val current: JsonElement? = null)

/** Antwort des Servers mit Fehlerstatus. [code] ist der Fehlercode aus docs/api.md, z. B. version_conflict. */
class ApiException(val status: Int, val code: String, message: String, val current: JsonElement? = null) : Exception(message)

@Serializable
data class Device(
    val id: String,
    val name: String,
    val role: String = "app",
    val lastSeenAt: String? = null,
    val current: Boolean = false,
)

@Serializable
data class PairingCode(val code: String)

@Serializable
data class PairResponse(val token: String)

@Serializable
private data class Health(val version: String = "")

/** Adresse aus der Eingabe, ohne Schrägstrich am Ende. Null, wenn sie nicht mit https:// beginnt oder ungültig ist. */
fun serverUrlOrNull(input: String): String? {
    val url = input.trim().trimEnd('/').toHttpUrlOrNull() ?: return null
    return url.toString().trimEnd('/').takeIf { url.isHttps }
}

/**
 * Die Schnittstelle aus docs/api.md. In der Server-App spricht dahinter der Server ([ServerApi]), in „Einkaufsliste
 * Solo“ das Handy selbst (LocalApi). Fehlerhafte Antworten werden als [ApiException] geworfen.
 */
interface Api {
    /** Warum die letzte Anfrage scheiterte, wenn es nicht an der Verbindung lag. Nur in „Einkaufsliste Solo“. */
    val problem: String? get() = null

    suspend fun get(path: String): String
    suspend fun post(path: String, body: JsonObject? = null): String
    suspend fun patch(path: String, body: JsonObject): String
    suspend fun delete(path: String): String

    /** Lädt eine Datei, z. B. das Logo eines Ladens. */
    suspend fun bytes(path: String): ByteArray
    suspend fun putImage(path: String, image: ByteArray): String

    /** Version des Servers, für die Anzeige in den Einstellungen. */
    suspend fun serverVersion(): String

    /** Koppelt mit einem Code und liefert den Token. */
    suspend fun pair(server: String, body: JsonObject): String

    /** Sperrt den eigenen Zugang. True, wenn der Token danach sicher ungültig ist. */
    suspend fun revokeSelf(server: String, token: String): Boolean

    /**
     * Hört den Ereignisstrom ab und ruft [onChanged] bei jeder gemeldeten Änderung auf. Kehrt zurück, wenn der Server
     * die Verbindung beendet. Ein Abbruch der Coroutine schließt die Verbindung sofort.
     */
    suspend fun listen(onChanged: suspend () -> Unit)
}

/** Dünner HTTP-Client um die API. */
class ServerApi(
    private val prefs: Prefs,
    private val client: OkHttpClient,
    private val streamClient: OkHttpClient,
) : Api {
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    override suspend fun get(path: String): String = send("GET", path)
    override suspend fun post(path: String, body: JsonObject?): String = send("POST", path, body ?: JsonObject(emptyMap()))
    override suspend fun patch(path: String, body: JsonObject): String = send("PATCH", path, body)
    override suspend fun delete(path: String): String = send("DELETE", path)

    private fun request(path: String, server: String? = prefs.serverUrl, token: String? = prefs.token): Request.Builder {
        val url = server?.let { "$it/api/v1$path" }?.toHttpUrlOrNull()
            ?: throw ApiException(0, "not_configured", "Der Server ist nicht eingerichtet.")
        return Request.Builder().url(url).apply { token?.let { header("Authorization", "Bearer $it") } }
    }

    private suspend fun send(method: String, path: String, body: JsonObject? = null): String {
        val content = body?.toString()?.toRequestBody(jsonType)
        return execute(request(path).method(method, content).build())
    }

    override suspend fun bytes(path: String): ByteArray = executeRaw(request(path).build())

    override suspend fun putImage(path: String, image: ByteArray): String =
        execute(request(path).put(image.toRequestBody("image/webp".toMediaType())).build())

    private suspend fun execute(request: Request): String = executeRaw(request).decodeToString()

    private suspend fun executeRaw(request: Request): ByteArray = withContext(Dispatchers.IO) {
        client.newCall(request).execute().use { response ->
            val bytes = response.body.bytes()
            if (!response.isSuccessful) {
                val text = bytes.decodeToString()
                val err = runCatching { AppJson.decodeFromString(ErrorBody.serializer(), text) }.getOrNull()
                throw ApiException(
                    status = response.code,
                    code = err?.error?.ifBlank { null } ?: "http_${response.code}",
                    message = err?.message?.ifBlank { null } ?: "Der Server antwortet mit Fehler ${response.code}.",
                    current = err?.current,
                )
            }
            bytes
        }
    }

    override suspend fun serverVersion(): String = AppJson.decodeFromString(Health.serializer(), get("/health")).version

    override suspend fun pair(server: String, body: JsonObject): String {
        val request = request("/devices/pair", server, token = null).post(body.toString().toRequestBody(jsonType)).build()
        return AppJson.decodeFromString(PairResponse.serializer(), execute(request)).token
    }

    override suspend fun revokeSelf(server: String, token: String): Boolean = try {
        execute(request("/devices/me", server, token).delete().build())
        true
    } catch (e: ApiException) {
        e.status == 401
    } catch (_: java.io.IOException) {
        false
    }

    override suspend fun listen(onChanged: suspend () -> Unit) = coroutineScope {
        val call = streamClient.newCall(request("/events").header("Accept", "text/event-stream").build())
        val closer = launch {
            try {
                awaitCancellation()
            } finally {
                call.cancel()
            }
        }
        try {
            withContext(Dispatchers.IO) {
                call.execute().use { response ->
                    if (!response.isSuccessful) throw ApiException(response.code, "http_${response.code}", "Kein Ereignisstrom.")
                    val source = response.body.source()
                    var changed = false
                    while (true) {
                        val line = source.readUtf8Line() ?: break
                        if (line == "event: changed") changed = true
                        if (line.isEmpty() && changed) {
                            changed = false
                            onChanged()
                        }
                    }
                }
            }
        } finally {
            closer.cancel()
        }
    }
}
