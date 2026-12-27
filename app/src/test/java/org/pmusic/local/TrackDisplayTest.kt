package org.pmusic.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackDisplayTest {
    @Test
    fun cleansProviderLabelsBeforeDisplay() {
        assertEquals("AB", displayName(" A\u0000\u202EB "))
        assertEquals("Unknown title", displayName("\r\n"))
        assertEquals(512, displayName("a".repeat(1024)).length)
    }

    @Test
    fun recognizesAudioWithoutTreatingKnownNonAudioAsMusic() {
        assertTrue(isAudio("audio/flac", "untitled"))
        assertTrue(isAudio("application/octet-stream", "tone.WAV"))
        assertTrue(isAudio("", "tone.opus"))
        assertFalse(isAudio("image/png", "cover.mp3"))
        assertFalse(isAudio("application/octet-stream", "notes.txt"))
        assertFalse(isAudio("", "wav"))
    }
}
