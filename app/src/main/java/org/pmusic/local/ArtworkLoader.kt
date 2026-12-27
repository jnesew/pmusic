package org.pmusic.local

import android.content.Context
import android.graphics.Bitmap
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.View
import android.widget.ImageView
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal class ArtworkLoader(context: Context, private val library: Library) : AutoCloseable {
    private data class Key(val sources: List<LocalTrackSource>, val edge: Int, val revision: Long)
    private data class Cover(val bitmap: Bitmap?)

    private val reader = MediaTags(context.applicationContext.contentResolver)
    private val main = Handler(Looper.getMainLooper())
    private val executor = ThreadPoolExecutor(2, 2, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(48))
    private var revision = 0L // Main thread only.
    private val cache = object : LruCache<Key, Cover>(12 * 1024 * 1024) {
        override fun sizeOf(key: Key, value: Cover) = value.bitmap?.allocationByteCount ?: 256
    }

    fun bind(image: ImageView, placeholder: View, trackIds: List<String>, pixels: Int) {
        val edge = listOf(128, 256, 512, 1024).firstOrNull { it >= pixels } ?: 1024
        image.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            private var task: FutureTask<Unit>? = null
            private var signal: CancellationSignal? = null

            override fun onViewAttachedToWindow(view: View) {
                val request = CancellationSignal()
                signal = request
                val revisionAtAttach = revision
                val work = FutureTask<Unit> {
                    for (id in trackIds.take(8)) {
                        if (request.isCanceled) break
                        val sources = library.sources(id)
                        if (sources.isEmpty()) continue
                        val cacheRevision = if (sources.any { it.revision.startsWith("/") || it.cover != null && it.revision.endsWith("/") }) {
                            revisionAtAttach
                        } else 0L
                        val key = Key(sources, edge, cacheRevision)
                        val cover = cache.get(key) ?: Cover(reader.artwork(sources, edge, request)).also {
                            if (!request.isCanceled) cache.put(key, it)
                        }
                        val bitmap = cover.bitmap ?: continue
                        main.post {
                            if (!request.isCanceled && revisionAtAttach == revision && image.isAttachedToWindow) {
                                image.setImageBitmap(bitmap)
                                placeholder.visibility = View.INVISIBLE
                            }
                        }
                        break
                    }
                }
                task = work
                try { executor.execute(work) } catch (_: RejectedExecutionException) { request.cancel() }
            }

            override fun onViewDetachedFromWindow(view: View) {
                signal?.cancel()
                task?.let {
                    it.cancel(false)
                    executor.remove(it)
                }
                image.setImageDrawable(null)
                placeholder.visibility = View.VISIBLE
            }
        })
    }

    fun invalidate() { revision++ }

    override fun close() {
        executor.shutdownNow()
        cache.evictAll()
    }
}
