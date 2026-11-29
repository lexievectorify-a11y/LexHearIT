package com.dd3boh.outertune.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dd3boh.outertune.db.MusicDatabase
import com.dd3boh.outertune.db.entities.Album
import com.dd3boh.outertune.db.entities.ArtistEntity
import com.dd3boh.outertune.db.entities.Artist
import com.dd3boh.outertune.db.entities.LocalItem
import com.dd3boh.outertune.db.entities.Playlist
import com.dd3boh.outertune.db.entities.Song
import com.dd3boh.outertune.db.entities.SongEntity
import com.dd3boh.outertune.utils.AudioResolver
import com.dd3boh.outertune.utils.OnlineTrack
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class LocalSearchViewModel @Inject constructor(
    database: MusicDatabase,
) : ViewModel() {
    val query = MutableStateFlow("")
    val filter = MutableStateFlow(LocalFilter.ALL)

    /**
     * Online search results. These are kept in memory only — no Room insert —
     * so the local library and the scanner are completely unaffected.
     */
    private val onlineResults: StateFlow<List<OnlineTrack>> = query.flatMapLatest { q ->
        if (q.isBlank()) {
            flowOf(emptyList<OnlineTrack>())
        } else {
            flow {
                emit(AudioResolver.search(q))
            }.catch {
                emit(emptyList())
            }
        }
    }.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    private val localResult = combine(query, filter) { query, filter ->
        query to filter
    }.flatMapLatest { (query, filter) ->
        if (query.isEmpty()) {
            flowOf(LocalSearchResult("", filter, emptyMap()))
        } else {
            when (filter) {
                LocalFilter.ALL -> combine(
                    database.searchSongs(query, PREVIEW_SIZE),
                    database.searchAlbums(query, PREVIEW_SIZE),
                    database.searchArtists(query, PREVIEW_SIZE),
                    database.searchArtistSongs(query, PREVIEW_SIZE),
                    database.searchPlaylists(query, PREVIEW_SIZE),
                ) { songs, albums, artists, artistSongs, playlists ->
                    val list = songs + albums + artists + artistSongs + playlists
                    list.distinctBy { it.id }
                }
                LocalFilter.SONG -> combine(
                    database.searchSongs(query),
                    database.searchArtistSongs(query),
                ) { songs, artistSongs ->
                    val list = songs + artistSongs
                    list.distinctBy { it.id }
                }
                LocalFilter.ALBUM -> database.searchAlbums(query)
                LocalFilter.ARTIST -> database.searchArtists(query)
                LocalFilter.PLAYLIST -> database.searchPlaylists(query)
                LocalFilter.ONLINE -> flowOf(emptyList<LocalItem>())
            }.map { list ->
                LocalSearchResult(
                    query = query,
                    filter = filter,
                    map = list.groupBy {
                        when (it) {
                            is Song -> LocalFilter.SONG
                            is Album -> LocalFilter.ALBUM
                            is Artist -> LocalFilter.ARTIST
                            is Playlist -> LocalFilter.PLAYLIST
                        }
                    })
            }
        }
    }

    val result: StateFlow<LocalSearchResult> = combine(localResult, onlineResults) { local, online ->
        val map = local.map.toMutableMap()
        val showOnline = local.filter == LocalFilter.ALL || local.filter == LocalFilter.ONLINE
        if (online.isNotEmpty() && showOnline) {
            map[LocalFilter.ONLINE] = online.map { it.toSong() }
        } else {
            map.remove(LocalFilter.ONLINE)
        }
        LocalSearchResult(local.query, local.filter, map)
    }.stateIn(viewModelScope, SharingStarted.Lazily, LocalSearchResult("", filter.value, emptyMap()))

    private fun OnlineTrack.toSong() = Song(
        song = SongEntity(
            id = id,
            title = title,
            duration = duration,
            thumbnailUrl = thumbnailUrl,
            isLocal = false,
            localPath = null,
        ),
        artists = listOf(
            ArtistEntity(id = "YT", name = artist.ifBlank { "YouTube" })
        ),
    )

    companion object {
        const val PREVIEW_SIZE = 3
    }
}

enum class LocalFilter {
    ALL, SONG, ALBUM, ARTIST, PLAYLIST, ONLINE
}

data class LocalSearchResult(
    val query: String,
    val filter: LocalFilter,
    val map: Map<LocalFilter, List<LocalItem>>,
)
