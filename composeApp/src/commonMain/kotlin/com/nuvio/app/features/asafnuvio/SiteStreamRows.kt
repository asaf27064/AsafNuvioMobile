package com.nuvio.app.features.asafnuvio

/**
 * AsafNuvio (Asaf, 2026-12-22): every account has two "AsafNuvio Streams" rows from the site, the main one
 * (`/streams/<token>/p…`) and the backup (`/streams/<token>/b…`, normally off). Since 2026-12-22 the site's main row
 * falls back to the backup server by itself, in the same request. So when a viewer has turned the backup row on as well,
 * it only brings every source a second time: the backup row is left out of the search while a main row of the same
 * account is on. A backup row on its own (the main one off) is asked as before. The same rule as AsafNuvio TV.
 */
object SiteStreamRows {
    private const val SITE = "https://asafnuvio.asaf27064.workers.dev"
    private val ROW = Regex("^" + Regex.escape(SITE) + "/streams/([^/]+)/([pb])n?r?(?:/|$)")

    /** [addons] without the backup rows whose account also has a main row in the list; [url] gives an add-on's address. */
    fun <T> withoutSpareBackup(addons: List<T>, url: (T) -> String): List<T> {
        val rows = addons.map { it to ROW.find(url(it)) }
        val mainAccounts = rows.mapNotNull { (_, m) -> m?.takeIf { it.groupValues[2] == "p" }?.groupValues?.get(1) }.toSet()
        if (mainAccounts.isEmpty()) return addons
        return rows.filterNot { (_, m) -> m != null && m.groupValues[2] == "b" && m.groupValues[1] in mainAccounts }.map { it.first }
    }
}
