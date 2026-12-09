package com.nuvio.app.features.telegram

/**
 * AsafNuvio: a Telegram live broadcast as a stream the player can follow (2026-12-09).
 *
 * Telegram hands a broadcast out one second at a time, each second a whole ordinary MP4 file (ftyp, mdat, then moov
 * with the sample tables at the end; seen in the app's reports: "ftyp,free,mdat,moov(mvhd,trak,trak,udta)"). A live
 * HLS list of such files does not play: HLS wants fragmented MP4, one init file with the codecs and then fragments
 * (moof + mdat) whose time runs on. ExoPlayer failed on them with a NullPointerException in its loader.
 *
 * So each second is rewritten here, without decoding anything: [init] keeps the codec descriptions (stsd) of a
 * second's tracks in an empty moov with mvex, and [fragment] turns that second's sample tables into one moof (a trun
 * per track, its time set from where the second sits in the broadcast) followed by the samples in one mdat.
 */
object Mp4Frag {
    private class Box(val type: String, val start: Int, val end: Int) { val body get() = start + 8 }

    class Sample(val offset: Int, val size: Int, val duration: Long, val cto: Int, val sync: Boolean)

    class Track(
        val id: Int,
        val timescale: Long,
        val tkhd: ByteArray,
        val mdhd: ByteArray,
        val hdlr: ByteArray,
        val mediaHeader: ByteArray,
        val dinf: ByteArray,
        val stsd: ByteArray,
        val samples: List<Sample>,
    )

    class Movie(val mvhd: ByteArray, val tracks: List<Track>)

    private fun u32(d: ByteArray, p: Int): Long =
        ((d[p].toLong() and 0xff) shl 24) or ((d[p + 1].toLong() and 0xff) shl 16) or
            ((d[p + 2].toLong() and 0xff) shl 8) or (d[p + 3].toLong() and 0xff)

    private fun u64(d: ByteArray, p: Int): Long = (u32(d, p) shl 32) or u32(d, p + 4)

    private fun children(d: ByteArray, from: Int, to: Int): List<Box> {
        val out = ArrayList<Box>()
        var p = from
        while (p + 8 <= to) {
            var size = u32(d, p)
            val type = (0 until 4).map { d[p + 4 + it].toInt().toChar() }.joinToString("")
            if (size == 1L && p + 16 <= to) size = u64(d, p + 8)
            if (size == 0L) size = (to - p).toLong()
            if (size < 8 || p + size > to) break
            out += Box(type, p, (p + size).toInt())
            p = (p + size).toInt()
        }
        return out
    }

    private fun List<Box>.find(type: String) = firstOrNull { it.type == type }
    private fun ByteArray.slice(b: Box) = copyOfRange(b.start, b.end)

    /** The movie's tracks and samples, or null when this is not an MP4 we understand. */
    fun parse(d: ByteArray): Movie? = runCatching {
        val moov = children(d, 0, d.size).find("moov") ?: return null
        val inMoov = children(d, moov.body, moov.end)
        val mvhd = inMoov.find("mvhd") ?: return null
        val tracks = inMoov.filter { it.type == "trak" }.mapNotNull { trak -> track(d, trak) }
        if (tracks.isEmpty()) null else Movie(d.slice(mvhd), tracks)
    }.getOrNull()

    private fun track(d: ByteArray, trak: Box): Track? {
        val inTrak = children(d, trak.body, trak.end)
        val tkhd = inTrak.find("tkhd") ?: return null
        val id = u32(d, tkhd.body + if (d[tkhd.body].toInt() == 1) 20 else 12).toInt()
        val mdia = inTrak.find("mdia") ?: return null
        val inMdia = children(d, mdia.body, mdia.end)
        val mdhd = inMdia.find("mdhd") ?: return null
        val timescale = u32(d, mdhd.body + if (d[mdhd.body].toInt() == 1) 20 else 12)
        val hdlr = inMdia.find("hdlr") ?: return null
        val minf = inMdia.find("minf") ?: return null
        val inMinf = children(d, minf.body, minf.end)
        val header = inMinf.firstOrNull { it.type in setOf("vmhd", "smhd", "nmhd", "sthd") } ?: return null
        val dinf = inMinf.find("dinf") ?: return null
        val stbl = inMinf.find("stbl") ?: return null
        val t = children(d, stbl.body, stbl.end)
        val stsd = t.find("stsd") ?: return null

        val sizes = t.find("stsz")?.let { b ->
            val fixed = u32(d, b.body + 4).toInt()
            val count = u32(d, b.body + 8).toInt()
            IntArray(count) { i -> if (fixed != 0) fixed else u32(d, b.body + 12 + 4 * i).toInt() }
        } ?: return null
        val n = sizes.size
        val durations = LongArray(n).also { out ->
            val b = t.find("stts") ?: return null
            var i = 0
            for (e in 0 until u32(d, b.body + 4).toInt()) {
                val count = u32(d, b.body + 8 + 8 * e).toInt()
                val delta = u32(d, b.body + 12 + 8 * e)
                repeat(count) { if (i < n) out[i++] = delta }
            }
        }
        val ctos = IntArray(n).also { out ->
            val b = t.find("ctts") ?: return@also
            var i = 0
            for (e in 0 until u32(d, b.body + 4).toInt()) {
                val count = u32(d, b.body + 8 + 8 * e).toInt()
                val off = u32(d, b.body + 12 + 8 * e).toInt() // signed in version 1, and the same bits in version 0
                repeat(count) { if (i < n) out[i++] = off }
            }
        }
        val sync = t.find("stss")?.let { b ->
            BooleanArray(n).also { out -> for (e in 0 until u32(d, b.body + 4).toInt()) u32(d, b.body + 8 + 4 * e).toInt().let { if (it in 1..n) out[it - 1] = true } }
        } ?: BooleanArray(n) { true }
        val chunkOffsets: LongArray = t.find("stco")?.let { b -> LongArray(u32(d, b.body + 4).toInt()) { u32(d, b.body + 8 + 4 * it) } }
            ?: t.find("co64")?.let { b -> LongArray(u32(d, b.body + 4).toInt()) { u64(d, b.body + 8 + 8 * it) } }
            ?: return null
        val stsc = t.find("stsc") ?: return null
        val runs = (0 until u32(d, stsc.body + 4).toInt()).map { e -> u32(d, stsc.body + 8 + 12 * e).toInt() to u32(d, stsc.body + 12 + 12 * e).toInt() }
        val offsets = IntArray(n)
        var s = 0
        for (c in chunkOffsets.indices) {
            val perChunk = runs.lastOrNull { it.first <= c + 1 }?.second ?: break
            var off = chunkOffsets[c]
            repeat(perChunk) { if (s < n) { offsets[s] = off.toInt(); off += sizes[s]; s++ } }
        }
        val samples = (0 until n).map { Sample(offsets[it], sizes[it], durations[it], ctos[it], sync[it]) }
            .filter { it.offset >= 0 && it.offset + it.size <= d.size }
        return Track(id, timescale, d.slice(tkhd), d.slice(mdhd), d.slice(hdlr), d.slice(header), d.slice(dinf), d.slice(stsd), samples)
    }

