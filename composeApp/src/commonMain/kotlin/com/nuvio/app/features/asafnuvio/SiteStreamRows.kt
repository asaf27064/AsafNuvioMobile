package com.nuvio.app.features.asafnuvio

/**
 * AsafNuvio: which of the site's source rows are asked. The same rules as AsafNuvio TV.
 *
 * The backup (Asaf, 2026-12-22): every account has two "AsafNuvio Streams" rows from the site, the main one
 * (`/streams/<token>/p…`) and the backup (`/streams/<token>/b…`, normally off). Since 2026-12-22 the site's main row
 * falls back to the backup server by itself, in the same request. So when a viewer has turned the backup row on as well,
 * it only brings every source a second time: the backup row is left out of the search while a main row of the same
 * account is on. A backup row on its own (the main one off) is asked as before.
 *
 * The no-HDR list (Asaf, 2026-12-31): most accounts also have the same list without HDR and Dolby Vision as a row of its
 * own (the main row's address + `/sdr`, or `/v/sdr` straight at the sources server). Regular Nuvio needs that row; here
 * the filters have a choice for it (HDR: SDR), so the row is left out, and asked in the main row's place while that
 * choice is on: the main list is cut to its best sources, and filtering it would miss the regular files behind the HDR
 * ones. Without its main row, or where the filters are switched off, it stays a row of its own.
 */
object SiteStreamRows {
    private const val SITE = "https://asafnuvio.asaf27064.workers.dev"
    private val ROW = Regex("^" + Regex.escape(SITE) + "/streams/([^/]+)/([pb])n?r?(?:/|$)")
    /** A profile's dub view of the main row; its no-HDR twin is the main row's. */
    private val DUB = Regex("/(?:v/dub-[a-z]+|dub/[a-z]+)$")

    /** [addons] without the backup rows whose account also has a main row in the list; [url] gives an add-on's address. */
    fun <T> withoutSpareBackup(addons: List<T>, url: (T) -> String): List<T> {
        val rows = addons.map { it to ROW.find(url(it)) }
        val mainAccounts = rows.mapNotNull { (_, m) -> m?.takeIf { it.groupValues[2] == "p" }?.groupValues?.get(1) }.toSet()
        if (mainAccounts.isEmpty()) return addons
        return rows.filterNot { (_, m) -> m != null && m.groupValues[2] == "b" && m.groupValues[1] in mainAccounts }.map { it.first }
    }

    /**
     * [addons] without the no-HDR rows whose main row is in the list. With [noHdr], [swap] gives the main row the
     * no-HDR row's address; its name and place stay, so a next episode still finds the same source.
     */
    fun <T> asked(addons: List<T>, noHdr: Boolean, url: (T) -> String, swap: (main: T, twin: T) -> T): List<T> {
        val roots = addons.map { row -> DUB.replace(url(row).trimEnd('/').removeSuffix("/manifest.json"), "") }
        // Each no-HDR row by the address of its main row.
        val twins = HashMap<String, T>()
        val spare = HashSet<Int>()
        addons.forEachIndexed { i, row ->
            val main = listOf("/v/sdr", "/sdr").firstNotNullOfOrNull { end -> roots[i].takeIf { it.endsWith(end) }?.removeSuffix(end) }
            if (main != null && main in roots) {
                twins[main] = row
                spare += i
            }
        }
        if (twins.isEmpty()) return addons
        return addons.mapIndexedNotNull { i, row ->
            val twin = twins[roots[i]]
            if (i in spare) null else if (noHdr && twin != null) swap(row, twin) else row
        }
    }
}
