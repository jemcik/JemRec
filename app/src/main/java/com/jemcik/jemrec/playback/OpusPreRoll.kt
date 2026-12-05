package com.jemcik.jemrec.playback

/**
 * Where to send the player for a seek to a place, so that the first sound
 * heard after it is that place's.
 *
 * RFC 7845 (4.6): decode from at least 3840 samples - 80 ms at 48 kHz -
 * before a seek's target, and drop what comes before it. Android's Opus
 * decoder drops those 80 ms itself after every flush - every seek once it
 * has decoded (AOSP C2SoftOpusDec.onFlush_sm: mSamplesToDiscard =
 * mSeekPreRoll, Media3 handing it the 80 ms in csd-2) - but Media3's Ogg
 * reader feeds it from the packet that holds the target, none before
 * (StreamReader, Media3 1.11.1). So the 80 ms dropped were the target's own:
 * measured by the sound itself on the Android 12 and 17 emulators
 * (2026-11-20, a probe matching what the sink was given after each of 20
 * seeks against a straight decode), the sound after a seek began up to 93 ms
 * after the target. Sent 80 ms early, the decoder's own drop ends near the
 * target - at a packet's start, which on the 17 emulator was up to 7 ms past
 * it (the sound began 7 ms less the target's place in its 20 ms packet after
 * it: +2 ms at 12,345 and 16,505, 2026-12-03), and on 12 a packet earlier.
 * So it is sent [PAST_MS] more: a little heard twice, never lost.
 *
 * Only once the decoder has decoded. One that has not - a seek moments after
 * the file opened - would drop only the stream's pre-skip, and the sound came
 * from 80 ms before the target; worse, a decoder made between the app's look
 * and the seek met it as one up, flushed, and dropped the target's own 80 ms
 * (1.4's review rounds 1, #1, and 2, #13). And near the start there is
 * nothing before to send it to: a seek into the first 80 ms, a replay from
 * the start among them, lost up to 87 ms (87 after a seek to 0, 47 after
 * one to 40 ms, 2026-12-03), for the decoder's own rule for a seek to zero
 * - drop only the pre-skip - is keyed on an input timestamp of 0, and
 * ExoPlayer stamps every sample past its renderer offset of 1e12 us (Media3
 * 1.11.1 MediaPeriodQueue; 1.4's round 2, #9).
 *
 * So a seek that cannot be sent its pre-roll gets a fresh decoder
 * (RecordingPlayer's renderer lets the one it has go, at that seek on the
 * playback thread), which drops only the pre-skip, as at the stream's start;
 * a file opened at a place - a move to the earpiece, the both-ears switch -
 * starts on a fresh one too. A fresh decoder is fed from the packet that
 * holds its target and drops the pre-skip from its first output, and its
 * sound began past the target: 8 to 28 ms on a reopen (1.4's round 2, #10),
 * 13.5 on a seek before the decoder had decoded, on the 12 and 17 emulators
 * (2026-12-03). It is sent [FRESH_MS] early: a little heard twice, never
 * lost - but at 0, where there is nothing before: a seek to 0 began 13.5 ms
 * in (r 0.94, where a straight decode matches 1.00) on both emulators, while
 * a file opened at 0 began at 0. Only preparing the player again would make
 * a replay exact, which takes the session through buffering; not done for
 * 13.5 ms at a recording's very start, and the seek check holds it to 15.
 */
internal object OpusPreRoll {

    /** RFC 7845's 3840 samples at 48 kHz. */
    const val MS = 80L

    /** How much earlier still a decoder that has decoded is sent: past the
     *  up to 7 ms its drop ended after the target. */
    const val PAST_MS = 10L

    /** How early a fresh decoder is sent: past the up to 28 ms it landed
     *  after its target. */
    const val FRESH_MS = 30L

    /** Where a seek is sent: [fromMs], and whether that is its pre-roll -
     *  if not, it gets a fresh decoder. */
    data class Seek(val fromMs: Long, val preRolled: Boolean)

    /** A seek to [targetMs], the player's decoder [decoded] or not. */
    fun seek(targetMs: Long, decoded: Boolean): Seek =
        if (decoded && targetMs >= MS + PAST_MS) Seek(targetMs - MS - PAST_MS, preRolled = true)
        else Seek(fresh(targetMs), preRolled = false)

    /** Where a fresh decoder for [targetMs] is sent: [FRESH_MS] early. */
    fun fresh(targetMs: Long): Long = maxOf(0L, targetMs - FRESH_MS)
}
