package org.pmusic.local

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.id3.Id3Decoder
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import java.io.DataInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal data class AlbumInfo(val notes: String? = null, val year: Int? = null)

private const val MAX_HEADER = 2 * 1024 * 1024

// Only explicit album-level descriptions qualify. Track comments often contain unrelated text.
private fun isDescription(name: String?) =
    name.equals("ALBUMDESCRIPTION", true) || name.equals("ALBUM DESCRIPTION", true)

@OptIn(UnstableApi::class)
internal fun readAlbumInfo(stream: InputStream): AlbumInfo? {
    val input = DataInputStream(stream)
    val header = ByteArray(10)
    input.readFully(header, 0, 4)
    if (header.decodeToString(0, 4) == "fLaC") {
        var remaining = MAX_HEADER
        repeat(64) {
            val block = input.readInt()
            val length = block and 0xffffff
            remaining -= 4 + length
            if (remaining < 0) return null
            if ((block ushr 24) and 127 == 4) {
                val data = ByteArray(length)
                input.readFully(data)
                return AlbumInfo(flacDescription(data))
            }
            if (block < 0 || input.skipBytes(length) != length) return null
        }
        return null
    }
    if (header.decodeToString(0, 3) != "ID3") return null
    input.readFully(header, 4, 6)
    var size = 0
    for (i in 6..9) {
        if (header[i] < 0) return null
        size = size * 128 + header[i]
    }
    if (size !in 1..MAX_HEADER) return null
    val tag = header.copyOf(size + header.size)
    input.readFully(tag, header.size, size)
    val decoder = Id3Decoder { _, a, b, c, _ ->
        a == 'T'.code && ((b == 'X'.code && c == 'X'.code) ||
            (b == 'D'.code && c == 'R'.code) || (b == 'Y'.code && c == 'E'.code))
    }
    val metadata = decoder.decode(tag, tag.size) ?: return null
    var notes: String? = null
    var released: Int? = null
    var recorded: Int? = null
    for (i in 0 until metadata.length()) {
        val frame = metadata[i] as? TextInformationFrame ?: continue
        when (frame.id) {
            "TDRL" -> released = releaseYear(frame.values.firstOrNull())
            "TDRC", "TYER" -> recorded = releaseYear(frame.values.firstOrNull())
            "TXXX" -> if (isDescription(frame.description)) {
                notes = albumNotes(frame.values.joinToString("\n").encodeToByteArray())
            }
        }
    }
    return AlbumInfo(notes, released ?: recorded)
}

internal fun flacDescription(data: ByteArray): String? {
    val comments = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
    if (comments.remaining() < 8) return null
    val vendorLength = comments.int
    if (vendorLength !in 0..(comments.remaining() - 4)) return null
    comments.position(comments.position() + vendorLength)
    val count = comments.int
    if (count !in 1..4096) return null
    repeat(count) {
        if (comments.remaining() < 4) return null
        val length = comments.int
        if (length !in 0..comments.remaining()) return null
        val start = comments.position()
        comments.position(start + length)
        if (length <= MAX_NOTE_BYTES + 18) {
            val field = data.decodeToString(start, start + length)
            if (isDescription(field.substringBefore('=')) && '=' in field) {
                return albumNotes(data.copyOfRange(start + field.indexOf('=') + 1, start + length))
            }
        }
    }
    return null
}
