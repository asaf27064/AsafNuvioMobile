package com.nuvio.app.features.asafnuvio

import com.nuvio.app.features.streams.StreamBehaviorHints
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.telegram.TelegramStreams
import kotlin.test.Test
import kotlin.test.assertEquals

class SiblingTitleTest {
    private fun file(name: String, addon: String = "a") =
        StreamItem(name = name, addonName = addon, addonId = addon, behaviorHints = StreamBehaviorHints(filename = "$name.mkv"))

    private fun left(titles: Set<String>, vararg names: String) = SiblingTitle.stepBack(names.toList(), titles) { file(it) }

    private val gumball = setOf("The Amazing World of Gumball", "העולם המדהים של גאמבול")
    private val sister = "The.Wonderfully.Weird.World.of.Gumball.S01E01.1080p.WEB-DL"
    private val show = "The.Amazing.World.of.Gumball.S01E01.720p.WEB-DL"

    @Test
    fun `a sister show is not the best link while the show itself is there`() {
        assertEquals(listOf(show), left(gumball, sister, show))
        assertEquals(listOf(sister, sister), left(gumball, sister, sister))
        assertEquals(listOf(show, "S01E01.1080p"), left(gumball, sister, show, "S01E01.1080p"))
        assertEquals(listOf(sister, show), left(emptySet(), sister, show))
        assertEquals(listOf(sister, show), left(setOf("העולם המדהים של גאמבול"), sister, show))
    }

    @Test
    fun `a Telegram file is not judged`() {
        val items = listOf(file(sister, TelegramStreams.ADDON_ID), file(show))
        assertEquals(items, SiblingTitle.stepBack(items, gumball) { it })
    }

    @Test
    fun `a dub the viewer listens to may carry another name`() {
        val names = listOf("Harry.Potter.a.lecole.des.sorciers.2001.1080p", "Harry.Potter.and.the.Philosophers.Stone.2001.1080p")
        val titles = setOf("Harry Potter and the Philosopher's Stone")
        val languages = { name: String -> if ("lecole" in name) setOf("fr") else emptySet() }
        assertEquals(names, SiblingTitle.stepBack(names, titles, setOf("fr"), languages) { file(it) })
        assertEquals(names.drop(1), SiblingTitle.stepBack(names, titles, emptySet(), languages) { file(it) })
    }

    @Test
    fun `other ways to write the title stay`() {
        fun stays(title: String, vararg names: String) = assertEquals(names.toList(), left(setOf(title), *names), title)
        stays("The Office", "The.Office.S01E01.1080p", "The.Office.US.S01E01.1080p")
        stays("Marvel's Daredevil", "Daredevil.S01E01.1080p", "Marvels.Daredevil.S01E01.1080p")
        stays("Game of Thrones", "GOT.S01E01.1080p", "Game.of.Thrones.S01E01.1080p")
        stays("Law & Order", "Law.and.Order.S01E01.1080p", "Law.Order.S01E01.1080p")
        stays("Spider-Man: No Way Home", "Spiderman.No.Way.Home.2021.1080p", "Spider-Man.No.Way.Home.2021.1080p")
        stays("Pokémon", "Pokemon.S01E01.1080p", "Pokémon.S01E01.1080p")
        stays("S.W.A.T.", "S.W.A.T.S01E01.1080p", "SWAT.S01E01.1080p")
    }

    @Test
    fun `the names come from the English answer and its other names`() {
        val answer = """{"id":1,"name":"The Amazing World of Gumball","original_name":"The Amazing World of Gumball",
            "alternative_titles":{"results":[{"iso_3166_1":"FR","title":"Le Monde incroyable de Gumball","type":""},
            {"iso_3166_1":"US","title":"The Wonderfully Weird World of Gumball","type":"season 7"}]}}"""
        assertEquals(setOf("The Amazing World of Gumball", "Le Monde incroyable de Gumball"), KnownTitles.parse(answer))
        assertEquals(setOf("Up"), KnownTitles.parse("""{"title":"Up","original_title":"Up","alternative_titles":{"titles":[]}}"""))
        assertEquals(emptySet(), KnownTitles.parse("""{"success":false}"""))
    }
}
