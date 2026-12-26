package com.nuvio.app.features.asafnuvio

import com.nuvio.app.features.asafnuvio.HomeTypeFilter.Kind
import com.nuvio.app.features.collection.Collection
import com.nuvio.app.features.collection.CollectionCatalogSource
import com.nuvio.app.features.collection.CollectionFolder
import com.nuvio.app.features.collection.CollectionSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HomeTypeFilterTest {
    private fun addon(type: String, id: String) = CollectionSource(addonId = "a", type = type, catalogId = id)
    private val mixed = CollectionFolder("mixed", "Mixed", sources = listOf(addon("movie", "m"), addon("series", "s")))
    private val films = CollectionFolder("films", "Films", catalogSources = listOf(CollectionCatalogSource("a", "movie", "old")))
    private val anime = CollectionFolder("anime", "Anime", sources = listOf(addon("anime", "x")))
    private val all = Collection("c", "C", folders = listOf(mixed, films, anime))

    @Test
    fun `a type keeps its folders and only its rows`() {
        val movies = HomeTypeFilter.only(all, Kind.MOVIES)!!
        assertEquals(listOf("mixed", "films"), movies.folders.map { it.id })
        assertEquals(listOf("m", "old"), movies.folders.flatMap { it.resolvedSources }.map { it.catalogId })
        assertEquals(listOf("mixed"), HomeTypeFilter.only(all, Kind.SERIES)!!.folders.map { it.id })
        assertNull(HomeTypeFilter.only(all.copy(folders = listOf(anime)), Kind.MOVIES))
    }

    @Test
    fun `the id of a cut collection leads back to the whole one`() {
        assertEquals("c" to Kind.SERIES, HomeTypeFilter.split(HomeTypeFilter.only(all, Kind.SERIES)!!.id))
        assertEquals("c" to null, HomeTypeFilter.split("c"))
    }

    @Test
    fun `lists of films and of series are told apart by their media type`() {
        val tv = CollectionSource(provider = "tmdb", mediaType = "TV")
        val film = CollectionSource(provider = "tmdb", mediaType = "MOVIE")
        assertTrue(HomeTypeFilter.holds(tv, Kind.SERIES) && !HomeTypeFilter.holds(tv, Kind.MOVIES))
        assertTrue(HomeTypeFilter.holds(film, Kind.MOVIES) && !HomeTypeFilter.holds(film, Kind.SERIES))
    }

    @Test
    fun `the choice shows only where there are both`() {
        assertTrue(HomeTypeFilter.offered(listOf(all)))
        assertFalse(HomeTypeFilter.offered(listOf(all.copy(folders = listOf(films, anime)))))
    }
}
