package org.pmusic.local

import android.content.ContentResolver
import android.graphics.Bitmap
import android.os.CancellationSignal
import android.os.Handler
import java.io.ByteArrayOutputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Owns one bounded, current-track cover for the media session. Called on the player thread. */
internal class SessionArtwork(
    resolver: ContentResolver,
    private val main: Handler,
    private val sources: (String) -> List<LocalTrackSource>,
    private val changed: () -> Unit
) : AutoCloseable {
    private val reader = MediaTags(resolver)
    private val worker = ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(1))
    private var selected: String? = null
    private var bytes: ByteArray? = null
    private var request: CancellationSignal? = null
    private var pending: FutureTask<Unit>? = null

    fun forOccurrence(id: String): ByteArray? = bytes.takeIf { selected == id }

    fun select(id: String?, trackId: String?, force: Boolean = false) {
        if (!force && id == selected) return
        val hadCover = bytes != null
        cancel()
        selected = id
        bytes = null
        if (hadCover) changed()
        if (id == null || trackId == null) return

        val signal = CancellationSignal()
        request = signal
        val task = FutureTask<Unit> {
            if (signal.isCanceled) return@FutureTask
            val encoded = try {
                reader.artwork(sources(trackId), 256, signal)?.let { bitmap ->
                    try {
                        ByteArrayOutputStream().use { output ->
                            if (!signal.isCanceled && bitmap.compress(Bitmap.CompressFormat.JPEG, 85, output) &&
                                output.size() in 1..131_072) output.toByteArray() else null
                        }
                    } finally {
                        bitmap.recycle()
                    }
                }
            } catch (_: Exception) {
                null
            }
            if (encoded != null && !signal.isCanceled) main.post {
                if (request === signal && !signal.isCanceled && selected == id) {
                    bytes = encoded
                    changed()
                }
            }
        }
        pending = task
        try {
            worker.execute(task)
        } catch (_: RejectedExecutionException) {
            signal.cancel()
        }
    }

    private fun cancel() {
        request?.cancel()
        request = null
        pending?.let { it.cancel(false); worker.remove(it) }
        pending = null
    }

    override fun close() {
        cancel()
        bytes = null
        worker.shutdownNow()
    }
}
