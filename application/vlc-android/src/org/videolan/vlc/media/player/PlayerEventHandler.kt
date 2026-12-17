/*
 * ************************************************************************
 *  PlayerEventHandler.kt
 * *************************************************************************
 * Copyright © 2026 VLC authors and VideoLAN
 * Author: Nicolas POMEPUY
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
 *
 *
 */

package org.videolan.vlc.media.player

import android.content.SharedPreferences
import android.util.Log
import android.widget.Toast
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.util.AndroidUtil
import org.videolan.medialibrary.interfaces.Medialibrary
import org.videolan.medialibrary.interfaces.media.MediaWrapper
import org.videolan.resources.AndroidDevices
import org.videolan.tools.KEY_ALWAYS_FAST_SEEK
import org.videolan.vlc.BuildConfig
import org.videolan.vlc.PlaybackService
import org.videolan.vlc.R
import org.videolan.vlc.media.MediaPlayerEventListener
import org.videolan.vlc.media.PlaybackServiceCallback
import org.videolan.vlc.media.PlayerController
import org.videolan.vlc.media.PlaylistManager
import org.videolan.vlc.media.PlaylistOrchestrator
import org.videolan.vlc.util.isSchemeFD
import org.videolan.vlc.util.isSchemeFile
import org.videolan.vlc.util.isSchemeNetwork
import org.videolan.vlc.util.isSchemeStreaming
import org.videolan.vlc.util.setResumeProgram
import org.videolan.vlc.util.updateNextProgramAfterThumbnailGeneration

/**
 * Encapsulates [IMedia.EventListener] and [MediaPlayerEventListener] handling for media player events.
 */
