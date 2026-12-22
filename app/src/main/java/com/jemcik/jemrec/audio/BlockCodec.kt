package com.jemcik.jemrec.audio

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import java.nio.ByteBuffer
import java.util.ArrayDeque
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * A MediaCodec run in Android's block model (CONFIGURE_FLAG_USE_BLOCK_MODEL,
 * Android 11 and later): its input is memory JemRec obtains and holds
 * ([MediaCodec.LinearBlock]), its output read out of each frame's own block.
 *
 * WHY. On Android 12 and 13 a watchdog in our own process releases a codec
 * whose queued work has waited 3 s, and MediaCodec then frees the buffers
 * getInputBuffer and getOutputBuffer hand out: a copy into or out of one at
 * that moment writes to unmapped memory, and the process dies (CodecBuffers.kt;
 * AOSP CCodec.cpp initiateReleaseIfStuck). 1.9.1 held each buffer for one copy
 * only; the decoder_pause check still crashed through that copy on the 13 AVD
 * (2026-12-01, run 20261201-182222). A LinearBlock and an output frame's block
 * are held by references of their own in native code (JMediaCodecLinearBlock:
 * shared_ptr to the C2LinearBlock, its C2Buffer and its views), so a release
 * cannot unmap memory a copy is in (tmp/decoder-crash/PLAN.md, section 5).
 *
 * The block model wants async callbacks: they arrive on a thread of this
 * codec's own and wait in [events], which the caller's loop takes from - the
 * order of AOSP's own CTS test (MediaCodecBlockModelHelper, android15-release):
 * input written at the next offset of one block, a new one obtained, the old
 * recycled, once there is no room - a queued block stays the codec's until it
 * is done with it; each output frame's block recycled before the frame is
 * released. LinearBlock.map's reference reads stricter - its region
 * "inaccessible ... [while] the buffer is queued to the codecs" - yet CTS
 * writes later inputs into a block whose earlier part is queued, as this
 * does: the codec is handed a share of the block, offset and size
 * (android_media_MediaCodec.cpp), and the app's view stays its own. CTS is
 * what this relies on (review round 1).
 */
internal class BlockCodec(private val codec: MediaCodec, name: String) {

    sealed class Event {
        class Output(val index: Int, val info: MediaCodec.BufferInfo) : Event()
        class Format(val format: MediaFormat) : Event()
        class Failed(val error: MediaCodec.CodecException) : Event()
    }

    private val thread = HandlerThread("jemrec-$name")
    private val events = LinkedBlockingQueue<Event>()

    /** Free input slots, in the order Android gave them: the loop's thread
     *  alone takes them (via [input]); the callback's adds under the lock. */
    private val free = ArrayDeque<Int>()

    private val names = arrayOf(codec.name)
    private var block: MediaCodec.LinearBlock? = null
    private var mapped: ByteBuffer = ByteBuffer.allocate(0)
    private var offset = 0

    /** How much one input may hold: the codec's own max-input-size, as the
     *  buffers it handed out before held - so packets join as they did. */
    private var room = 0

    init {
        // The codec handed in is this one's to release from here: a callback
        // that will not set leaves neither it nor the thread behind (1.9
        // held a decoder before configuring it for the same reason).
        try {
            thread.start()
            setCallbacks()
        } catch (t: Throwable) {
            thread.quitSafely()
            runCatching { codec.release() }
            throw t
        }
    }

