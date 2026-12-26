package de.ckbaxter.einkaufsliste.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Reine Logik der Update-Prüfung, ohne Android-Abhängigkeiten (damit sie sich als Unit-Test prüfen lässt).
 *
 * Quelle sind die GitHub-Releases des öffentlichen Repositorys. Dort liegen Server-Releases (`vX.Y.Z`) und
 * die Releases beider Apps nebeneinander: `android-vX.Y.Z` für die App mit Server, `solo-vX.Y.Z` für „Einkaufsliste
 * Solo“. Jede App beachtet nur ihre eigenen Tags. Der Präfix `android-v` darf sich nicht ändern, und dort darf nur eine
 * APK liegen: Installierte Apps bis 1.5.2 suchen danach und nehmen die erste, die sie finden.
 */
const val UPDATE_REPO = "ckbaxter/einkaufsliste"
const val ANDROID_TAG_PREFIX = "android-v"
const val SOLO_TAG_PREFIX = "solo-v"

@Serializable
data class GhRelease(
    @SerialName("tag_name") val tagName: String,
    val name: String? = null,
    val body: String? = null,
    @SerialName("published_at") val publishedAt: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @SerialName("html_url") val htmlUrl: String? = null,
    val assets: List<GhAsset> = emptyList(),
)

@Serializable
data class GhAsset(
    val name: String,
    @SerialName("browser_download_url") val downloadUrl: String,
    val size: Long = 0,
)

/**
 * Ein gefundenes App-Update. [apkUrl] öffnet die App im Browser, der die APK herunterlädt.
 * [changes] enthält alle Versionen seit der installierten, die neueste zuerst.
 */
data class UpdateInfo(
    val version: String,
    val tag: String,
    val changes: List<ReleaseNotes>,
    val apkName: String,
    val apkUrl: String,
    val apkSize: Long,
    val pageUrl: String?,
)

/** Zerlegt "1.2.3" (auch "android-v1.2.3" oder "1.2.3-dev") in Zahlen. Null, wenn es keine Version ist. */
fun parseVersion(text: String): List<Int>? {
    val core = text.removePrefix(ANDROID_TAG_PREFIX).removePrefix(SOLO_TAG_PREFIX).removePrefix("v").substringBefore('-').substringBefore('+')
    val parts = core.split('.')
    if (parts.size != 3) return null
    return parts.map { it.toIntOrNull()?.takeIf { n -> n >= 0 } ?: return null }
}

/** Vergleicht zwei Versionen nach Zahlen. Nicht lesbare Versionen gelten als älteste. */
fun compareVersions(a: String, b: String): Int {
    val va = parseVersion(a)
    val vb = parseVersion(b)
    if (va == null || vb == null) return compareValues(va != null, vb != null)
    for (i in 0 until 3) {
        val c = va[i].compareTo(vb[i])
        if (c != 0) return c
    }
    return 0
}

/**
 * Sucht unter den Releases mit [tagPrefix] die neueste App-Version, die neuer als [installed] ist.
 * Entwürfe, Vorabversionen und Releases ohne APK werden übergangen.
 */
fun pickUpdate(releases: List<GhRelease>, installed: String, tagPrefix: String = ANDROID_TAG_PREFIX): UpdateInfo? {
    val newer = releases
        .asSequence()
        .filter { !it.draft && !it.prerelease && it.tagName.startsWith(tagPrefix) }
        .filter { parseVersion(it.tagName) != null }
        .filter { r -> r.assets.any { it.name.endsWith(".apk") } }
        .filter { compareVersions(it.tagName, installed) > 0 }
        .sortedWith { x, y -> compareVersions(y.tagName, x.tagName) }
        .toList()
    val best = newer.firstOrNull() ?: return null
    val apk = best.assets.first { it.name.endsWith(".apk") }
    return UpdateInfo(
        version = best.tagName.removePrefix(tagPrefix),
        tag = best.tagName,
        changes = newer
            .map { ReleaseNotes(it.tagName.removePrefix(tagPrefix), it.publishedAt?.take(10), parseEntries(it.body.orEmpty())) }
            .filter { it.entries.isNotEmpty() },
        apkName = apk.name,
        apkUrl = apk.downloadUrl,
        apkSize = apk.size,
        pageUrl = best.htmlUrl,
    )
}

/**
 * Ob beim Öffnen der App automatisch geprüft wird: wenn die tägliche Prüfung fällig ist, oder früher,
 * wenn ein Update bekannt ist und in diesem Programmlauf noch nicht geprüft wurde.
 */
fun autoCheckDue(knownUpdate: Boolean, checkedThisRun: Boolean, lastCheckMillis: Long, nowMillis: Long): Boolean =
    (knownUpdate && !checkedThisRun) || updateCheckDue(lastCheckMillis, nowMillis)

/** Ob die tägliche automatische Prüfung wieder fällig ist. */
fun updateCheckDue(lastCheckMillis: Long, nowMillis: Long, intervalMillis: Long = 24L * 60 * 60 * 1000): Boolean =
    lastCheckMillis <= 0 || nowMillis - lastCheckMillis >= intervalMillis || nowMillis < lastCheckMillis
