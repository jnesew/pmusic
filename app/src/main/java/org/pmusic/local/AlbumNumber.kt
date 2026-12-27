package org.pmusic.local

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.Gravity
import android.widget.TextView
import kotlin.math.sin

/** Keep the same measured width when the track number gives way to playback bars. */
@Suppress("ViewConstructor") // Created in code with the track identity and the current palette.
internal class AlbumNumber(
    context: Context, private val trackId: String, number: String, muted: Int, accent: Int
) : TextView(context) {
    private val bars = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
    private var current = false
    private var playing = false

    init {
        text = number
        textSize = 14f
        setTextColor(muted)
        gravity = Gravity.CENTER
        minWidth = (32 * resources.displayMetrics.density).toInt()
        minHeight = minWidth
    }

    fun update(currentId: String?, isPlaying: Boolean) {
        current = trackId == currentId
        playing = current && isPlaying
        contentDescription = when {
            playing -> "Track $text playing"
            current -> "Current track $text"
            else -> "Track $text"
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (!current) return super.onDraw(canvas)
        val unit = resources.displayMetrics.density
        val animate = playing && ValueAnimator.areAnimatorsEnabled()
        val time = if (animate) SystemClock.uptimeMillis() / 160.0 else 0.0
        for (i in 0..2) {
            val x = width / 2f + (i - 1) * 6 * unit
            val h = (6 + 3 * sin(time * (1 + i * 0.2) + i * 2.0)).toFloat() * unit
            canvas.drawRoundRect(x - 2 * unit, height / 2f - h, x + 2 * unit, height / 2f + h, unit, unit, bars)
        }
        if (animate) postInvalidateDelayed(40)
    }
}
