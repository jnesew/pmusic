package org.pmusic.local

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Small immutable value shared with the audio thread, in whole dB. */
@ConsistentCopyVisibility
internal data class EqCurve private constructor(private val levels: List<Int>) {
    fun gain(index: Int) = levels[index]
    fun withGain(index: Int, gain: Int) = EqCurve(levels.mapIndexed { i, previous ->
        if (i == index) gain.coerceIn(-MAX_DB, MAX_DB) else previous
    })
    fun encode() = levels.joinToString(",")

    data class Band(val hz: Int, val label: String)
    companion object {
        const val MAX_DB = 6
        val BANDS = listOf(Band(60, "60 Hz"), Band(230, "230 Hz"), Band(910, "910 Hz"),
            Band(3600, "3.6 kHz"), Band(14000, "14 kHz"))
        val FLAT = EqCurve(List(BANDS.size) { 0 })

        fun decode(encoded: String?): EqCurve {
            if (encoded == null || encoded.length > 32) return FLAT
            val parts = encoded.split(',')
            if (parts.size != BANDS.size) return FLAT
            return EqCurve(parts.map { it.toIntOrNull()?.coerceIn(-MAX_DB, MAX_DB) ?: return FLAT })
        }
    }
}

internal data class EqSettings(val enabled: Boolean, val curve: EqCurve) {
    val activeCurve: EqCurve get() = if (enabled) curve else EqCurve.FLAT
}

/** Peaking biquads, with independent history for each channel and no live-path allocation per sample. */
internal class EqFilter(curve: EqCurve, rate: Int, channels: Int) {
    private val stages = EqCurve.BANDS.mapIndexedNotNull { i, band ->
        val gain = curve.gain(i)
        // Do not move an out-of-range frequency into a different audible band.
        if (gain == 0 || band.hz >= rate * .48) null else Section(band.hz, gain, rate, channels)
    }.toTypedArray()
    val isFlat = stages.isEmpty()
    private val headroom = if (EqCurve.BANDS.indices.none { i ->
        curve.gain(i) > 0 && EqCurve.BANDS[i].hz < rate * .48
    }) 1.0 else {
        // Estimate the peak of the combined curve rather than summing boosts
        // at unrelated frequencies. Reserve 1 dB on top; clamp rare transients.
        var maxPower = 1.0
        fun measure(hz: Double) {
            val w = 2 * PI * hz / rate
            val c1 = cos(w); val s1 = sin(w)
            val c2 = cos(2 * w); val s2 = sin(2 * w)
            var power = 1.0
            for (stage in stages) power *= stage.powerAt(c1, s1, c2, s2)
            maxPower = maxOf(maxPower, power)
        }
        for (i in 0..96) measure(20.0 * (rate / 40.0).pow(i / 96.0))
        EqCurve.BANDS.filter { it.hz < rate * .48 }.forEach { measure(it.hz.toDouble()) }
        10.0.pow(-1.0 / 20) / sqrt(maxPower)
    }

    fun process(sample: Short, channel: Int): Double {
        var value = sample * headroom
        for (stage in stages) value = stage.process(value, channel)
        return value
    }

    private class Section(hz: Int, db: Int, rate: Int, channels: Int) {
        private val a = 10.0.pow(db / 40.0)
        private val omega = 2 * PI * hz / rate
        private val alpha = sin(omega) / (2 * .7)
        private val divisor = 1 + alpha / a
        private val b0 = (1 + alpha * a) / divisor
        private val b1 = -2 * cos(omega) / divisor
        private val b2 = (1 - alpha * a) / divisor
        private val a2 = (1 - alpha / a) / divisor
        private val z1 = DoubleArray(channels)
        private val z2 = DoubleArray(channels)

        fun powerAt(c1: Double, s1: Double, c2: Double, s2: Double): Double {
            val nr = b0 + b1 * c1 + b2 * c2
            val ni = b1 * s1 + b2 * s2
            val dr = 1 + b1 * c1 + a2 * c2
            val di = b1 * s1 + a2 * s2
            return (nr * nr + ni * ni) / (dr * dr + di * di)
        }

        fun process(input: Double, channel: Int): Double {
            val result = b0 * input + z1[channel]
            z1[channel] = b1 * (input - result) + z2[channel]
            z2[channel] = b2 * input - a2 * result
            return result
        }
    }
}

internal fun quantizeEq(sample: Double): Short =
    sample.coerceIn(Short.MIN_VALUE.toDouble(), Short.MAX_VALUE.toDouble()).roundToInt().toShort()
