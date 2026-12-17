/*
 * ************************************************************************
 *  HomeViewModel.kt
 * *************************************************************************
 * Copyright © 2026 VLC authors and VideoLAN
 * This program is free software; you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation; either version 2 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the Free Software
 * Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston MA 02110-1301, USA.
 * **************************************************************************
 */

package org.videolan.television.viewmodel

import android.app.Application
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.videolan.medialibrary.interfaces.Medialibrary
import org.videolan.medialibrary.interfaces.media.MediaWrapper
import org.videolan.medialibrary.media.MediaLibraryItem
import org.videolan.resources.util.getFromMl
import org.videolan.tools.PLAYBACK_HISTORY
import org.videolan.tools.Settings
import org.videolan.vlc.util.PlaylistHistoryManager
import javax.inject.Inject

@HiltViewModel
class HomeViewModel @Inject constructor(app: Application) : TvMediaViewModel(app),
    Medialibrary.HistoryCb, Medialibrary.PlaylistsCb {

    private val _videoHistory = MutableStateFlow<List<MediaLibraryItem>?>(null)
    val videoHistory: StateFlow<List<MediaLibraryItem>?> = _videoHistory.asStateFlow()

    private val _playlistHistory = MutableStateFlow<List<MediaLibraryItem>?>(null)
    val playlistHistory: StateFlow<List<MediaLibraryItem>?> = _playlistHistory.asStateFlow()

    private val _streamHistory = MutableStateFlow<List<MediaLibraryItem>?>(null)
    val streamHistory: StateFlow<List<MediaLibraryItem>?> = _streamHistory.asStateFlow()

    private val _videoLoading = MutableStateFlow(true)
    val videoLoading: StateFlow<Boolean> = _videoLoading.asStateFlow()

    private val _playlistLoading = MutableStateFlow(true)
    val playlistLoading: StateFlow<Boolean> = _playlistLoading.asStateFlow()

    private val _streamLoading = MutableStateFlow(true)
    val streamLoading: StateFlow<Boolean> = _streamLoading.asStateFlow()

    var deletingMedia: MediaWrapper? = null

    init {
        val ml = Medialibrary.getInstance()
        ml.addHistoryCb(this)
        ml.addPlaylistCb(this)
    }

    override fun onCleared() {
        val ml = Medialibrary.getInstance()
        ml.removeHistoryCb(this)
        ml.removePlaylistCb(this)
        super.onCleared()
    }

    override fun onHistoryModified() {
        refresh()
    }

    override fun onPlaylistsAdded() {}

    override fun onPlaylistsModified() {
        refreshPlaylists()
    }

    override fun onPlaylistsDeleted() {
        refreshPlaylists()
    }

    fun refresh() = viewModelScope.launch {
        launch { updateVideos() }
        launch { updatePlaylists() }
        launch { updateStreams() }
    }

    fun refreshPlaylists() = viewModelScope.launch {
        updatePlaylists()
    }

    fun refreshStreams() = viewModelScope.launch {
        updateStreams()
    }

    suspend fun updateVideos() {
        if (_videoHistory.value == null) _videoLoading.value = true
        val settings = Settings.getInstance(getContext())
        if (!settings.getBoolean(PLAYBACK_HISTORY, true)) {
            _videoHistory.value = emptyList()
            _videoLoading.value = false
            return
        }
        val items = getContext().getFromMl {
            history(Medialibrary.HISTORY_TYPE_LOCAL)
                ?.filter { it.type == MediaWrapper.TYPE_VIDEO }
                ?: emptyList()
        }
        _videoHistory.value = items
        _videoLoading.value = false
    }

    suspend fun updatePlaylists() {
        if (_playlistHistory.value == null) _playlistLoading.value = true
        val ctx = getContext()
        val settings = Settings.getInstance(ctx)
        if (!settings.getBoolean(PLAYBACK_HISTORY, true)) {
            _playlistHistory.value = emptyList()
            _playlistLoading.value = false
            return
        }
        val items = ctx.getFromMl {
            PlaylistHistoryManager.getHistoryItems(ctx, this, settings, Settings.includeMissing)
        }
        _playlistHistory.value = items
        _playlistLoading.value = false
    }

    suspend fun updateStreams() {
        if (_streamHistory.value == null) _streamLoading.value = true
        val settings = Settings.getInstance(getContext())
        if (!settings.getBoolean(PLAYBACK_HISTORY, true)) {
            _streamHistory.value = emptyList()
            _streamLoading.value = false
            return
        }
        val pendingDeleteId = deletingMedia?.id
        val items = getContext().getFromMl {
            history(Medialibrary.HISTORY_TYPE_NETWORK)
                ?.filter { pendingDeleteId == null || it.id != pendingDeleteId }
                ?: emptyList()
        }
        _streamHistory.value = items
        _streamLoading.value = false
    }

    fun deleteStream() {
        deletingMedia?.let { media ->
            viewModelScope.launch {
                getContext().getFromMl { removeExternalMedia(media.id) }
                deletingMedia = null
                updateStreams()
            }
        }
    }

    fun invalidateStreams(invalidateListener: () -> Unit) {
        viewModelScope.launch {
            _streamHistory.emit(null)
            launch { updateStreams() }
            delay(500)
            invalidateListener()
        }
    }

    fun invalidatePlaylists(invalidateListener: () -> Unit) {
        viewModelScope.launch {
            _playlistHistory.emit(null)
            launch { updatePlaylists() }
            delay(500)
            invalidateListener()
        }
    }
}
