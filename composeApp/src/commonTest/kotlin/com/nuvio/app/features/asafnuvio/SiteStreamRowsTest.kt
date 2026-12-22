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
}
