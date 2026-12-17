/*
 * ************************************************************************
 *  PlaylistHistoryManager.kt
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

package org.videolan.vlc.util

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.core.net.toUri
import org.videolan.medialibrary.MLServiceLocator
import org.videolan.medialibrary.interfaces.Medialibrary
import org.videolan.medialibrary.interfaces.media.MediaWrapper
import org.videolan.medialibrary.media.MediaLibraryItem
import org.videolan.tools.KEY_INCOGNITO
import org.videolan.tools.KEY_PLAYLIST_HISTORY
import org.videolan.tools.PLAYBACK_HISTORY
import org.videolan.vlc.R
import java.io.File

/**
 * Tracks recently played playlists (both Medialibrary [org.videolan.medialibrary.interfaces.media.Playlist]
 * items and external playlist files) in order of most recent playback.
 */
object PlaylistHistoryManager {

    private const val MAX_HISTORY_ENTRIES = 100
    private const val PREFIX_ID = "id:"
    private const val PREFIX_MRL = "mrl:"

    fun recordPlaylist(settings: SharedPreferences, playlistId: Long) {
        if (playlistId <= 0L) return
        recordToken(settings, "$PREFIX_ID$playlistId")
    }

    fun recordPlaylistFile(settings: SharedPreferences, mrl: String?) {
        if (mrl.isNullOrBlank()) return
        recordToken(settings, "$PREFIX_MRL$mrl")
    }

    private fun recordToken(settings: SharedPreferences, token: String) {
        if (settings.getBoolean(KEY_INCOGNITO, false)) return
        if (!settings.getBoolean(PLAYBACK_HISTORY, true)) return
        synchronized(this) {
            val updated = mutableListOf(token)
            parseTokens(settings.getString(KEY_PLAYLIST_HISTORY, null))
                .filterTo(updated) { it != token }
            val trimmed = if (updated.size > MAX_HISTORY_ENTRIES) updated.take(MAX_HISTORY_ENTRIES) else updated
            settings.edit { putString(KEY_PLAYLIST_HISTORY, trimmed.joinToString("\n")) }
        }
    }

    fun removePlaylist(settings: SharedPreferences, playlistId: Long) {
        removeToken(settings, "$PREFIX_ID$playlistId")
    }

    fun removePlaylistFile(settings: SharedPreferences, mrl: String) {
        removeToken(settings, "$PREFIX_MRL$mrl")
    }

    private fun removeToken(settings: SharedPreferences, token: String) {
        synchronized(this) {
            val remaining = parseTokens(settings.getString(KEY_PLAYLIST_HISTORY, null))
                .filter { it != token }
            settings.edit {
                if (remaining.isEmpty()) remove(KEY_PLAYLIST_HISTORY)
                else putString(KEY_PLAYLIST_HISTORY, remaining.joinToString("\n"))
            }
        }
    }

    fun clear(settings: SharedPreferences) {
        synchronized(this) {
            settings.edit { remove(KEY_PLAYLIST_HISTORY) }
        }
    }

    internal fun parseTokens(serialized: String?): List<String> {
        if (serialized.isNullOrBlank()) return emptyList()
        return serialized.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith(PREFIX_ID) || it.startsWith(PREFIX_MRL) }
            .toList()
    }

    /**
     * Resolves stored playlist history entries against [medialibrary] on a background thread.
     * Deleted playlists or missing local playlist files (when [includeMissing] is false) are pruned.
     */
    fun getHistoryItems(
        context: Context,
        medialibrary: Medialibrary,
        settings: SharedPreferences,
        includeMissing: Boolean
    ): List<MediaLibraryItem> {
        if (!settings.getBoolean(PLAYBACK_HISTORY, true)) return emptyList()
        val tokens = synchronized(this) {
            parseTokens(settings.getString(KEY_PLAYLIST_HISTORY, null))
        }
        if (tokens.isEmpty()) return emptyList()

        val validTokens = mutableListOf<String>()
        val result = mutableListOf<MediaLibraryItem>()

        for (token in tokens) {
            when {
                token.startsWith(PREFIX_ID) -> {
                    val id = token.removePrefix(PREFIX_ID).toLongOrNull() ?: continue
                    val playlist = medialibrary.getPlaylist(id, includeMissing, false)
                    if (playlist != null) {
                        playlist.description = context.resources.getQuantityString(
                            R.plurals.media_quantity,
                            playlist.tracksCount,
                            playlist.tracksCount
                        )
                        result.add(playlist)
                        validTokens.add(token)
                    }
                }
                token.startsWith(PREFIX_MRL) -> {
                    val mrl = token.removePrefix(PREFIX_MRL)
                    val uri = mrl.toUri()
                    if (!includeMissing && uri.scheme == "file") {
                        val path = uri.path
                        if (path.isNullOrEmpty() || !File(path).exists()) continue
                    }
                    val media = (medialibrary.getMedia(uri) ?: MLServiceLocator.getAbstractMediaWrapper(uri))?.apply {
                        type = MediaWrapper.TYPE_PLAYLIST
                    }
                    if (media != null) {
                        result.add(media)
                        validTokens.add(token)
                    }
                }
            }
        }

        if (validTokens.size != tokens.size) {
            synchronized(this) {
                settings.edit {
                    if (validTokens.isEmpty()) remove(KEY_PLAYLIST_HISTORY)
                    else putString(KEY_PLAYLIST_HISTORY, validTokens.joinToString("\n"))
                }
            }
        }
        return result
    }
}
