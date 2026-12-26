package de.ckbaxter.einkaufsliste.domain

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatesTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun release(tag: String, vararg assets: String, draft: Boolean = false, pre: Boolean = false) = GhRelease(
        tagName = tag,
        body = "- Notizen zu $tag",
        draft = draft,
        prerelease = pre,
        assets = assets.map { GhAsset(it, "https://example.invalid/$it", 100) },
    )

    @Test
    fun versionenVergleichen() {
        assertTrue(compareVersions("1.10.0", "1.9.9") > 0)
        assertTrue(compareVersions("android-v1.3.0", "1.2.9") > 0)
        assertEquals(0, compareVersions("android-v1.3.0", "1.3.0"))
        assertTrue(compareVersions("1.3.0", "0.1.0-dev") > 0)
        assertTrue(compareVersions("1.0.0", "unbekannt") > 0)
        assertNull(parseVersion("1.2"))
        assertNull(parseVersion("1.x.3"))
    }

    @Test
    fun jedeAppFindetNurIhreEigenenReleases() {
        val releases = listOf(
            release("solo-v1.7.0", "einkaufsliste-solo-1.7.0.apk", "einkaufsliste-solo-1.7.0.apk.sha256"),
            release("android-v1.6.0", "einkaufsliste-1.6.0.apk"),
            release("solo-v1.6.0", "einkaufsliste-solo-1.6.0.apk"),
            release("v1.8.0"),
        )
        val server = pickUpdate(releases, "1.5.2")!!
        assertEquals("1.6.0" to "einkaufsliste-1.6.0.apk", server.version to server.apkName)
        val solo = pickUpdate(releases, "1.6.0", SOLO_TAG_PREFIX)!!
        assertEquals("1.7.0" to "einkaufsliste-solo-1.7.0.apk", solo.version to solo.apkName)
        assertNull(pickUpdate(releases, "1.6.0"))
    }

    @Test
    fun nurAndroidReleasesZaehlen() {
        val releases = listOf(
            release("v2.0.0"),
            release("android-v1.4.0", "einkaufsliste-1.4.0.apk", "einkaufsliste-1.4.0.apk.sha256"),
            release("android-v1.3.0", "einkaufsliste-1.3.0.apk"),
        )
        val u = pickUpdate(releases, "1.3.0")!!
        assertEquals("1.4.0", u.version)
        assertEquals("einkaufsliste-1.4.0.apk", u.apkName)
        assertEquals("https://example.invalid/einkaufsliste-1.4.0.apk", u.apkUrl)
        assertEquals(listOf(ReleaseNotes("1.4.0", null, listOf("Notizen zu android-v1.4.0"))), u.changes)
    }

    @Test
    fun uebersprungeneVersionenSindDabei() {
        val releases = listOf("1.4.0", "1.10.0", "1.5.0", "1.3.0").map { release("android-v$it", "app-$it.apk") }
        val u = pickUpdate(releases, "1.3.0")!!
        assertEquals("1.10.0", u.version)
        assertEquals(listOf("1.10.0", "1.5.0", "1.4.0"), u.changes.map { it.version })
    }

    @Test
    fun entwuerfeVorabversionenUndOhneApkUebergehen() {
        val releases = listOf(
            release("android-v1.6.0", "einkaufsliste-1.6.0.apk", draft = true),
            release("android-v1.5.0", "einkaufsliste-1.5.0.apk", pre = true),
            release("android-v1.4.1"),
            release("android-v1.4.0", "einkaufsliste-1.4.0.apk"),
        )
        assertEquals("1.4.0", pickUpdate(releases, "1.3.0")!!.version)
    }

    @Test
    fun keinUpdateWennAktuell() {
        val releases = listOf(release("android-v1.3.0", "einkaufsliste-1.3.0.apk"))
        assertNull(pickUpdate(releases, "1.3.0"))
        assertNull(pickUpdate(releases, "1.4.0"))
        assertNull(pickUpdate(emptyList(), "1.0.0"))
    }

    @Test
    fun githubAntwortLesen() {
        val text = """
            [{"tag_name":"android-v1.4.0","name":"Einkaufsliste für Android 1.4.0","body":"- Neu","draft":false,"published_at":"2026-12-23T04:32:54Z",
              "prerelease":false,"html_url":"https://github.com/x/y/releases/tag/android-v1.4.0","id":1,
              "assets":[{"name":"einkaufsliste-1.4.0.apk","size":12345,
                "browser_download_url":"https://github.com/x/y/releases/download/android-v1.4.0/einkaufsliste-1.4.0.apk",
                "digest":"sha256:ABCDEF0123456789abcdef0123456789abcdef0123456789abcdef0123456789","id":2}]}]
        """.trimIndent()
        val releases = json.decodeFromString<List<GhRelease>>(text)
        val u = pickUpdate(releases, "1.3.0")!!
        assertEquals(12345L, u.apkSize)
        assertEquals(listOf(ReleaseNotes("1.4.0", "2026-12-23", listOf("Neu"))), u.changes)
        assertEquals("https://github.com/x/y/releases/download/android-v1.4.0/einkaufsliste-1.4.0.apk", u.apkUrl)
        assertEquals("https://github.com/x/y/releases/tag/android-v1.4.0", u.pageUrl)
    }

    @Test
    fun pruefungEinmalAmTag() {
        val tag = 24L * 60 * 60 * 1000
        assertTrue(updateCheckDue(0, 1_000))
        assertFalse(updateCheckDue(10_000, 10_000 + tag - 1))
        assertTrue(updateCheckDue(10_000, 10_000 + tag))
        assertTrue(updateCheckDue(10_000, 5_000)) // Uhr zurückgestellt
    }

    @Test
    fun beimOeffnenErstNachEinemTagAuchImSelbenProgrammlauf() {
        val tag = 24L * 60 * 60 * 1000
        assertFalse(autoCheckDue(knownUpdate = false, checkedThisRun = false, 10_000, 10_000 + tag - 1))
        assertTrue(autoCheckDue(knownUpdate = false, checkedThisRun = true, 10_000, 10_000 + tag))
    }

    @Test
    fun bekanntesUpdateEinmalJeProgrammlaufFrueher() {
        assertTrue(autoCheckDue(knownUpdate = true, checkedThisRun = false, 10_000, 11_000))
        assertFalse(autoCheckDue(knownUpdate = true, checkedThisRun = true, 10_000, 11_000))
    }
}
