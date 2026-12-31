package com.nuvio.app.features.asafnuvio

import kotlin.test.Test
import kotlin.test.assertEquals

class SiteStreamRowsTest {
    private val site = "https://asafnuvio.asaf27064.workers.dev"
    private fun keep(vararg urls: String) = SiteStreamRows.withoutSpareBackup(urls.toList()) { it }

    @Test
    fun mainAndBackupOn_theBackupIsLeftOut() {
        assertEquals(listOf("$site/streams/u1~a/p/manifest.json", "https://other.example/manifest.json"),
            keep("$site/streams/u1~a/p/manifest.json", "$site/streams/u1~a/b/manifest.json", "https://other.example/manifest.json"))
    }

    @Test
    fun marksAndVariantsCountAsMainRows() {
        assertEquals(listOf("$site/streams/u1~a/pn/sdr/manifest.json", "$site/streams/u1~a/pr/dub/ru/manifest.json"),
            keep("$site/streams/u1~a/pn/sdr/manifest.json", "$site/streams/u1~a/pr/dub/ru/manifest.json", "$site/streams/u1~a/br/manifest.json"))
    }

    @Test
    fun aBackupRowOnItsOwnStays() {
        assertEquals(listOf("$site/streams/u1~a/b/manifest.json"), keep("$site/streams/u1~a/b/manifest.json"))
    }

    @Test
    fun anotherAccountsBackupRowStays() {
        assertEquals(listOf("$site/streams/u1~a/p/manifest.json", "$site/streams/u2~b/b/manifest.json"),
            keep("$site/streams/u1~a/p/manifest.json", "$site/streams/u2~b/b/manifest.json"))
    }

    @Test
    fun otherSitesAndLookAlikePathsAreUntouched() {
        val list = listOf("https://evil.example/streams/u1~a/b/manifest.json", "$site/streamsx/u1~a/b/manifest.json", "$site/streams/u1~a/p/manifest.json")
        assertEquals(list, keep(*list.toTypedArray()))
    }

    private fun asked(noHdr: Boolean, vararg urls: String) = SiteStreamRows.asked(urls.toList(), noHdr, { it }) { _, twin -> twin }

    @Test
    fun theNoHdrRowIsLeftOutBesideItsMainRow() {
        assertEquals(listOf("$site/streams/u1~a/p/manifest.json", "https://x.example/manifest.json"),
            asked(false, "$site/streams/u1~a/p/manifest.json", "$site/streams/u1~a/p/sdr/manifest.json", "https://x.example/manifest.json"))
        assertEquals(listOf("https://aio.example/stremio/u/p/manifest.json"),
            asked(false, "https://aio.example/stremio/u/p/manifest.json", "https://aio.example/stremio/u/p/v/sdr/manifest.json"))
    }

    @Test
    fun withSdrChosenItIsAskedInTheMainRowsPlace() {
        assertEquals(listOf("https://x.example/manifest.json", "$site/streams/u1~a/pn/sdr/manifest.json"),
            asked(true, "https://x.example/manifest.json", "$site/streams/u1~a/pn/manifest.json", "$site/streams/u1~a/pn/sdr/manifest.json"))
        assertEquals(listOf("$site/streams/u1~a/p/sdr/manifest.json"),
            asked(true, "$site/streams/u1~a/p/dub/ru/manifest.json", "$site/streams/u1~a/p/sdr/manifest.json"))
    }

    @Test
    fun aNoHdrRowWithoutItsMainRowStays() {
        for (on in listOf(false, true)) {
            val list = listOf("$site/streams/u1~a/p/sdr/manifest.json", "$site/streams/u2~b/p/manifest.json")
            assertEquals(list, asked(on, *list.toTypedArray()))
        }
    }
}
