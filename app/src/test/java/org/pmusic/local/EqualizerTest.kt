package org.pmusic.local

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test

class EqualizerTest {
    @Test fun pollingBeforeTheFirstFrameLeavesOutputEmpty() {
        val processor = EqualizerAudioProcessor()
        processor.queueInput(androidx.media3.common.audio.AudioProcessor.EMPTY_BUFFER)
        assertFalse(processor.output.hasRemaining())
    }

    @Test fun curveStorageIsBoundedAndOffDoesNotEraseIt() {
        val curve = EqCurve.FLAT.withGain(1, 4).withGain(4, -10)
        assertEquals("0,4,0,0,-6", curve.encode())
        assertEquals(curve, EqCurve.decode(curve.encode()))
        assertEquals(EqCurve.FLAT, EqCurve.decode("0,2,bad,0,1"))
        assertEquals(EqCurve.FLAT, EqCurve.decode("0,2"))
        val off = EqSettings(false, curve)
        assertEquals(EqCurve.FLAT, off.activeCurve)
        assertEquals(curve, off.copy(enabled = true).activeCurve)
        assertEquals(EqCurve.FLAT, off.copy(curve = EqCurve.FLAT).activeCurve)
    }

    @Test fun flatIsExactAndBandsAboveNyquistAreBypassed() {
        val flat = EqFilter(EqCurve.FLAT, 48000, 2)
        assertTrue(flat.isFlat)
        for (sample in listOf(Short.MIN_VALUE, -42, 0, 42, Short.MAX_VALUE)) {
            assertEquals(sample.toShort(), quantizeEq(flat.process(sample.toShort(), 0)))
        }
        assertTrue(EqFilter(EqCurve.FLAT.withGain(4, 6), 22050, 1).isFlat)
    }

    @Test fun cutIsAtTheSelectedFrequencyAndDoesNotBleedBetweenChannels() {
        val curve = EqCurve.FLAT.withGain(2, -6)
        assertEquals(-6.0, response(curve, 910), .12)
        assertEquals(0.0, response(curve, 60), .12)
        val stereo = EqFilter(curve, 48000, 2)
        repeat(400) {
            stereo.process(12000, 0)
            assertEquals(0.0, stereo.process(0, 1), 0.0)
        }
    }

    @Test fun boostHasRelativeGainAndReservesHeadroom() {
        val boosted = EqCurve.FLAT.withGain(2, 6)
        assertEquals(6.0, response(boosted, 910) - response(boosted, 60), .12)
        val max = EqCurve.BANDS.indices.fold(EqCurve.FLAT) { curve, index -> curve.withGain(index, 6) }
        assertTrue(response(max, 910) > -5) // Widely spaced boosts must not stack as blanket attenuation.
        for (hz in listOf(60, 230, 910, 3600, 14000)) {
            val filter = EqFilter(max, 48000, 1)
            repeat(4800) { i ->
                val sample = (32767 * sin(2 * PI * hz * i / 48000)).roundToInt().toShort()
                assertTrue(abs(filter.process(sample, 0)) <= 32767)
            }
        }
        assertEquals(Short.MAX_VALUE, quantizeEq(45000.0))
        assertEquals(Short.MIN_VALUE, quantizeEq(-45000.0))
    }

    private fun response(curve: EqCurve, hz: Int): Double {
        val filter = EqFilter(curve, 48000, 1)
        var input = 0.0
        var output = 0.0
        repeat(12000) { i ->
            val x = (10000 * sin(2 * PI * hz * i / 48000)).roundToInt().toShort()
            val y = filter.process(x, 0)
            if (i >= 2400) {
                input += x.toDouble() * x
                output += y * y
            }
        }
        return 10 * log10(output / input)
    }
}
