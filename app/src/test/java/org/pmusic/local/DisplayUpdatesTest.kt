package org.pmusic.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayUpdatesTest {
    private val tracks = listOf(Track("a", "One"), Track("b", "Two"), Track("c", "Three"))
    private val catalog = LibrarySnapshot(emptyList(), tracks)

    @Test
    fun savedEditsKeepTheCatalogButNewArtworkAndMetadataReplaceIt() {
        val saved = listOf(SavedTrack(tracks.first(), true))
        val favorites = catalog.copy(favorites = saved)
        val playlist = catalog.copy(playlists = listOf(Playlist(1, "Mix", saved)))
        assertTrue(catalog.sameCatalogAs(favorites))
        assertTrue(favorites.sameCatalogAs(playlist))
        assertFalse(catalog.sameCatalogAs(favorites.copy(artworkRevision = 1)))
        assertFalse(catalog.sameCatalogAs(playlist.copy(tracks = tracks.drop(1))))
        assertFalse(catalog.sameCatalogAs(catalog.copy(tracks = tracks.map { it.copy(artist = "New") })))
    }

    @Test
    fun removalMustLeaveEveryOtherRowInOrderAndUnchanged() {
        for (index in tracks.indices) {
            assertEquals(index, singleRemovalIndex(tracks, tracks.filterIndexed { i, _ -> i != index }))
        }
        assertNull(singleRemovalIndex(tracks, tracks))
        assertNull(singleRemovalIndex(tracks, tracks.take(1)))
        assertNull(singleRemovalIndex(tracks, tracks.take(2).reversed()))
        assertNull(singleRemovalIndex(tracks, listOf(tracks[0], tracks[2].copy(title = "Changed"))))
    }

    @Test
    fun progressReflectsTheCurrentPositionAndHandlesUnknownDuration() {
        assertEquals(750, playbackProgress(135_000, 180_000, 1000))
        assertEquals(0, playbackProgress(135_000, 0, 1000))
        assertEquals(0, playbackProgress(-1, 180_000, 1000))
        assertEquals(1000, playbackProgress(181_000, 180_000, 1000))
    }
}
