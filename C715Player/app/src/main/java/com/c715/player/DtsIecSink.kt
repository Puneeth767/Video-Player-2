@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
package com.c715.player

import android.media.AudioFormat
import android.media.AudioTrack
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Sends the DTS core to the amp as IEC 61937 bursts inside a 48 kHz stereo stream. */
class DtsIecSink private constructor(sink: AudioSink, private val state: State) : ForwardingAudioSink(sink) {
    private class State { var iec = false }
    private var pending: ByteBuffer? = null

    companion object {
        fun create(base: DefaultAudioSink.Builder): DtsIecSink {
            val state = State()
            val provider = DefaultAudioSink.AudioTrackProvider { config, attributes, session ->
                if (!state.iec) DefaultAudioSink.AudioTrackProvider.DEFAULT.getAudioTrack(config, attributes, session)
                else AudioTrack.Builder()
                    .setAudioAttributes(android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MOVIE).build())
                    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_IEC61937)
                        .setSampleRate(config.sampleRate).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                    .setBufferSizeInBytes(config.bufferSize)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setSessionId(session).build()
            }
            return DtsIecSink(base.setAudioTrackProvider(provider).build(), state)
        }
        fun isDts(mime: String?) = mime == MimeTypes.AUDIO_DTS || mime == MimeTypes.AUDIO_DTS_HD
    }

    override fun supportsFormat(format: Format) = isDts(format.sampleMimeType) || super.supportsFormat(format)

    override fun getFormatSupport(format: Format) =
        if (isDts(format.sampleMimeType)) AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY else super.getFormatSupport(format)

    override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
        state.iec = isDts(inputFormat.sampleMimeType)
        pending = null
        if (!state.iec) return super.configure(inputFormat, specifiedBufferSize, outputChannels)
        var rate = if (inputFormat.sampleRate > 0) inputFormat.sampleRate else 48000
        while (rate > 48000) rate /= 2   // DTS-HD: only the core is sent
        super.configure(Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW)
            .setPcmEncoding(C.ENCODING_PCM_16BIT).setChannelCount(2).setSampleRate(rate).build(), 0, null)
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        if (!state.iec) return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        val out = pending ?: pack(buffer).also { pending = it }
        if (out.hasRemaining() && !super.handleBuffer(out, presentationTimeUs, 1)) return false
        buffer.position(buffer.limit())
        pending = null
        return true
    }

    private fun pack(input: ByteBuffer): ByteBuffer {
        val data = ByteArray(input.remaining()).also { input.duplicate().get(it) }
        val bursts = mutableListOf<ByteArray>()
        var i = 0
        fun u(n: Int) = data[i + n].toInt() and 0xFF
        while (i + 10 <= data.size) {
            if (u(0) != 0x7F || u(1) != 0xFE || u(2) != 0x80 || u(3) != 0x01) { i++; continue }
            val samples = ((((u(4) and 1) shl 6) or (u(5) shr 2)) + 1) * 32
            val size = (((u(5) and 3) shl 12) or (u(6) shl 4) or (u(7) shr 4)) + 1
            val type = when (samples) { 512 -> 11; 1024 -> 12; 2048 -> 13; else -> 0 }
            val padded = size + (size and 1)
            if (type != 0 && i + size <= data.size && padded + 8 <= samples * 4) {
                val burst = ByteBuffer.allocate(samples * 4).order(ByteOrder.LITTLE_ENDIAN)
                burst.putShort(0xF872.toShort()).putShort(0x4E1F.toShort())
                    .putShort(type.toShort()).putShort((size * 8).toShort())
                for (j in 0 until padded step 2) {   // swap bytes into 16-bit words
                    burst.put(if (j + 1 < size) data[i + j + 1] else 0)
                    burst.put(data[i + j])
                }
                bursts += burst.array()
            }
            i += size
        }
        val out = ByteBuffer.allocateDirect(bursts.sumOf { it.size }).order(ByteOrder.nativeOrder())
        bursts.forEach { out.put(it) }
        out.flip()
        return out
    }

    override fun flush() { pending = null; super.flush() }
    override fun reset() { pending = null; super.reset() }
}