    private class Out {
        var bytes = ByteArray(4096)
        var size = 0
        fun need(n: Int) { if (size + n > bytes.size) bytes = bytes.copyOf(maxOf(bytes.size * 2, size + n)) }
        fun u8(v: Int) { need(1); bytes[size++] = v.toByte() }
        fun u32(v: Long) { need(4); for (k in 3 downTo 0) bytes[size++] = (v shr (8 * k)).toByte() }
        fun u64(v: Long) { u32(v ushr 32); u32(v and 0xffffffffL) }
        fun raw(b: ByteArray, from: Int = 0, len: Int = b.size) { need(len); b.copyInto(bytes, size, from, from + len); size += len }
        fun type(t: String) { for (c in t) u8(c.code) }
        /** A box: its size is filled in once its contents are written. */
        inline fun box(t: String, body: Out.() -> Unit) {
            val at = size
            u32(0); type(t); body()
            val len = (size - at).toLong()
            for (k in 0..3) bytes[at + k] = (len shr (8 * (3 - k))).toByte()
        }
        fun result() = bytes.copyOf(size)
    }

    /** The init file: the tracks and their codecs, no samples. */
    fun init(m: Movie): ByteArray = Out().apply {
        box("ftyp") { type("iso6"); u32(0); type("iso6"); type("isom"); type("iso5"); type("mp41") }
        box("moov") {
            raw(m.mvhd)
            for (t in m.tracks) box("trak") {
                raw(t.tkhd)
                box("mdia") {
                    raw(t.mdhd); raw(t.hdlr)
                    box("minf") {
                        raw(t.mediaHeader); raw(t.dinf)
                        box("stbl") {
                            raw(t.stsd)
                            box("stts") { u32(0); u32(0) }
                            box("stsc") { u32(0); u32(0) }
                            box("stsz") { u32(0); u32(0); u32(0) }
                            box("stco") { u32(0); u32(0) }
                        }
                    }
                }
            }
            box("mvex") { for (t in m.tracks) box("trex") { u32(0); u32(t.id.toLong()); u32(1); u32(0); u32(0); u32(0) } }
        }
    }.result()

    /** One second as a fragment: its samples, with time running on from [baseMs] (where it sits in the broadcast). */
    fun fragment(d: ByteArray, m: Movie, sequence: Int, baseMs: Long): ByteArray {
        fun moof(dataStart: Int): Out = Out().apply {
            box("moof") {
                box("mfhd") { u32(0); u32(sequence.toLong()) }
                var dataAt = dataStart
                for (t in m.tracks) box("traf") {
                    box("tfhd") { u32(0x020000); u32(t.id.toLong()) } // default-base-is-moof
                    box("tfdt") { u32(0x01000000); u64(baseMs * t.timescale / 1000) }
                    val withCto = t.samples.any { it.cto != 0 }
                    box("trun") {
                        val flags = 0x000001 or 0x000100 or 0x000200 or 0x000400 or (if (withCto) 0x000800 else 0)
                        u32(((if (withCto) 0x01000000 else 0) or flags).toLong())
                        u32(t.samples.size.toLong())
                        u32(dataAt.toLong())
                        for (s in t.samples) {
                            u32(s.duration); u32(s.size.toLong())
                            u32(if (s.sync) 0x02000000L else 0x01010000L)
                            if (withCto) u32(s.cto.toLong() and 0xffffffffL)
                        }
                    }
                    dataAt += t.samples.sumOf { it.size }
                }
            }
        }
        val moofSize = moof(0).size // the same size whatever the offsets hold
        val moofBytes = moof(moofSize + 8).result()
        val dataSize = m.tracks.sumOf { t -> t.samples.sumOf { it.size } }
        return Out().apply {
            raw(moofBytes)
            u32((dataSize + 8).toLong()); type("mdat")
            for (t in m.tracks) for (s in t.samples) raw(d, s.offset, s.size)
        }.result()
    }
}
