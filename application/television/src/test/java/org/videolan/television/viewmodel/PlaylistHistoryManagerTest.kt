package org.videolan.television.viewmodel

import android.content.Context
import android.content.res.Resources
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.videolan.medialibrary.interfaces.Medialibrary
import org.videolan.medialibrary.stubs.StubPlaylist
import org.videolan.television.ui.preferences.FakeSharedPreferences
import org.videolan.tools.KEY_INCOGNITO
import org.videolan.tools.KEY_PLAYLIST_HISTORY
import org.videolan.tools.PLAYBACK_HISTORY
import org.videolan.vlc.util.PlaylistHistoryManager

class PlaylistHistoryManagerTest {

    private lateinit var prefs: FakeSharedPreferences
    private lateinit var context: Context
    private lateinit var resources: Resources
    private lateinit var medialibrary: Medialibrary

    @Before
    fun setUp() {
        prefs = FakeSharedPreferences()
        resources = mockk(relaxed = true)
        every { resources.getQuantityString(any(), any(), *anyVararg()) } answers {
            "${secondArg<Int>()} media"
        }
        context = mockk(relaxed = true)
        every { context.resources } returns resources
        medialibrary = mockk(relaxed = true)
    }

    @Test
    fun `records playlists in MRU order and deduplicates`() {
        PlaylistHistoryManager.recordPlaylist(prefs, 10L)
        PlaylistHistoryManager.recordPlaylist(prefs, 20L)
        PlaylistHistoryManager.recordPlaylist(prefs, 10L)

        val p10 = StubPlaylist(10L, "Playlist 10", 3, 1000L, 0, 3, 0, 0, false)
        val p20 = StubPlaylist(20L, "Playlist 20", 5, 2000L, 0, 5, 0, 0, false)
        every { medialibrary.getPlaylist(10L, any(), false) } returns p10
        every { medialibrary.getPlaylist(20L, any(), false) } returns p20

        val items = PlaylistHistoryManager.getHistoryItems(context, medialibrary, prefs, true)
        assertEquals(listOf(10L, 20L), items.map { it.id })
        assertEquals("3 media", items[0].description)
        assertEquals("5 media", items[1].description)
    }

    @Test
    fun `prunes deleted playlists from persisted history`() {
        PlaylistHistoryManager.recordPlaylist(prefs, 1L)
        PlaylistHistoryManager.recordPlaylist(prefs, 2L)

        val p2 = StubPlaylist(2L, "Playlist 2", 4, 1000L, 0, 4, 0, 0, false)
        every { medialibrary.getPlaylist(1L, any(), false) } returns null
        every { medialibrary.getPlaylist(2L, any(), false) } returns p2

        val items = PlaylistHistoryManager.getHistoryItems(context, medialibrary, prefs, true)
        assertEquals(listOf(2L), items.map { it.id })
        assertEquals("id:2", prefs.getString(KEY_PLAYLIST_HISTORY, null))
    }

    @Test
    fun `skips recording in incognito or when playback history is disabled`() {
        prefs.edit().putBoolean(KEY_INCOGNITO, true).apply()
        PlaylistHistoryManager.recordPlaylist(prefs, 99L)
        assertNull(prefs.getString(KEY_PLAYLIST_HISTORY, null))

        prefs.edit().putBoolean(KEY_INCOGNITO, false).putBoolean(PLAYBACK_HISTORY, false).apply()
        PlaylistHistoryManager.recordPlaylist(prefs, 99L)
        assertNull(prefs.getString(KEY_PLAYLIST_HISTORY, null))
    }

    @Test
    fun `clear removes stored history`() {
        PlaylistHistoryManager.recordPlaylist(prefs, 42L)
        PlaylistHistoryManager.clear(prefs)
        assertNull(prefs.getString(KEY_PLAYLIST_HISTORY, null))
    }
}
