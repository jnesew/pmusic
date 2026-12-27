package org.pmusic.local

import java.util.Locale

internal data class Track(
    val id: String,
    val title: String,
    val artist: String? = null,
    val album: String? = null,
    val albumArtist: String? = null,
    val disc: Int? = null,
    val number: Int? = null,
    val duration: Long? = null,
    val year: Int? = null,
    val notesUri: String? = null
)

internal data class AlbumKey(val title: String, val artist: String)
internal data class Album(val key: AlbumKey, val title: String, val artist: String, val tracks: List<Track>) {
    val multiDisc = tracks.any { (it.disc ?: 1) > 1 }
}

internal fun cleanMetadata(value: String?): String? = value?.take(512)
    ?.filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
    ?.trim()?.takeIf(String::isNotEmpty)

internal fun tagNumber(value: String?): Int? = value?.substringBefore('/')?.trim()?.toIntOrNull()
    ?.takeIf { it in 1..9999 }

internal fun albumsOf(tracks: List<Track>): List<Album> {
    val ordered = compareBy<Track> { it.disc ?: 1 }.thenBy { it.number ?: Int.MAX_VALUE }
        .thenBy { it.title.lowercase(Locale.ROOT) }.thenBy { it.title }.thenBy { it.id }
    val groups = tracks.filter { it.album != null }.groupBy {
        AlbumKey(it.album.orEmpty().lowercase(Locale.ROOT), (it.albumArtist ?: it.artist).orEmpty().lowercase(Locale.ROOT))
    }
    return groups.map { (key, tracks) ->
        val sorted = tracks.sortedWith(ordered)
        val first = sorted.first()
        Album(key, first.album.orEmpty(), first.albumArtist ?: first.artist ?: "Unknown artist", sorted)
    }.sortedWith(compareBy<Album> { it.key.title }.thenBy { it.key.artist })
}

internal fun folderCoverRank(name: String): Int? {
    val filename = name.lowercase(Locale.ROOT)
    if (filename.substringAfterLast('.', "") !in setOf("jpg", "jpeg", "png", "webp")) return null
    val rank = listOf("cover", "folder", "front", "album").indexOf(filename.substringBeforeLast('.'))
    return rank.takeIf { it >= 0 }
}

internal fun releaseYear(text: String?): Int? = text?.trim()?.take(4)?.toIntOrNull()?.takeIf { it in 1000..9999 }

internal fun Album.summary(fallbackYear: Int? = null): String {
    val years = tracks.mapNotNull { it.year }.distinct()
    val year = if (years.isEmpty()) fallbackYear else years.singleOrNull()
    val duration = if (tracks.all { it.duration != null }) {
        val seconds = tracks.sumOf { it.duration ?: 0L } / 1000
        when {
            seconds < 60 -> "${seconds}s"
            seconds < 3600 -> "${seconds / 60} min"
            else -> "${seconds / 3600} hr ${seconds / 60 % 60} min"
        }
    } else null
    val count = if (tracks.size == 1) "1 track" else "${tracks.size} tracks"
    return listOfNotNull(year, count, duration).joinToString("  •  ")
}

internal const val MAX_NOTE_BYTES = 16 * 1024

internal fun albumNotes(bytes: ByteArray): String? {
    if (bytes.size !in 1..MAX_NOTE_BYTES) return null
    val text = try {
        bytes.decodeToString(throwOnInvalidSequence = true)
    } catch (_: java.nio.charset.CharacterCodingException) {
        return null
    }
    return text.replace("\r\n", "\n").replace('\r', '\n').replace('\t', ' ')
        .filterNot { (it.isISOControl() && it != '\n') || Character.getType(it) == Character.FORMAT.toInt() }
        .trim().takeIf { it.isNotEmpty() }
}
