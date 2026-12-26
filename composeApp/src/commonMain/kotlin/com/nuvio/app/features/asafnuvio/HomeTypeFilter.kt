package com.nuvio.app.features.asafnuvio

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.Chip
import com.nuvio.app.features.collection.Collection
import com.nuvio.app.features.collection.CollectionSource
import com.nuvio.app.features.collection.TmdbCollectionMediaType
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.library_type_all
import nuvio.composeapp.generated.resources.live_tv_on_demand_movies
import nuvio.composeapp.generated.resources.live_tv_on_demand_series
import org.jetbrains.compose.resources.stringResource

/**
 * Movies apart from series on Home (Asaf, 2026-12-25), the phone's version of the TV app's two menu pages: three choices
 * at the top of the rows. With one chosen, a collection keeps only the folders that hold its type, and a folder opened
 * from there shows only its rows of that type, which its id says ([split], read by CollectionRepository.getCollection).
 */
object HomeTypeFilter {
    enum class Kind(val id: String) { MOVIES("movies"), SERIES("series") }

    private const val ONLY = "~asafnuvio.only."

    fun split(collectionId: String): Pair<String, Kind?> {
        val kind = Kind.entries.firstOrNull { collectionId.endsWith(ONLY + it.id) } ?: return collectionId to null
        return collectionId.removeSuffix(ONLY + kind.id) to kind
    }

    /** The anime lists hold films and series together, and channels are neither: they show under "All" only. */
    fun holdsType(type: String?, kind: Kind): Boolean = type?.lowercase() == if (kind == Kind.MOVIES) "movie" else "series"

    fun holds(source: CollectionSource, kind: Kind): Boolean = when {
        source.isTmdb || source.isTrakt ->
            (TmdbCollectionMediaType.fromString(source.mediaType) == TmdbCollectionMediaType.TV) == (kind == Kind.SERIES)
        else -> holdsType(source.type, kind)
    }

    /** The collection with only its folders, and their rows, of one type; null when nothing is left. */
    fun only(collection: Collection, kind: Kind): Collection? {
        val folders = collection.folders.mapNotNull { folder ->
            val sources = folder.resolvedSources.filter { holds(it, kind) }
            if (sources.isEmpty()) null else folder.copy(sources = sources, catalogSources = emptyList())
        }
        return if (folders.isEmpty()) null else collection.copy(id = collection.id + ONLY + kind.id, folders = folders)
    }

    /** The choice is offered only where it divides something. */
    fun offered(collections: List<Collection>): Boolean = Kind.entries.all { kind ->
        collections.any { c -> c.folders.any { f -> f.resolvedSources.any { holds(it, kind) } } }
    }
}

@Composable
internal fun HomeTypeChips(
    selected: HomeTypeFilter.Kind?,
    onSelect: (HomeTypeFilter.Kind?) -> Unit,
    sectionPadding: Dp,
) {
    Row(
        modifier = Modifier
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = sectionPadding)
            .padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Chip(stringResource(Res.string.library_type_all), selected == null, { onSelect(null) })
        Chip(stringResource(Res.string.live_tv_on_demand_movies), selected == HomeTypeFilter.Kind.MOVIES, { onSelect(HomeTypeFilter.Kind.MOVIES) })
        Chip(stringResource(Res.string.live_tv_on_demand_series), selected == HomeTypeFilter.Kind.SERIES, { onSelect(HomeTypeFilter.Kind.SERIES) })
    }
}