    private fun setCallbacks() {
        codec.setCallback(object : MediaCodec.Callback() {
            override fun onInputBufferAvailable(codec: MediaCodec, index: Int) {
                synchronized(free) { free.addLast(index) }
            }

            override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                // Copied: Android reuses the one it hands over.
                val own = MediaCodec.BufferInfo().apply { set(info.offset, info.size, info.presentationTimeUs, info.flags) }
                events.offer(Event.Output(index, own))
            }

            override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) {
                events.offer(Event.Format(format))
            }

            override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
                events.offer(Event.Failed(e))
            }
        }, Handler(thread.looper))
    }

    fun configure(format: MediaFormat, encode: Boolean) {
        val flags = MediaCodec.CONFIGURE_FLAG_USE_BLOCK_MODEL or (if (encode) MediaCodec.CONFIGURE_FLAG_ENCODE else 0)
        codec.configure(untrimmed(format), null, null, flags)
        room = codec.inputFormat.let { if (it.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) it.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0 }
            .takeIf { it > 0 } ?: DEFAULT_ROOM
        codec.start()
    }

    /** The next output, format or failure, waiting [timeoutMs] at most: null
     *  for none in that time. A failure is thrown, as the codec's call threw
     *  it before. */
    fun next(timeoutMs: Long): Event? {
        val event = events.poll(timeoutMs, TimeUnit.MILLISECONDS) ?: return null
        if (event is Event.Failed) throw event.error
        return event
    }

    /** The output [out] - its bytes from the frame's own block - given to
     *  [copy] and handed back: the block recycled, the frame released. */
    fun <T> take(out: Event.Output, copy: (buffer: () -> ByteBuffer) -> T): T? {
        val frame = codec.getOutputFrame(out.index)
        val block = frame.linearBlock
        try {
            return if (out.info.size > 0 && block != null) copy { block.map() } else null
        } finally {
            block?.recycle()
            codec.releaseOutputBuffer(out.index, false)
        }
    }

    /** [CodecInput] for [Feeder]: a free slot, filled in our own block. */
    val input = object : CodecInput {
        override fun dequeue(): Int = synchronized(free) { free.pollFirst() } ?: -1

        override fun capacity(index: Int) = room

        override fun buffer(index: Int): ByteBuffer {
            if (block == null || mapped.capacity() - offset < room) {
                block?.recycle()
                val fresh = MediaCodec.LinearBlock.obtain(maxOf(room, BLOCK), names)
                    ?: error("no input block for ${codec.name}")
                block = fresh
                mapped = fresh.map()
                offset = 0
            }
            val view = mapped.duplicate()
            view.position(offset)
            view.limit(offset + room)
            return view.slice()
        }

        override fun queue(index: Int, size: Int, atUs: Long) {
            codec.getQueueRequest(index).setLinearBlock(block!!, offset, size).setPresentationTimeUs(atUs).setFlags(0).queue()
            offset += size
        }

        override fun end(index: Int, atUs: Long) {
            buffer(index)
            codec.getQueueRequest(index).setLinearBlock(block!!, offset, 0).setPresentationTimeUs(atUs)
                .setFlags(MediaCodec.BUFFER_FLAG_END_OF_STREAM).queue()
        }
    }

    fun release() {
        runCatching { codec.stop() }
        runCatching { codec.release() }
        runCatching { block?.recycle() }
        block = null
        thread.quitSafely()
    }

    companion object {
        /**
         * [format] with no silence for the codec to cut off the sound's ends.
         * An MP3 or M4A may say how much its encoder put there, and Android
         * cuts it in the codec's output where that lies - a frame's own block
         * in this model, mapped to be read only: on Android 12 to 14 the
         * process died of SIGSEGV as the first MP3 was decoded (the 12 AVD,
         * 2026-12-21; AOSP CCodecBufferChannel.cpp, "we're already in array
         * mode", which holds without a block model alone; 15 copies first).
         * So that silence, some hundredths of a second, is decoded too.
         */
        internal fun untrimmed(format: MediaFormat): MediaFormat = format.apply {
            removeKey(MediaFormat.KEY_ENCODER_DELAY)
            removeKey(MediaFormat.KEY_ENCODER_PADDING)
        }

        /** Each block obtained holds this much at least: inputs follow one
         *  another in it, a new one obtained when one would not fit. */
        private const val BLOCK = 64 * 1024

        /** Where a codec says no max-input-size. */
        private const val DEFAULT_ROOM = 8 * 1024
    }
}
