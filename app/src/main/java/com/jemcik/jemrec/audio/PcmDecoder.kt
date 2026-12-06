package com.jemcik.jemrec.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ShortBuffer

/**
 * A recording decoded to 16-bit PCM, chunk by chunk, with Android's own
 * decoder - Opus included, so no library and no native code: what the silence
 * check measures ([AudioCheck]) and the player's waveform draws ([Waveforms]).
 */
internal object PcmDecoder {

    private const val TIMEOUT_MS = 10L
    private const val OPUS = "audio/opus"

    /** A recording's audio track, as the file describes it. */
    data class Track(val mime: String, val durationUs: Long, val channels: Int)

    /** The first audio track of [uri], without decoding it; null if there is
     *  none. Throws what Android throws for a file it cannot read. */
    fun probe(context: Context, uri: Uri): Track? {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            val format = audioTrack(extractor)?.let(extractor::getTrackFormat) ?: return null
            return Track(
                mime = format.getString(MediaFormat.KEY_MIME)!!,
                durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L,
                channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT),
            )
        } finally {
            val _ = runCatching { extractor.release() }
        }
    }

    private fun audioTrack(extractor: MediaExtractor): Int? = (0 until extractor.trackCount).firstOrNull {
        extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
    }

    /**
     * Called before each packet is read from the file, and before each chunk
     * goes to onPcm: null in a shipped build. The debug build sets both to
     * hold the decode up while the checks stop the app (tools/
     * emulator_checks.py, decoder_pause): where either sat between taking a
     * codec's buffer and handing it back, a release of the codec under it
     * crashed the process (CodecBuffers.kt).
     */
    @Volatile
    var beforeRead: (() -> Unit)? = null

    @Volatile
    var beforePcm: (() -> Unit)? = null

    /**
     * Decode the first audio track of [uri] - or the part of it from [fromUs]
     * (where the file can start, just before) to [untilUs]. [onFormat] gets
     * its sample rate and channels - from the file first, then again if the
     * decoder says otherwise; [onPcm] each chunk, interleaved, with when in
     * the recording it starts, and says whether to go on - the chunk is ours,
     * good until the next ([PcmCopy]). With [join], Opus packets go to the
     * decoder several to a packet (OpusPackets): the same sound, in fewer
     * trips to the decoder's process. Returns at the end, when told to stop,
     * or when a decoder that has taken the end of the input goes quiet.
     * Throws what Android throws for a file it cannot read.
     */
    fun decode(
        context: Context,
        uri: Uri,
        onFormat: (sampleRate: Int, channels: Int) -> Unit,
        onPcm: (pcm: ShortBuffer, atUs: Long) -> Boolean,
        fromUs: Long = 0L,
        untilUs: Long = Long.MAX_VALUE,
        join: Boolean = false,
    ) {
        val extractor = MediaExtractor()
        var decoder: BlockCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val track = audioTrack(extractor) ?: error("no audio track")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            if (fromUs > 0) extractor.seekTo(fromUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            // Held before it is configured, so the finally releases it if
            // configure or start throws: it leaked until garbage collection,
            // and the list's fill-in met the same file at every refresh.
            val dec = BlockCodec(MediaCodec.createDecoderByType(mime), "decode")
            decoder = dec
            dec.configure(format, encode = false)
            val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            onFormat(format.getInteger(MediaFormat.KEY_SAMPLE_RATE), channels)
            val packets = FilePackets(extractor)
            // More than two channels are several streams to a packet, framed
            // otherwise: those go as they come.
            val input = if (join && mime == OPUS && channels <= 2) Joining(packets, untilUs) else Plain(packets, untilUs)
            val feeder = Feeder(input, dec.input)
            val copy = PcmCopy()

            // A decoder that has taken the end of the input and then goes
            // quiet must not hold this loop for ever: 5 s, as before.
            var idleAfterInput = 0
            // EVERY FREE INPUT SLOT AT ONCE, then every chunk that is ready.
            // The decoder runs in a process of its own: handed one packet and
            // waited on for that packet's sound, it stood idle in between.
            // Only when neither side has anything does this wait.
            decoding@ while (idleAfterInput < 500) {
                val worked = feeder.feed()
                when (val event = dec.next(if (worked) 0 else TIMEOUT_MS)) {
                    null -> if (feeder.done && !worked) idleAfterInput++
                    is BlockCodec.Event.Format -> onFormat(
                        event.format.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                        event.format.getInteger(MediaFormat.KEY_CHANNEL_COUNT),
                    )
                    is BlockCodec.Event.Output -> {
                        // Copied out of the frame's own block and handed back
                        // before anything reads it.
                        val pcm = dec.take(event) { buffer -> copy.of(event.info.offset, event.info.size, buffer) }
                        if (pcm != null) beforePcm?.invoke()
                        val goOn = pcm == null || onPcm(pcm, event.info.presentationTimeUs)
                        if (!goOn || event.info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break@decoding
                    }
                    else -> Unit
                }
            }
        } finally {
            val _ = runCatching { decoder?.release() }
            val _ = runCatching { extractor.release() }
        }
    }
}
