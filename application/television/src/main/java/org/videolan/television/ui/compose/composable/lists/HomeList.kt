/*
 * ************************************************************************
 *  HomeList.kt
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

package org.videolan.television.ui.compose.composable.lists

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.videolan.medialibrary.interfaces.media.MediaWrapper
import org.videolan.medialibrary.interfaces.media.Playlist
import org.videolan.medialibrary.media.MediaLibraryItem
import org.videolan.medialibrary.stubs.StubMediaWrapper
import org.videolan.medialibrary.stubs.StubPlaylist
import org.videolan.television.R
import org.videolan.television.ui.MediaInfoActivity
import org.videolan.television.ui.TvUtil
import org.videolan.television.ui.compose.composable.components.ContentLine
import org.videolan.television.ui.compose.composable.components.CtxClickListenerEffect
import org.videolan.television.ui.compose.composable.components.InvalidationComposable
import org.videolan.television.ui.compose.utils.TvContentLineBringIntoViewSpec
import org.videolan.television.ui.compose.utils.VlcPreview
import org.videolan.television.util.showParent
import org.videolan.television.viewmodel.HomeViewModel
import org.videolan.television.viewmodel.MainActivityViewModel
import org.videolan.television.viewmodel.SnackbarContent
import org.videolan.tools.Settings
import org.videolan.tools.copy
import org.videolan.vlc.gui.dialogs.ConfirmDeleteDialog
import org.videolan.vlc.gui.dialogs.RenameDialog
import org.videolan.vlc.gui.dialogs.SavePlaylistDialog
import org.videolan.vlc.gui.helpers.UiTools
import org.videolan.vlc.gui.helpers.UiTools.addToPlaylist
import org.videolan.vlc.media.MediaUtils
import org.videolan.vlc.util.ContextOption.CTX_ADD_TO_PLAYLIST
import org.videolan.vlc.util.ContextOption.CTX_APPEND
import org.videolan.vlc.util.ContextOption.CTX_COPY
import org.videolan.vlc.util.ContextOption.CTX_DELETE
import org.videolan.vlc.util.ContextOption.CTX_FAV_ADD
import org.videolan.vlc.util.ContextOption.CTX_FAV_REMOVE
import org.videolan.vlc.util.ContextOption.CTX_GO_TO_FOLDER
import org.videolan.vlc.util.ContextOption.CTX_INFORMATION
import org.videolan.vlc.util.ContextOption.CTX_PLAY
import org.videolan.vlc.util.ContextOption.CTX_PLAY_AS_AUDIO
import org.videolan.vlc.util.ContextOption.CTX_PLAY_NEXT
import org.videolan.vlc.util.ContextOption.CTX_PLAY_SHUFFLE
import org.videolan.vlc.util.ContextOption.CTX_RENAME
import org.videolan.vlc.util.MediaListEntry
import org.videolan.vlc.util.PlaylistHistoryManager

@Composable
fun HomeScreen(
    onFocusExit: () -> Unit,
    onFocusEnter: () -> Unit,
    viewModel: HomeViewModel? = if (LocalInspectionMode.current) null else hiltViewModel(),
    mainViewModel: MainActivityViewModel? = if (LocalInspectionMode.current) null else hiltViewModel()
) {
    val coroutineScope = rememberCoroutineScope()
    val activity = LocalActivity.current

    // Reload whenever returning to Home, as playback changes history
    LifecycleResumeEffect(viewModel) {
        viewModel?.refresh()
        onPauseOrDispose { }
    }

    val videoHistory by viewModel?.videoHistory?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(null) }
    val playlistHistory by viewModel?.playlistHistory?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(null) }
    val streamHistory by viewModel?.streamHistory?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(null) }
    val videoLoading by viewModel?.videoLoading?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(false) }
    val playlistLoading by viewModel?.playlistLoading?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(false) }
    val streamLoading by viewModel?.streamLoading?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(false) }
    val invalidateEntry by mainViewModel?.invalidateMediaListEntry?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(null) }

    val showSnackbar: (String) -> Unit = {
        mainViewModel?.showSnackbar(SnackbarContent(it))
    }

    CtxClickListenerEffect(mainViewModel, MediaListEntry.HISTORY) { item, _, ctxMenuItem ->
        when (ctxMenuItem.id) {
            CTX_PLAY -> MediaUtils.openMedia(activity, item as MediaWrapper)
            CTX_APPEND -> MediaUtils.appendMedia(activity!!, item.tracks, showSnackbar)
            CTX_PLAY_NEXT -> MediaUtils.insertNext(activity, item.tracks, showSnackbar)
            CTX_INFORMATION -> MediaInfoActivity.start(activity!!, item.id, item.itemType)
            CTX_ADD_TO_PLAYLIST -> (activity as FragmentActivity).addToPlaylist(item.tracks, SavePlaylistDialog.KEY_NEW_TRACKS)
            CTX_GO_TO_FOLDER -> (activity as FragmentActivity).showParent(item as MediaWrapper)
            else -> {}
        }
    }

    CtxClickListenerEffect(mainViewModel, MediaListEntry.ALL_PLAYLISTS) { item, _, ctxMenuItem ->
        val settings = activity?.let { Settings.getInstance(it) }
        when (item) {
            is Playlist -> when (ctxMenuItem.id) {
                CTX_PLAY -> MediaUtils.playTracks(activity!!, item, 0)
                CTX_PLAY_SHUFFLE -> TvUtil.playShuffled(activity!!, item)
                CTX_APPEND -> {
                    settings?.let { PlaylistHistoryManager.recordPlaylist(it, item.id) }
                    MediaUtils.appendMedia(activity!!, item.tracks, showSnackbar)
                    viewModel?.refreshPlaylists()
                }
                CTX_PLAY_NEXT -> {
                    settings?.let { PlaylistHistoryManager.recordPlaylist(it, item.id) }
                    MediaUtils.insertNext(activity, item.tracks, showSnackbar)
                    viewModel?.refreshPlaylists()
                }
                CTX_PLAY_AS_AUDIO -> coroutineScope.launch(Dispatchers.IO) {
                    settings?.let { PlaylistHistoryManager.recordPlaylist(it, item.id) }
                    item.tracks?.let { trackArray ->
                        MediaUtils.openList(activity, trackArray.map {
                            it.addFlags(MediaWrapper.MEDIA_FORCE_AUDIO)
                            it
                        }.toList(), 0)
                    }
                }
                CTX_INFORMATION -> MediaInfoActivity.start(activity!!, item.id, item.itemType)
                CTX_ADD_TO_PLAYLIST -> (activity as FragmentActivity).addToPlaylist(item.tracks, SavePlaylistDialog.KEY_NEW_TRACKS)
                CTX_FAV_ADD, CTX_FAV_REMOVE -> coroutineScope.launch {
                    withContext(Dispatchers.IO) { item.isFavorite = ctxMenuItem.id == CTX_FAV_ADD }
                    viewModel?.refreshPlaylists()
                }
                CTX_RENAME -> RenameDialog.newInstance(item).show((activity as FragmentActivity).supportFragmentManager, RenameDialog::class.simpleName)
                CTX_DELETE -> ConfirmDeleteDialog.newInstance(arrayListOf(item)).show((activity as FragmentActivity).supportFragmentManager, ConfirmDeleteDialog::class.simpleName)
                else -> {}
            }
            is MediaWrapper -> when (ctxMenuItem.id) {
                CTX_PLAY -> MediaUtils.openMedia(activity, item)
                CTX_APPEND -> MediaUtils.appendMedia(activity!!, item.tracks, showSnackbar)
                CTX_PLAY_NEXT -> MediaUtils.insertNext(activity, item.tracks, showSnackbar)
                CTX_INFORMATION -> MediaInfoActivity.start(activity!!, item.id, item.itemType)
                CTX_ADD_TO_PLAYLIST -> (activity as FragmentActivity).addToPlaylist(item.tracks, SavePlaylistDialog.KEY_NEW_TRACKS)
                CTX_GO_TO_FOLDER -> (activity as FragmentActivity).showParent(item)
                CTX_DELETE -> ConfirmDeleteDialog.newInstance(arrayListOf(item)).show((activity as FragmentActivity).supportFragmentManager, ConfirmDeleteDialog::class.simpleName)
                else -> {}
            }
        }
    }

    CtxClickListenerEffect(mainViewModel, MediaListEntry.STREAMS) { item, _, ctxMenuItem ->
        when (ctxMenuItem.id) {
            CTX_PLAY -> MediaUtils.openMedia(activity, item as MediaWrapper)
            CTX_APPEND -> MediaUtils.appendMedia(activity!!, item.tracks, showSnackbar)
            CTX_ADD_TO_PLAYLIST -> (activity as FragmentActivity).addToPlaylist(item.tracks, SavePlaylistDialog.KEY_NEW_TRACKS)
            CTX_RENAME -> RenameDialog.newInstance(item).show((activity as FragmentActivity).supportFragmentManager, RenameDialog::class.simpleName)
            CTX_COPY -> {
                activity!!.copy(item.title, (item as MediaWrapper).location)
                mainViewModel?.showSnackbar(SnackbarContent(activity.resources.getString(R.string.url_copied_to_clipboard)))
            }
            CTX_DELETE -> {
                viewModel?.deletingMedia = item as MediaWrapper
                UiTools.snackerWithCancel(activity!!, activity.getString(org.videolan.vlc.R.string.stream_deleted), action = { viewModel?.deleteStream() }) {
                    viewModel?.deletingMedia = null
                    coroutineScope.launch { viewModel?.updateStreams() }
                }
                coroutineScope.launch { viewModel?.updateStreams() }
            }
            else -> {}
        }
    }

    HomeScreenContent(
        videoHistory = videoHistory,
        playlistHistory = playlistHistory,
        streamHistory = streamHistory,
        videoLoading = videoLoading,
        playlistLoading = playlistLoading,
        streamLoading = streamLoading,
        invalidateEntry = invalidateEntry,
        onFocusExit = onFocusExit,
        onRefreshDone = { mainViewModel?.invalidationDone() },
        onInvalidatePlaylists = { callback -> viewModel?.invalidatePlaylists(callback) },
        onInvalidateStreams = { callback -> viewModel?.invalidateStreams(callback) },
        onItemClick = { item, _ -> TvUtil.openMedia(activity as FragmentActivity, item) }
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreenContent(
    videoHistory: List<MediaLibraryItem>?,
    playlistHistory: List<MediaLibraryItem>?,
    streamHistory: List<MediaLibraryItem>?,
    videoLoading: Boolean,
    playlistLoading: Boolean,
    streamLoading: Boolean,
    invalidateEntry: MediaListEntry?,
    onFocusExit: () -> Unit,
    onRefreshDone: () -> Unit,
    onInvalidatePlaylists: (() -> Unit) -> Unit,
    onInvalidateStreams: (() -> Unit) -> Unit,
    onItemClick: (MediaLibraryItem, Int) -> Unit
) {
    CompositionLocalProvider(LocalBringIntoViewSpec provides TvContentLineBringIntoViewSpec) {
        Column(
            modifier = Modifier
                .focusProperties {
                    onExit = { onFocusExit() }
                }
                .verticalScroll(rememberScrollState())
                .padding(bottom = 96.dp)
                .focusGroup()
        ) {
            ContentLine(
                items = videoHistory,
                entry = MediaListEntry.HISTORY,
                historyLoading = videoLoading,
                text = R.string.video,
                titleFocusable = false,
                emptyText = org.videolan.vlc.R.string.nohistory,
                onItemClick = { index -> videoHistory?.getOrNull(index)?.let { onItemClick(it, index) } }
            )

            InvalidationComposable(playlistHistory) { invalidate ->
                if (invalidateEntry in arrayOf(MediaListEntry.ALL_PLAYLISTS, MediaListEntry.AUDIO_PLAYLISTS, MediaListEntry.VIDEO_PLAYLISTS)) {
                    onInvalidatePlaylists { invalidate() }
                    onRefreshDone()
                }
                ContentLine(
                    items = playlistHistory,
                    entry = MediaListEntry.ALL_PLAYLISTS,
                    historyLoading = playlistLoading,
                    text = R.string.playlists,
                    titleFocusable = false,
                    emptyText = org.videolan.vlc.R.string.nohistory,
                    onItemClick = { index -> playlistHistory?.getOrNull(index)?.let { onItemClick(it, index) } }
                )
            }

            InvalidationComposable(streamHistory) { invalidate ->
                if (invalidateEntry == MediaListEntry.STREAMS) {
                    onInvalidateStreams { invalidate() }
                    onRefreshDone()
                }
                ContentLine(
                    items = streamHistory,
                    entry = MediaListEntry.STREAMS,
                    historyLoading = streamLoading,
                    text = R.string.streams,
                    titleFocusable = false,
                    emptyText = org.videolan.vlc.R.string.nohistory,
                    onItemClick = { index -> streamHistory?.getOrNull(index)?.let { onItemClick(it, index) } }
                )
            }
        }
    }
}

@Preview(device = "id:tv_1080p")
@Composable
private fun HomeScreenPreview() {
    val videos = (1..4).map { i ->
        StubMediaWrapper(i.toLong(), "file://video$i.mp4", 0, 0f, 1000, MediaWrapper.TYPE_VIDEO, "Video $i", "video$i.mp4", 0, 0, "", "", 0, "", "", 0, 0, "", 0, 0, 0, 0, 0, 0, false, false, 0, true, 0)
    }
    val playlists = (1..3).map { i ->
        StubPlaylist(i.toLong(), "Playlist $i", 5, 300000L, 0, 5, 0, 0, false)
    }
    val streams = (1..3).map { i ->
        StubMediaWrapper(i.toLong() + 10, "https://stream$i.example.com/live.m3u8", 0, 0f, 0, MediaWrapper.TYPE_STREAM, "Stream $i", "live.m3u8", 0, 0, "", "", 0, "", "", 0, 0, "", 0, 0, 0, 0, 0, 0, false, false, 0, true, 0)
    }
    VlcPreview {
        HomeScreenContent(
            videoHistory = videos,
            playlistHistory = playlists,
            streamHistory = streams,
            videoLoading = false,
            playlistLoading = false,
            streamLoading = false,
            invalidateEntry = null,
            onFocusExit = {},
            onRefreshDone = {},
            onInvalidatePlaylists = {},
            onInvalidateStreams = {},
            onItemClick = { _, _ -> }
        )
    }
}

@Preview(device = "id:tv_1080p")
@Composable
private fun HomeScreenEmptyPreview() {
    VlcPreview {
        HomeScreenContent(
            videoHistory = emptyList(),
            playlistHistory = emptyList(),
            streamHistory = emptyList(),
            videoLoading = false,
            playlistLoading = false,
            streamLoading = false,
            invalidateEntry = null,
            onFocusExit = {},
            onRefreshDone = {},
            onInvalidatePlaylists = {},
            onInvalidateStreams = {},
            onItemClick = { _, _ -> }
        )
    }
}
