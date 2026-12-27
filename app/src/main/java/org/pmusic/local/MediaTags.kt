package org.pmusic.local

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.CancellationSignal
import android.system.Os
import android.system.OsConstants
import java.io.IOException
import kotlin.math.min

internal data class TrackTags(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val albumArtist: String? = null,
    val disc: Int? = null,
    val number: Int? = null,
    val duration: Long? = null,
    val year: Int? = null
)

internal data class LocalTrackSource(val document: Uri, val cover: Uri?, val revision: String)

private const val PROBE_BYTES = 8 * 1024 * 1024
private const val IMAGE_BYTES = 2 * 1024 * 1024
private const val IMAGE_PIXELS = 16_000_000L

internal class MediaTags(private val resolver: ContentResolver) {
    fun read(uri: Uri, signal: CancellationSignal): TrackTags? = retrieve(uri, signal) { retriever ->
        fun text(key: Int) = cleanMetadata(retriever.extractMetadata(key))
        TrackTags(
            title = text(MediaMetadataRetriever.METADATA_KEY_TITLE),
            artist = text(MediaMetadataRetriever.METADATA_KEY_ARTIST),
            album = text(MediaMetadataRetriever.METADATA_KEY_ALBUM),
            albumArtist = text(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST),
            disc = tagNumber(text(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER)),
            number = tagNumber(text(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)),
            year = releaseYear(text(MediaMetadataRetriever.METADATA_KEY_YEAR))
                ?: releaseYear(text(MediaMetadataRetriever.METADATA_KEY_DATE)),
            duration = text(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                ?.takeIf { it in 1..604_800_000L }
        )
    }

    fun embeddedInfo(uri: Uri): AlbumInfo? = safely {
        resolver.openInputStream(uri)?.buffered()?.use(::readAlbumInfo)
    }

    fun notes(uri: Uri): String? = safely {
        resolver.openInputStream(uri)?.use { input ->
            val bytes = ByteArray(MAX_NOTE_BYTES + 1)
            var size = 0
            while (size < bytes.size) {
                val count = input.read(bytes, size, bytes.size - size)
                if (count < 0) break
                if (count == 0) return@safely null
                size += count
            }
            albumNotes(bytes.copyOf(size))
        }
    }

    fun artwork(sources: List<LocalTrackSource>, edge: Int, signal: CancellationSignal): Bitmap? {
        for (source in sources.take(4)) {
            if (signal.isCanceled) return null
            val embedded = retrieve(source.document, signal) { it.embeddedPicture }
            decode(embedded, edge)?.let { return it }
        }
        for (cover in sources.mapNotNull { it.cover }.distinct().take(4)) {
            if (signal.isCanceled) return null
            val bytes = safely {
                resolver.openAssetFileDescriptor(cover, "r", signal)?.use { asset ->
                    val length = asset.length
                    if (length !in 1..IMAGE_BYTES.toLong()) return@use null
                    asset.createInputStream().use { input ->
                        val buffer = ByteArray(length.toInt())
                        var offset = 0
                        while (offset < buffer.size && !signal.isCanceled) {
                            val count = input.read(buffer, offset, buffer.size - offset)
                            if (count <= 0) return@use null
                            offset += count
                        }
                        buffer.takeIf { offset == it.size && !signal.isCanceled }
                    }
                }
            }
            decode(bytes, edge)?.let { return it }
        }
        return null
    }

    private fun <T> retrieve(uri: Uri, signal: CancellationSignal, extract: (MediaMetadataRetriever) -> T?): T? =
        safely {
            resolver.openAssetFileDescriptor(uri, "r", signal)?.use { asset ->
                val descriptor = asset.fileDescriptor
                val size = asset.length.takeIf { it > 0 }
                    ?: (Os.fstat(descriptor).st_size - asset.startOffset)
                if (size <= 0 || asset.startOffset < 0 || size > Long.MAX_VALUE - asset.startOffset) return@use null
                Os.lseek(descriptor, 0, OsConstants.SEEK_CUR)
                val data = object : MediaDataSource() {
                    private var remaining = PROBE_BYTES

                    @Synchronized
                    override fun readAt(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
                        if (length == 0) return 0
                        if (position !in 0 until size || remaining == 0 || signal.isCanceled) return -1
                        val allowed = min(min(length, remaining).toLong(), size - position).toInt()
                        val count = try {
                            Os.pread(descriptor, buffer, offset, allowed, asset.startOffset + position)
                        } catch (error: android.system.ErrnoException) {
                            throw IOException("Local metadata read failed", error)
                        }
                        remaining -= count
                        return if (count > 0) count else -1
                    }

                    override fun getSize() = size
                    override fun close() = Unit
                }
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(data)
                    if (signal.isCanceled) null else extract(retriever)
                } finally {
                    retriever.release()
                }
            }
        }

    private fun decode(bytes: ByteArray?, edge: Int): Bitmap? = safely {
        if (bytes == null || bytes.size !in 1..IMAGE_BYTES) return@safely null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 ||
            bounds.outWidth.toLong() * bounds.outHeight > IMAGE_PIXELS) return@safely null
        var sample = 1
        val limit = edge.coerceIn(1, 1024)
        val largest = maxOf(bounds.outWidth, bounds.outHeight)
        while ((largest + sample - 1) / sample > limit) sample *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private inline fun <T> safely(action: () -> T?): T? = try {
        action()
    } catch (_: Exception) {
        null
    }
}
