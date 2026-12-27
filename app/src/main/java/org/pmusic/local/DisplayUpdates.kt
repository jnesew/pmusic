package org.pmusic.local

// Saved lists are independent of the tracks, album headers and artwork already on screen.
internal fun LibrarySnapshot.sameCatalogAs(other: LibrarySnapshot): Boolean =
    artworkRevision == other.artworkRevision && roots == other.roots &&
        tracks == other.tracks && albums == other.albums

internal fun singleRemovalIndex(before: List<Track>, after: List<Track>): Int? {
    if (before.size != after.size + 1) return null
    val removed = after.indices.firstOrNull { before[it] != after[it] } ?: after.size
    for (i in removed until after.size) if (before[i + 1] != after[i]) return null
    return removed
}

internal fun playbackProgress(position: Long, duration: Long, maximum: Int): Int =
    if (duration > 0) (position.coerceIn(0, duration) * maximum / duration).toInt() else 0
