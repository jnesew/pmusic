package org.pmusic.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlbumTest {
    @Test
    fun separatesSameTitleByAlbumArtistAndUsesTrackArtistFallback() {
        val albums = albumsOf(listOf(
            Track("1", "First", "Guest", "Parallel Lines", "North"),
            Track("2", "Second", "NORTH", "parallel lines"),
            Track("3", "Other", "South", "Parallel Lines"),
            Track("4", "Untagged")
        ))
        assertEquals(listOf("north", "south"), albums.map { it.key.artist })
        assertEquals(listOf("1", "2"), albums.first().tracks.map { it.id })
    }

    @Test
    fun albumOrderUsesDiscNumberTitleAndStableId() {
        val order = albumsOf(listOf(
            Track("b", "Same", album = "Album", disc = 1, number = 2),
            Track("a", "Same", album = "Album", disc = 1, number = 2),
            Track("later", "Alpha", album = "Album", disc = 2, number = 1),
            Track("first", "Zulu", album = "Album", number = 1),
            Track("untagged", "First alphabetically", album = "Album")
        )).single().tracks.map { it.id }
        assertEquals(listOf("first", "a", "b", "untagged", "later"), order)
    }

    @Test
    fun validatesTrackNumbersTextAndConventionalCoverNames() {
        assertEquals(2, tagNumber(" 02 / 12"))
        assertNull(tagNumber("-1"))
        assertNull(tagNumber("10000"))
        assertEquals("North Pier", cleanMetadata(" North\u202e Pier\n "))
        assertNull(cleanMetadata("\n\r"))
        assertEquals(0, folderCoverRank("Cover.PNG"))
        assertEquals(1, folderCoverRank("folder.jpg"))
        assertNull(folderCoverRank("photo.jpg"))
        assertNull(folderCoverRank("cover.svg"))
    }

    @Test
    fun summaryOmitsConflictingYearsAndIncompleteTotals() {
        val a = Track("a", "One", album = "Set", year = releaseYear("2005-04-03"), duration = 1800000)
        val b = a.copy(id = "b", title = "Two", disc = 2, duration = 1980000)
        assertEquals("2005  •  1 track  •  30 min", albumsOf(listOf(a)).single().summary())
        val album = albumsOf(listOf(a, b)).single()
        assertEquals(true, album.multiDisc)
        assertEquals("2005  •  2 tracks  •  1 hr 3 min", album.summary())
        assertEquals("2 tracks", albumsOf(listOf(a, b.copy(year = 2006, duration = null))).single().summary())
        assertEquals("2001  •  1 track  •  30 min", albumsOf(listOf(a.copy(year = null))).single().summary(2001))
        assertEquals("2 tracks  •  1 hr 3 min", albumsOf(listOf(a, b.copy(year = 2006))).single().summary(2001))
        assertNull(releaseYear("Unknown"))
        assertNull(releaseYear("0000"))
    }

    @Test
    fun albumTextIsBoundedUtf8AndPreservesParagraphs() {
        assertEquals("Åse\n\nSecond part", albumNotes("\uFEFFÅse\r\n\r\nSecond\u202e part\n".encodeToByteArray()))
        assertNull(albumNotes("  \n\t".encodeToByteArray()))
        assertNull(albumNotes(byteArrayOf(0xc3.toByte())))
        assertNull(albumNotes(ByteArray(MAX_NOTE_BYTES + 1) { 65 }))
    }

    @Test
    fun flacTagsUseOnlyExplicitAlbumDescriptionsAndRejectTruncatedFields() {
        val data = java.nio.ByteBuffer.allocate(200).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val fields = listOf("COMMENT=personal", "DESCRIPTION=track note", "AlbumDescription=Album note")
        data.putInt(0).putInt(fields.size)
        for (field in fields) data.putInt(field.length).put(field.encodeToByteArray())
        val bytes = data.array().copyOf(data.position())
        assertEquals("Album note", flacDescription(bytes))
        for (size in bytes.indices) assertNull(flacDescription(bytes.copyOf(size)))
        assertNull(flacDescription(byteArrayOf(-1, -1, -1, 127, 0, 0, 0, 0)))
    }
}