class PlayerEventHandler(
    private val service: PlaybackServiceCallback,
    private val playlistManager: PlaylistOrchestrator,
    private val player: PlayerController,
    private val medialibrary: Medialibrary,
    private val settings: SharedPreferences
) : IMedia.EventListener, MediaPlayerEventListener {

    private var lastTimeMetaSaved = 0L
    private var retryCount = 0
    private var retryMediaLocation: String? = null
    private var retryJob: Job? = null
    private var playingStartTimestamp = 0L
    private var lastValidStreamTime = 0L
    private var lastValidStreamLength = 0L
    private var lastValidStreamPosition = 0f

    companion object {
        internal const val MAX_STREAM_RETRIES = 3
        internal val RETRY_DELAYS_MS = longArrayOf(1500L, 3000L, 5000L)
        internal const val STABLE_PLAYBACK_RESET_MS = 5000L
    }

    fun cancelRetry(resetCounter: Boolean = true) {
        retryJob?.cancel()
        retryJob = null
        if (resetCounter) {
            retryCount = 0
            retryMediaLocation = null
            playingStartTimestamp = 0L
            lastValidStreamTime = 0L
            lastValidStreamLength = 0L
            lastValidStreamPosition = 0f
        }
    }

    internal fun isRetryableStream(mw: MediaWrapper?): Boolean {
        if (mw == null || playlistManager.isBenchmark) return false
        val scheme = mw.uri.scheme
        if (scheme == "missing" || scheme == "content" || scheme.isSchemeFD()) return false
        return mw.type == MediaWrapper.TYPE_STREAM ||
            isSchemeStreaming(scheme) ||
            scheme.isSchemeNetwork() ||
            !scheme.isSchemeFile()
    }

    private fun tryScheduleStreamRetry(mw: MediaWrapper): Boolean {
        val location = mw.location
        if (retryMediaLocation != location) {
            retryMediaLocation = location
            retryCount = 0
        }
        if (retryCount >= MAX_STREAM_RETRIES) return false

        val attempt = ++retryCount
        val delayMs = RETRY_DELAYS_MS[(attempt - 1).coerceAtMost(RETRY_DELAYS_MS.lastIndex)]
        playingStartTimestamp = 0L
        val resumeTime = if (lastValidStreamLength > 0L && lastValidStreamTime > 0L) lastValidStreamTime else 0L
        val targetIndex = playlistManager.currentIndex

        Log.w("VLC/PlayerEventHandler", "Stream interrupted ($location), scheduling retry $attempt/$MAX_STREAM_RETRIES in ${delayMs}ms")
        service.showToast(
            service.getString(R.string.stream_retry_toast, attempt, MAX_STREAM_RETRIES),
            Toast.LENGTH_SHORT,
            false
        )

        retryJob?.cancel()
        retryJob = playlistManager.launch {
            delay(delayMs)
            val current = playlistManager.getCurrentMedia()
            if (current == null || playlistManager.currentIndex != targetIndex || current.location != location) {
                return@launch
            }
            current.removeFlags(MediaWrapper.MEDIA_FROM_START)
            if (resumeTime > 0L) {
                playlistManager.savedTime = resumeTime
            }
            playlistManager.playIndex(targetIndex, forceResume = true)
        }
        return true
    }

    override fun onEvent(event: IMedia.Event) {
        var update = true
        when (event.type) {
            IMedia.Event.MetaChanged -> {
                if (playlistManager.parsed && player.updateCurrentMeta(event.metaId, playlistManager.getCurrentMedia())) {
                    service.onMediaListChanged()
                }
                if (BuildConfig.DEBUG) Log.i("VLC/PlayerEventHandler", "Media.Event.MetaChanged: ${event.metaId}")
            }
            IMedia.Event.ParsedChanged -> {
                if (BuildConfig.DEBUG) Log.i("VLC/PlayerEventHandler", "Media.Event.ParsedChanged")
                player.updateCurrentMeta(-1, playlistManager.getCurrentMedia())
                playlistManager.parsed = true
            }
            else -> update = false
        }
        if (update) {
            service.onMediaEvent(event)
            if (playlistManager.parsed) {
                service.notifyTrackChanged()
                service.showNotification()
            }
        }
    }

    override suspend fun onEvent(event: MediaPlayer.Event) {
        when (event.type) {
            MediaPlayer.Event.Playing -> {
                val rawMedia = playlistManager.getCurrentMedia()
                if (rawMedia != null) {
                    if (retryMediaLocation != rawMedia.location) {
                        retryMediaLocation = rawMedia.location
                        retryCount = 0
                        lastValidStreamTime = 0L
                        lastValidStreamLength = 0L
                        lastValidStreamPosition = 0f
                    }
                    if (playingStartTimestamp == 0L) {
                        playingStartTimestamp = System.currentTimeMillis()
                    }
                    val len = player.getLength()
                    if (len > 0L) lastValidStreamLength = len
                }
                val mw: MediaWrapper? = withContext(Dispatchers.IO) {
                    playlistManager.getCurrentMedia()?.let { media ->
                        medialibrary.findMedia(media).apply {
                            if (type == -1) type = media.type
                        }
                    }
                }
                if (mw == null) return
                if (playlistManager.newMedia) {
                    playlistManager.loadMediaMeta(mw)
                    mw.length = player.getLength()
                    playlistManager.saveMediaList()
                    playlistManager.savePosition()
                    playlistManager.saveCurrentMedia()
                    playlistManager.newMedia = false
                    if (player.hasRenderer || (!player.isVideoPlaying() && (mw.hasFlag(MediaWrapper.MEDIA_FORCE_AUDIO) || !player.canSwitchToVideo()))) {
                        PlaylistManager.showAudioPlayer.value = true
                    }
                    playlistManager.savePlaycount(mw)
                    if (mw.title == mw.fileName || (mw.type == MediaWrapper.TYPE_STREAM && (mw.title != player.mediaplayer.media?.getMeta(IMedia.Meta.Title, true) || mw.artistName != player.mediaplayer.media?.getMeta(IMedia.Meta.Artist, true)))) {
                        refreshTrackMeta(mw)
                    }
                }
                PlaylistManager.playingState.value = true
            }
            MediaPlayer.Event.EndReached -> {
                if (playlistManager.stopAfter == playlistManager.currentIndex) {
                    playlistManager.clearABRepeat()
                    playlistManager.getCurrentMedia()?.addFlags(MediaWrapper.MEDIA_FROM_START)
                    if (playlistManager.currentIndex != playlistManager.nextIndex) {
                        playlistManager.endReachedFor = playlistManager.getCurrentMedia()?.uri.toString()
                        playlistManager.saveMediaMeta(true)
                        if (playlistManager.isBenchmark) player.setPreviousStats()
                        if (playlistManager.nextIndex == -1) playlistManager.savePosition(reset = true)
                    }
                    if (BuildConfig.DEBUG) Log.d("AUDIO_STOP_AFTER", "reset")
                    playlistManager.stopAfter = -1
                    playlistManager.stop()
                } else {
                    val mediaBeforeExpand = playlistManager.getCurrentMedia()
                    if (playlistManager.isBenchmark) player.setCurrentStats()
                    playlistManager.determinePrevAndNextIndices(true)
                    val expanded = playlistManager.getCurrentMedia() !== mediaBeforeExpand

                    if (!expanded && mediaBeforeExpand != null && isRetryableStream(mediaBeforeExpand) && playingStartTimestamp > 0L) {
                        val knownLength = maxOf(lastValidStreamLength, player.getLength(), mediaBeforeExpand.length)
                        val isLiveStreamDisconnect = knownLength <= 0L
                        val isPrematureStreamDrop = knownLength > 30_000L &&
                            lastValidStreamTime > 0L &&
                            lastValidStreamTime < knownLength - 15_000L &&
                            (lastValidStreamPosition <= 0f || lastValidStreamPosition < 0.97f)
                        if ((isLiveStreamDisconnect || isPrematureStreamDrop) && tryScheduleStreamRetry(mediaBeforeExpand)) {
                            return
                        }
                    }

                    cancelRetry()
                    playlistManager.clearABRepeat()
                    playlistManager.getCurrentMedia()?.addFlags(MediaWrapper.MEDIA_FROM_START)
                    if (playlistManager.currentIndex != playlistManager.nextIndex) {
                        playlistManager.endReachedFor = playlistManager.getCurrentMedia()?.uri.toString()
                        playlistManager.saveMediaMeta(true)
                        if (playlistManager.isBenchmark) player.setPreviousStats()
                        if (playlistManager.nextIndex == -1) playlistManager.savePosition(reset = true)
                    }
                    if (!playlistManager.hasNext()) playlistManager.getCurrentMedia()?.let {
                        if (AndroidDevices.isAndroidTv && AndroidUtil.isOOrLater && !playlistManager.isAudioList()) {
                            setResumeProgram(service.context, it)
                            updateNextProgramAfterThumbnailGeneration(service.lifecycleOwner, service.context, it)
                        }
                    }
                    playlistManager.next()
                }
            }
            MediaPlayer.Event.EncounteredError -> {
                val currentMedia = playlistManager.getCurrentMedia()
                if (currentMedia != null && isRetryableStream(currentMedia) && tryScheduleStreamRetry(currentMedia)) {
                    return
                }
                cancelRetry()
                val location: String? = try {
                    currentMedia?.location
                } catch (e: NullPointerException) {
                    null
                }
                Log.w("VLC/PlayerEventHandler", "Invalid location $location")

                service.showToast(
                    if (location != null && location.toUri().scheme == "missing") service.getString(R.string.missing_location)
                    else service.getString(R.string.invalid_location, location ?: ""),
                    Toast.LENGTH_SHORT,
                    true
                )
                if (location != null) PlaybackService.lastError.postValue(location)
                if (playlistManager.currentIndex != playlistManager.nextIndex) playlistManager.next() else playlistManager.stop()
            }
            MediaPlayer.Event.TimeChanged -> {
                val currentTime = player.getCurrentTime()
                val currentLength = player.getLength()
                if (currentTime > 0L) lastValidStreamTime = currentTime
                if (currentLength > 0L) lastValidStreamLength = currentLength
                if (player.lastPosition > 0f) lastValidStreamPosition = player.lastPosition

                val now = System.currentTimeMillis()
                if (retryCount > 0 && playingStartTimestamp > 0L && now - playingStartTimestamp >= STABLE_PLAYBACK_RESET_MS) {
                    retryCount = 0
                }

                playlistManager.abRepeat.value?.let {
                    val fastSeek = settings.getBoolean(KEY_ALWAYS_FAST_SEEK, false)
                    if (it.stop != -1L && currentTime > it.stop) service.setTime(it.start, false)
                    if ((fastSeek && currentTime < it.start - 30000L) || (!fastSeek && currentTime < it.start))
                        service.setTime(it.start, false)
                }
                if (currentTime % 10 == 0L) playlistManager.savePosition()
                if (now - lastTimeMetaSaved > 5000L) {
                    lastTimeMetaSaved = now
                    playlistManager.saveMediaMeta()
                }
            }
            MediaPlayer.Event.SeekableChanged -> {
                if (event.seekable) {
                    playlistManager.getCurrentMedia()?.let { media ->
                        playlistManager.restoreSpeed(media)
                    }
                }
            }
            MediaPlayer.Event.ESSelected -> {
                playlistManager.getCurrentMedia()?.let { media ->
                    if (player.isPlaying()) {
                        if (media.type == MediaWrapper.TYPE_STREAM && (media.title != player.mediaplayer.media?.getMeta(IMedia.Meta.Title, true) || media.artistName != player.mediaplayer.media?.getMeta(IMedia.Meta.Artist, true))) {
                            refreshTrackMeta(media)
                        }
                    }
                }
            }
        }
        service.onMediaPlayerEvent(event)
    }

    fun refreshTrackMeta(mw: MediaWrapper) {
        mw.updateMeta(player.mediaplayer)
        service.onMediaListChanged()
        service.showNotification()
    }
}
