package org.pmusic.local

import android.content.SharedPreferences
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

private const val EQ_ENABLED = "equalizerEnabled"
private const val EQ_CURVE = "equalizerCurve"

internal fun SharedPreferences.readEqualizer() = EqSettings(
    getBoolean(EQ_ENABLED, false), EqCurve.decode(getString(EQ_CURVE, null))
)

internal fun SharedPreferences.saveEqualizer(settings: EqSettings) {
    edit().putBoolean(EQ_ENABLED, settings.enabled).putString(EQ_CURVE, settings.curve.encode()).apply()
}

internal fun isEqualizerPreference(key: String?) = key == null || key == EQ_ENABLED || key == EQ_CURVE

/** Runs in PMusic's decoded PCM path only, independently of Android's device-wide effects. */
@OptIn(UnstableApi::class)
internal class EqualizerAudioProcessor : BaseAudioProcessor() {
    @Volatile private var wanted = EqCurve.FLAT
    private var applied = EqCurve.FLAT
    private var filter: EqFilter? = null
    private var previous: EqFilter? = null
    private var transitionFrames = 0
    private var frame = 0

    fun setCurve(curve: EqCurve) { wanted = curve }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT) inputAudioFormat else AudioProcessor.AudioFormat.NOT_SET

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        previous = null
        frame = 0
        applied = wanted
        filter = if (inputAudioFormat.channelCount > 0 && inputAudioFormat.sampleRate > 0)
            EqFilter(applied, inputAudioFormat.sampleRate, inputAudioFormat.channelCount) else null
    }

    override fun onReset() {
        filter = null
        previous = null
        frame = 0
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        // Media3 can poll with its shared empty buffer before the first decoded frame.
        if (!inputBuffer.hasRemaining()) return
        val active = requireNotNull(filter)
        val channels = inputAudioFormat.channelCount
        val next = wanted
        if (previous == null && applied != next) {
            val replacement = EqFilter(next, inputAudioFormat.sampleRate, channels)
            if (!active.isFlat || !replacement.isFlat) {
                previous = active
                transitionFrames = (inputAudioFormat.sampleRate / 80).coerceAtLeast(1)
                frame = 0
            }
            filter = replacement
            applied = next
        }
        val current = requireNotNull(filter)
        val output = replaceOutputBuffer(inputBuffer.remaining()).order(ByteOrder.LITTLE_ENDIAN)
        val old = previous
        if (old == null && current.isFlat) {
            // Preserve the decoded samples bit for bit when off or flat.
            output.put(inputBuffer)
        } else {
            // Media3 supplies complete interleaved PCM frames. Use an independent view
            // so changing byte order cannot affect the upstream producer.
            val input = inputBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            while (input.remaining() >= channels * Short.SIZE_BYTES) {
                val fading = old != null && frame < transitionFrames
                val mix = if (fading) (frame + 1).toDouble() / transitionFrames else 1.0
                for (channel in 0 until channels) {
                    val sample = input.getShort()
                    val wet = current.process(sample, channel)
                    val value = if (fading) requireNotNull(old).process(sample, channel) * (1 - mix) + wet * mix else wet
                    output.putShort(quantizeEq(value))
                }
                if (fading) frame++
            }
            output.put(input)
            inputBuffer.position(inputBuffer.limit())
            if (frame >= transitionFrames) previous = null
        }
        output.flip()
    }
}
