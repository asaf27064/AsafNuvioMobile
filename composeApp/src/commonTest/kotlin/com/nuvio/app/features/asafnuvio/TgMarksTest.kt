package com.nuvio.app.features.asafnuvio

import com.nuvio.app.features.telegram.TgMarks
import kotlin.test.assertEquals
import kotlin.test.Test

class TgMarksTest {
    private val both = "${TgMarks.DUBBED} · ${TgMarks.SUBTITLED}"

    @Test
    fun dubbedAndSubtitledFilesAreMarked() {
        assertEquals(TgMarks.DUBBED, TgMarks.of("שרק.מדובב.1080p.mp4", ""))
        assertEquals(TgMarks.DUBBED, TgMarks.of("Shrek.2001.HebDub.1080p.mkv", ""))
        assertEquals(TgMarks.SUBTITLED, TgMarks.of("Dune.2021.mkv", "חולית\nתרגום מובנה"))
        assertEquals(TgMarks.SUBTITLED, TgMarks.of("חולית ת.מ 1080p.mp4", ""))
        assertEquals(TgMarks.SUBTITLED, TgMarks.of("Dune.2021.HebSub.mkv", ""))
        assertEquals(both, TgMarks.of("שרק מדובב.mp4", "תרגום מובנה"))
    }

    @Test
    fun otherFilesAreNot() {
        assertEquals("", TgMarks.of("Dune.2021.1080p.mkv", "חולית"))
        assertEquals("", TgMarks.of("חולית לא מדובב.mp4", "ללא תרגום מובנה"))
        assertEquals("", TgMarks.of("Dune.2021.Dubbed.mkv", ""))
        assertEquals("", TgMarks.of("", "חולית\n2021\nאיכות 1080p\nסרטים מדובבים ועם תרגום מובנה בערוץ"))
    }
}
