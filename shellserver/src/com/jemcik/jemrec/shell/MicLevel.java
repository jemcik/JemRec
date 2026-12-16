package com.jemcik.jemrec.shell;

/**
 * Your side of a call recorded through the mixer (Voip.Capture: a messenger
 * call, or a phone call that plays through the mixer), raised where it comes
 * in quiet; where it comes in loud enough it is left sample for sample as it
 * was. While the other side talks, their voice coming back into your
 * microphone, as on the speaker, is brought down under their side (THEIR
 * VOICE IN YOUR MICROPHONE, below), and with it any of yours it cannot be
 * told from. The other side is brought down to meet yours where it comes in
 * much louder (THE OTHER SIDE).
 *
 * WHY. That side is the plain microphone (Voip.Capture.mic), and how loud it
 * comes is the phone's own choice. In a messenger call, Qualcomm's driver as
 * LineageOS builds it for the Snapdragon 845 puts every capture on the call's
 * microphone path, ours too, and on speaker on its "back mic", tuned by the
 * ROM (android_hardware_qcom_audio, lineage-23.2-caf-sdm845 d5ad5c1,
 * platform.c, platform_get_input_snd_device; read 2026-12-12). Issue #198, a
 * POCO F1: the owner's voice hard to hear, while the other side, which comes
 * levelled by the call app, was loud. The Honor raises it on speaker instead:
 * the owner counting in a WhatsApp call came in at -23.1 dBFS at the ear and
 * -20.1 dBFS on speaker (2026-12-12).
 *
 * HOW, for each block the capture reads (20 ms):
 * - Your speech: a block 10 dB over your side's own noise floor and over
 *   -60 dBFS, with a fifth of its power or more over 150 Hz: under that it is
 *   a rumble - a table, wind, a hand on the phone (RUMBLE_SHARE). The
 *   floor is your quietest block of the last 5 s, as noise trackers take
 *   the minimum over a window ("minimum statistics", Martin,
 *   IEEE Trans. Speech Audio Process. 9(5), 2001): speech has pauses, so the
 *   minimum is the noise. It falls at once, and rises within 5 s when the
 *   noise does, as on walking out into a street. Not sooner: on speaker the
 *   room's echo fills the gaps between your words, and a 2 s window read
 *   that as the noise rising in every sentence, the gain dropping with it
 *   (review, 2026-12-12: 31% of the blocks of speech 3 dB or more under the
 *   rest). WebRTC's noise floor is taken over 5 s for that reason, never
 *   under 2 s: "A too small value may cause noise level overestimation"
 *   (noise_level_estimator.cc). The blocks while the other side talks are
 *   left out of it, so the 5 s are 5 s of their silence.
 * - The other side talking: their block over -50 dBFS, and for 0.4 s after
 *   it, or 0.1 s if your microphone has gone quiet since, within 6 dB of
 *   its floor; or until you are heard over their voice's echo (THEIR VOICE
 *   IN YOUR MICROPHONE).
 *   On speaker their voice leaks into your microphone. Without the call
 *   app's echo cancellation it cannot be taken out, so it is not taken
 *   for your voice: as they start to talk your raise drops within 2.5 ms to
 *   what keeps their voice in your microphone 14 dB under their side, and
 *   their voice is brought down where it is shown to come in (below), as it
 *   may reach your microphone in the same block as their copy; the whole
 *   raise comes back over 0.2 s once the hold is over. The hold lasts
 *   while their voice and the room's echo of it come in: until they die
 *   away, the microphone is not quiet. Where none of it
 *   comes in, the hold ends at 0.1 s, so a reply as quick as most is raised
 *   (turn gaps: a median of about 0.1 s, Stivers et al., PNAS 106(26), 2009,
 *   face to face). A fixed 0.4 s left the first half second of such a reply
 *   as it came (review, 2026-12-12). Some phones bring their voice into
 *   your microphone at the ear too: CallVault found a OnePlus's as loud as
 *   their copy, 60-76 ms after it (EchoAligner.kt, bcfab70, 2026-12-12);
 *   the hold lasts there too, if their voice comes within 0.1 s of their
 *   copy. One later, through a car kit, can bring a gap between their last
 *   words after their copy stops: where your kept raise cannot hold all of
 *   yours, that quiet ends the hold only once their voice has had time to
 *   come back (the learnt delay, below); before it is learnt, in their
 *   first turn, their last word can be raised with yours by up to 2 dB.
 *   Waiting there too would hold a quick reply as it came. Asking for the
 *   quiet at 0.1 s itself instead held a reply begun sooner - about half of
 *   them - until its first pause or 0.4 s, and still raised their word at
 *   0.18 s late (review, 2026-12-12).
 *   ShizuCallRecorder's ducking also ends its 0.4 s hold early,
 *   on the ducked side's own voice; here your voice is told from their
 *   leak by how far it stands over it, once that is learnt (below), and
 *   your microphone going quiet ends it too. At least 0.1 s:
 *   the pauses inside their speech, shorter, keep it held, so your noise
 *   does not rise and fall between their words.
 *   Their side as read can come after what your microphone hears of them:
 *   the microphone paces the reads, and up to 200 ms of their copy may wait
 *   behind it (Voip.Capture), started first. So what of their side has come
 *   and waits counts too, and the hold starts before their voice can reach
 *   your block (found testing the shorter hold, 2026-12-12). Not what has
 *   not come: their voice reaching your microphone before their copy
 *   reaches the recorder is not held - CallVault found it the other way
 *   round. And with their copy waiting, a reply ends the hold that much
 *   later: the file has their copy that much later too.
 * - Your level: your speech blocks' mean power over the last 3 s of your
 *   speech, a sliding window: the short-term loudness of loudness meters
 *   (EBU Tech 3341: 3 s, rectangular), here over your speech alone and only
 *   while the other side is quiet. Not a running mean: one of power keeps a
 *   loud stretch long - after a normal "hello" at -20 dBFS, a whisper at -40
 *   to -55 was raised by +3.1 dB at most over the 15 s of it (the Honor,
 *   2026-12-12); one of dB, which WebRTC takes
 *   (speech_level_estimator_impl.cc), sits under a voice's RMS without a
 *   speech detector to leave out the soft edges and breaths, and raised
 *   speech the Honor gives at -23 dBFS by +2 to +9 dB (review, simulated).
 *   In the window, a voice dropping from -20 to -45 is raised by +14.6 dB
 *   6 s on (MicLevelTest's voice).
 *   Nothing is raised before half a second of your speech is heard: a
 *   burst's first block, fading in, is no measure of a voice (with none, a
 *   voice at -23 dBFS was raised a little from its first block,
 *   MicLevelTest). Then no block counts as more than 10 dB over the median
 *   of your last second of speech, nor in that half second over 10 dB above
 *   its median block: a cough, a laugh, a knock or a phone set down is no
 *   measure of it either, while a voice that really changed is followed
 *   within half a second, as the median turns. Counted whole, a cough at
 *   -16 dBFS held a voice at -40 at +3.7 dB for 3 s of speech (4.4 s of the
 *   call), against +15.7, and a thump before your first words held it at
 *   +4.8 dB 4 s on, against +15.6 (simulated, 2026-12-12). WebRTC takes a
 *   level only from 12 blocks in a row its speech detector is sure of
 *   (agc2_common.h); with no detector, the median stands in. 1.18.1 capped
 *   at 10 dB over the 3 s window's mean, so the level of a voice back from
 *   a whisper rose for seconds.
 * - Back from a whisper: the gain never more than 3 dB over what your speech
 *   of the last half second asks (the target less its level), so your
 *   normal voice after a whisper is not raised as one: MicLevelTest's voice
 *   at +12.9 dB by the end of its first 20 ms, +2.2 at 0.14 s, none from
 *   0.24 s, its peaks held by the limiter (2026-12-14). 1.18.1 raised it
 *   +10.7 dB a second on, under 1 dB only 2.6 s on. A cough or a knock
 *   takes the raise away until it leaves that half second: back 0.8 s after
 *   the start of a knock of 0.1 or 0.3 s (simulated, 2026-12-14).
 * - The call moved, to the speaker, the earpiece or a headset (relearn):
 *   your voice comes through another microphone, at another level, and is
 *   learnt again, as is how loud their voice comes back into it. The gain
 *   goes back to 0 dB over a block.
 * - The gain: TARGET_DBFS less your level. Never under 0 dB, never over
 *   +18 dB, and never so much that your noise comes out over -50 dBFS. The
 *   noise is the mean of your blocks within 6 dB of the floor: the floor is
 *   the quietest block, under a real noise's mean, and a block further over
 *   it is a voice's edge or the room's own sound, not its hiss.
 *   It rises at most 6 dB a second and falls at up to 60: a noise that rose
 *   or a voice that got louder is not raised past the rules for long.
 * - No raised sample goes past -2 dBFS: a block whose peak would is given
 *   less gain, brought down by the first sample that would pass it, not in a
 *   step at the block's start; the cut gives way at 50 dB a second, as
 *   WebRTC's limiter's does (1 dB each 20 ms: kDecayFilterConstant,
 *   fixed_digital_level_estimator.cc). -2, not -1 (to 1.18.1): the Opus
 *   encoder comes next, and EBU Tech 3344 asks for a -2 dBTP limiter before it;
 *   Android's libopus is built in fixed point, with no soft clip, so a
 *   sample it reconstructs past full scale is cut flat (external/libopus
 *   Android.bp, opus_decoder.c). A sample peak, not a true one: a delay to
 *   find the peaks between samples would move your side against theirs.
 *   Loudness, after it, holds -2 dBTP wherever it raises the call.
 * - The gain moves sample by sample, across the block or, as they start to
 *   talk, across 2.5 ms, so a change does not click: WebRTC's limiter cuts
 *   within 0.5 ms (limiter.cc). At 0 dB the block is not touched; zeros
 *   stay zeros.
 *
 * THEIR VOICE IN YOUR MICROPHONE (1.18.2). On speaker their voice comes back
 * into your microphone, and with no echo canceller of ours it stays there.
 * 1.18.1 left it as it came: on the Honor's speaker (WhatsApp, 2026-12-13) it
 * came into your side 4 dB over their copy brought down, so they still
 * sounded louder; issue #198's speaker call had your side peak at 0.0 dBFS.
 * And the hold left you at 0 dB the whole time they talked, so every word of
 * yours over theirs stayed as quiet as it came. Now your voice is told from
 * theirs by how far it stands over their copy, as echo cancellers tell
 * double talk - Geigel's detector against a fixed loss, "usually 6 dB"
 * (patent US6775653, which learns its threshold instead, as US5577097 learns
 * the echo's loss) - the loss learnt here. Block by block:
 * - Their copy's level for it: its loudest of the last 150 ms, with what of
 *   it waits, then falling 60 dB a second (COPY_HOLD_S): their voice comes
 *   into your microphone up to 76 ms after its copy (CallVault, above), and
 *   the room's echo of it dies away after. Once their voice's delay is
 *   learnt (next), their copy as it was that long before, a block either
 *   side, counts too.
 * - The coupling, how far under that their voice comes into your
 *   microphone, learnt from their speech: the blocks their level counts
 *   (within 10 dB of it, not its tails), not a tone (TONE_SPREAD) nor a
 *   sound held at one level (HELD_DB), with sound in your microphone, and
 *   at each delay only where their copy that long before was near the
 *   loudest your microphone is read against (NEAR_COPY_DB). At
 *   each delay of 0 to 300 ms (ECHO_BLOCKS), and ahead of their copy as
 *   read to 200 ms (AHEAD_BLOCKS), the median of your microphone less the
 *   louder of that loudest and their copy's block over their last 4 s of
 *   such talk, counted from the blocks whose copy at that delay was such
 *   speech; the highest of the 26, once the longest delay has 1 s, and its
 *   delay the learnt one. The median, not
 *   under it: a 20th percentile took their voice for yours and raised it in
 *   up to 242 blocks of 857 (their copy read 100 ms after it). Over 4 s:
 *   their voice coming back louder with nothing said, the phone laid on a
 *   table, is learnt within their next 2 to 4 s of talk. Five recorded
 *   voices, simulated (2026-12-14, macOS voices, the leak high-passed at
 *   300 Hz with a room's echo, 4 to 18 dB under its copy): learnt within 1.3
 *   dB over the leak put in at 15 to 140 ms, 0.3 to 1.5 over at 170 to 300
 *   ms, 0.0 to 1.3 over with the copy read 40 or 100 ms after it.
 * - That it is their voice: your microphone must rise and fall with their
 *   copy (FOLLOWS_R) before anything is brought down. Talking through all of
 *   their talk, your voice is most of what the microphone hears while they
 *   talk and is learnt as the coupling; levels alone cannot tell it from
 *   their voice come back louder, and it held you down by up to 8 dB on a
 *   headset with no leak at all. Recorded speech: your voice through all of
 *   theirs, with none of theirs in your microphone or theirs 14 dB under
 *   yours, r under 0.5 throughout, 0.34 at most at the end (96 calls). Their
 *   voice followed in every call to 140 ms late, or with its copy read
 *   after it; 170 to 220 ms late in 50 of 60, 240 to 300 ms in 7 of 60,
 *   none from 320 ms. Until it follows, nothing is brought down: their first
 *   4.1 to 5.5 s of talk where it comes back 4 to 10 dB under its copy, at
 *   the start and after a route move; back 18 dB under - already about 12
 *   dB under their side as it comes, the duck asked about 2 dB - from their
 *   second turn (recorded speech, 2026-12-14).
 * - While they talk and you are not heard over them, your microphone is
 *   brought down by 14 dB and their side's cut, less how far under their
 *   copy their voice comes (couplingDb + cutDb + 14), 0 to 30 dB: their voice
 *   in it 14 dB under their copy's level as it goes in the file. Recorded
 *   speech, over their turns: 12.8 to 13.8 dB under their side at 15 to 140
 *   ms, 12.9 to 13.8 with the copy read after it, 6.0 to 14.1 where it
 *   follows at 170 to 220 ms, the least where it follows for part of the
 *   call. Down as the hold closes, within 2.5 ms; back
 *   over 0.2 s as it opens.
 * - Your raise kept while they talk, as far as what your microphone hears
 *   of them stays 14 dB under their side: the same sum read the other way
 *   (keptDb), once that is learnt: before, in their first 1.5 to 3 s of
 *   talk and as long after a move of the route, 1.5 to 4.5 s after one of the
 *   volume, it goes to 0 dB while they talk, as up to 1.18.1. At the ear or
 *   on a headset your gain then holds through their talk; raised only on
 *   your words over theirs, it flipped word by word, 8.4 to 9.5 times a
 *   second at a -35 dB coupling, and now none (review, recorded speech,
 *   2026-12-14). Their voice there is raised with yours to about 14 dB
 *   under their side, and no further, with the copy read after it too
 *   (AHEAD_BLOCKS).
 * - You heard over them: your block 9 dB over their copy's level plus the
 *   coupling. A block at once, not two in a row: asked for two, their voice
 *   was raised in no more blocks, and your words over theirs lost one each
 *   (simulated); a knock in your room, one loud block, is held by the
 *   half-second ceiling above (MicLevelLeakTest). Not 6: their voice was
 *   then raised in up to 25 blocks of 857 with their copy read 100 ms after
 *   it, 3 to 10 with it 15 ms after or read 40 ms after (simulated,
 *   2026-12-14). Then your raise as if they were quiet, across the block;
 *   once heard over their echo after they stop, the hold is over. Your level
 *   still learns only while they are quiet. Recorded speech is less even
 *   than the tests' voices: many of your words within about 20 dB of their
 *   voice in your microphone are brought down (the cost, below).
 * - Learnt again with your level when the call moves (relearn), and alone
 *   when the call's volume moves (volumeChanged).
 * The cost, stated: where their voice comes into your microphone within
 * about 20 dB of yours or louder (a loud speaker, you far from the phone),
 * your words over theirs cannot all be told from it and many are brought
 * down with it. Recorded speech, your words' blocks while they talk,
 * breaking in: 7 dB over it, up to all brought down, by up to 12 dB; 12 dB
 * over it, their voice back 4 dB under its copy (a loud speaker), up to
 * 90%, by up to 12 dB; 13 dB over it, 10 dB under its copy, up to two
 * thirds, by up to 6 dB, 2 on average; 18 dB over, up to 25%. Talking
 * through all of their talk: 7 dB over it, up to 64%, by up to 15 dB; 12
 * dB over on a loud speaker, up to 42%, by up to 18 dB; 13 dB over, up to
 * 20%; 18 dB over, up to 9% (2026-12-14). The report says how long you
 * were heard over them. A headset or an earpiece with little of their
 * voice in it: little or nothing brought down. A duck graded by how far a
 * block stands over their voice, as WebRTC's suppressor grades its gain
 * (enr_transparent to enr_suppress, suppression_gain.cc), kept more of your
 * words 13 dB over (58% at least, against 48, on the code before
 * NEAR_COPY_DB) but left their voice up to 4.6 dB louder with the copy
 * read after it (simulated, 2026-12-14). Their first 4 to 5.5 s of talk,
 * at the start and after each move of the route, come as they are, and
 * their next 1.5 to 4.5 s after a move of the volume; in their first turn,
 * before its delay is learnt, their voice 280 to 300 ms late can be raised
 * with yours by up to 2 dB for 60 ms at a word's end. Their voice 240 ms or
 * more late is seldom shown to follow and is left as it came, never raised
 * to 320 ms (1 block of 857 at 320); past 320 ms its delay is not learnt,
 * and the kept raise lifts it in up to 106 blocks of 888. Their voice louder
 * with nothing said is taken for you over them until the coupling catches
 * up. A ring or music that wavers in level, a tremolo, or a long one of
 * notes rising over about 100 ms or more, is taken for a voice and teaches as
 * one. Their voice heard over 200 ms before its copy is read is not learnt
 * ahead (AHEAD_BLOCKS).
 * Prior art: ShizuCallRecorder (PcmVadDuckingProcessor) turns a side down by
 * 7 dB while only the other talks, letting it back over 200 ms in double
 * talk; CallVault #69 (EchoAligner.kt) delays its clean copy to land on the
 * echo in its mono mix, never lowering it - our file keeps the two apart, so
 * the echo is the level problem here; its search for the echo spans 250 ms.
 * WebRTC's echo canceller (AEC3) takes the echo out with a frequency-domain
 * filter adapted every 4 ms block (adaptive_fir_filter.h, aec3_common.h);
 * not ported to the recorder.
 *
 * THE OTHER SIDE, brought down to meet yours (1.18.1, 1.18.2). Issue #198
 * again, on 1.18: an outgoing Messenger call on the POCO's speaker raised
 * your side by +6.0 dB on average, up to +15.4 - your voice in at -28.9 dBFS,
 * out at about -23 (inferred) - while their side read -17.9 dB over the whole
 * call (the reporter's call report, 2026-12-13). The raise had stopped at
 * the target, not the cap. The Honor's 35 messenger calls had the other side
 * at a median -17.4 dBFS, yours -18.6 (2026-11-16): where it comes that
 * loud, your side raised to -25 sits well under it. Raising yours to theirs
 * would push a voice's peaks into the limiter: WebRTC aims a voice's level
 * 5 dB under full scale less a margin for its peaks that it keeps between 12
 * and 25 dB (headroom_db; its saturation protector's kMinMarginDb and
 * kMaxMarginDb). Bringing theirs down cannot clip. So, block by block
 * ({@link #balance}):
 * - Each side's level over its last 10 s of sound: yours as the level
 *   counts it, past the warm-up, as it goes into the file - the raise it
 *   asks applied; theirs, each block over -50 dBFS, as the file gets it.
 *   Their first half second capped at 10 dB over its median, and after that
 *   no block of either counted over 10 dB above the median of its side's
 *   last second: a 0.3 s bang at -2 dBFS moves the cut under 1.5 dB. 10 s,
 *   not 3: this is a balance between two people, not a gain riding each
 *   phrase, nor one that moves their side up and down as you raise or drop
 *   your voice; a shout of a second or more counts, and moves the cut for
 *   its 10 s (a second at -2 dBFS, 5.0 dB, MicLevelBalanceTest).
 * - Weighted for the ear, as loudness meters do (ITU-R BS.1770-4's
 *   K-weighting, for the measure only; nothing heard changes): a 30 Hz
 *   rumble at -29 dBFS on your microphone, a table or wind, does not count
 *   as your voice - your voice ends within 1.5 dB of theirs
 *   (MicLevelBalanceTest); a rumble alone is not your voice at all (above).
 *   1.18.1 compared plain power.
 * - Each window's mean over its blocks no more than 10 dB under the mean of
 *   them all (BS.1770's relative gate, over its 400 ms blocks; here 20 ms,
 *   so the quiet tails of words drop out too): once their voice is there,
 *   a quiet calling tone before the answer and the quiet tails of words
 *   drop out. After a tone at -40 dBFS the cut is 8.1 of 9.3 dB 8 s after
 *   the answer and full by 12 s; 1.18.1's was 0.3 at 12 s, the tone
 *   holding their level low for half a minute (MicLevelBalanceTest,
 *   2026-12-14). On both windows, so the same voice reads the same on
 *   each.
 * - Their side is brought toward yours as it goes into the file, so where
 *   the raise falls short - held back by your noise, or +18 dB not enough -
 *   they follow you down; but their level never under -31 dBFS (6 dB under
 *   the target): balanced first, since a quiet file can be turned up and a
 *   lopsided one cannot, but not a whole call near silence for a voice that
 *   barely came in. 1.18.1 stopped them at -25, the two left apart.
 * - Up to 3 dB over yours, it is left as it came. From 3 to 6 dB over, the
 *   cut grows twice as fast as the gap, so it never jumps; from 6 dB, it is
 *   the whole gap. At most 18 dB, the raise's own most: a copy at -7 dBFS
 *   still meets a voice raised to -25. 1.18.1's 10 left a copy louder than
 *   -15 dBFS over you. It does not ask whether your side was raised.
 * - The cut moves at most 6 dB a second, as WebRTC's gain does, across each
 *   block. It holds where it is until 1.5 s of your speech (the warm-up and
 *   a second) and a second of theirs are heard, and after your level is
 *   learnt anew, until 1.5 s of your speech is heard again. It is applied on
 *   every read, with the microphone or without, so their side never jumps as
 *   the microphone is dropped or opened again. At 0 dB their side is not
 *   touched; zeros stay zeros.
 * - Their level is kept across a route change; yours is learnt again with
 *   it. AOSP gives an output to a remote submix for a policy's mix fixed
 *   volume (SwAudioOutputDescriptor::isFixedVolume, "unit gain if
 *   rerouting to external policy", AudioOutputDescriptor.cpp, frameworks/av
 *   main, read in the code 2026-12-13), so their copy should not follow the
 *   call's volume. On the Honor, 2026-12-13, three steps down did not lower
 *   it; on the emulators a messenger stand-in's copy of a tone reads the
 *   same on 14 to 17 (the emulator checks' logs, 2026-11-20 to 12-12).
 * The costs: where your microphone is quiet, the whole file is quieter,
 * their side down to -31 dBFS; a loud calling tone before a quieter voice
 * holds their level high, and their voice brought down too far, until 10 s
 * of their sound has passed: gone 26 s after the answer in turns
 * (MicLevelBalanceTest, 2026-12-14).
 * Prior art: Auphonic's multitrack leveller brings every speaker to a
 * similar loudness; ShizuCallRecorder (PcmVadDuckingProcessor) brings both
 * sides to -22.3 dBFS block by block, raising and lowering, which here
 * would change both sides on every phone, balanced ones too. WebRTC's level
 * counts only frames its speech detector is sure of (agc2_common.h); with no
 * detector, the gate stands in.
 *
 * Where the figures come from. WebRTC's gain control (AGC2, adaptive
 * digital; api/audio/audio_processing.h, main 4c41299c47, read 2026-12-12)
 * changes its gain by at most 6 dB a second and keeps the noise it puts out
 * under -50 dBFS, with a limiter after it. It works after echo cancellation;
 * here the raise held off while the other side talks, and their voice in
 * your microphone brought down, stand in for it.
 * ShizuCallRecorder (0205f73, PcmVadDuckingProcessor) levels both sides of
 * its calls toward -22.3 dBFS, by up to +18 dB, and turns a side down while
 * the other talks. The target sits 2 dB under the Honor's own speech at the
 * ear (above), so a phone that already gives a voice that loud is not touched.
 *
 * Plain Java, tested off the phone (MicLevelTest, MicLevelBalanceTest,
 * MicLevelLeakTest). One reader thread calls {@link #level} and
 * {@link #balance}; the report's getters may be called from another.
 */
final class MicLevel {

    /** Where your speech is raised to. */
    static final double TARGET_DBFS = -25;
    static final double MAX_GAIN_DB = 18;
    /** The loudest your noise may come out. */
    static final double NOISE_OUT_MAX_DBFS = -50;
    static final double RISE_DB_PER_S = 6;
    static final double FALL_DB_PER_S = 60;
    /** How fast the limiter's cut gives way. */
    static final double RELEASE_DB_PER_S = 50;
    /** -2 dBFS, as a whole sample, so a peak raised to it does not round
     *  past it: no raised sample goes past it. */
    static final double LIMIT = Math.floor(32768 * Math.pow(10, -2 / 20.0));

    static final double SPEECH_OVER_FLOOR_DB = 10;
    static final double SPEECH_MIN_DBFS = -60;
    /** A block quieter than this is no sound at all, and says nothing of
     *  the floor: a microphone the guard gave back, or Android silenced,
     *  reads zeros. */
    static final double NO_SOUND_DBFS = -90;
    static final double FLOOR_WINDOW_S = 5;
    /** The window is kept as the minima of its parts, so it slides. */
    private static final int FLOOR_PARTS = 4;
    static final double LEVEL_SECONDS = 3;
    /** The most a block counts over the median of its side's last second
     *  of sound, past the warm-up; and in the warm-up, over its median. */
    static final double LEVEL_OUTLIER_DB = 10;
    /** The span that median is taken over. */
    static final double RECENT_S = 1;
    static final double NOISE_SECONDS = 1;
    static final double NOISE_SPREAD_DB = 6;
    /** Your speech heard before anything is raised. */
    static final double WARM_UP_S = 0.5;
    /** The raise never more than this over what your speech of the last
     *  SHORT_S asks. */
    static final double SHORT_OVER_DB = 3;
    static final double SHORT_S = 0.5;

    /** Their side, talking. */
    static final double THEIRS_TALK_DBFS = -50;
    static final double THEIRS_HOLD_S = 0.4;
    /** The hold's least, even with your microphone quiet. */
    static final double MIN_HOLD_S = 0.1;
    /** How fast your raise goes, and their voice in your microphone is
     *  brought down, as they start to talk. */
    static final double CLOSE_S = 0.0025;
    /** Block times summed land on 0.1 s, 0.4 s or 0.5 s or a hair either
     *  side: compared with this margin, each ends at its own block (the
     *  hold of 0.1 s after its fifth, not its sixth). */
    private static final double EPS = 1e-9;
    static final double OPEN_S = 0.2;

    /** The balance's look at each side: its last 10 s of sound. */
    static final double BALANCE_SECONDS = 10;
    /** BS.1770's relative gate: a side's level over its 10 s counts the
     *  blocks no more than this under the mean of them all. */
    static final double GATE_DB = 10;
    /** Each side heard this long before their side is brought down: yours
     *  past its warm-up, so 1.5 s of your speech; theirs with its own. */
    static final double BALANCE_HEARD_S = 1;
    /** Their side left as it came up to this far over yours. */
    static final double BALANCE_FREE_DB = 3;
    /** From this far over yours, brought down by the whole of it. */
    static final double BALANCE_FULL_DB = 6;
    static final double MAX_CUT_DB = 18;
    /** Their side never brought under this: 6 dB under where yours is
     *  raised to. */
    static final double THEIRS_FLOOR_DBFS = TARGET_DBFS - 6;
    static final double CUT_DB_PER_S = 6;

    /** Their voice in your microphone brought down to this far under their
     *  side as it goes in the file, at its median block; and your raise kept
     *  while they talk only as far as it stays this far under (keptDb). */
    static final double LEAK_UNDER_DB = 14;
    static final double MAX_DUCK_DB = 30;
    /** Your block this far over the median of what of them your
     *  microphone hears: you, heard over them. */
    static final double OVER_LEAK_DB = 9;
    /** How what of them your microphone hears is learnt: its median over
     *  their last 4 s of talk, once 1 s of it is heard. */
    static final double COUPLING_SECONDS = 4;
    static final double COUPLING_HEARD_S = 1;
    /** And at each delay of their voice behind their copy, 0 to
     *  ECHO_BLOCKS - 1 blocks (300 ms), the highest taken, and its delay the
     *  learnt one: the median of every block of their talk counted the first
     *  blocks of each phrase, where a late echo has not come yet, and learnt
     *  it low; recorded speech back 220 to 300 ms late was then taken for you
     *  over them and raised in up to 76 blocks of 857, by up to 7.7 dB, where
     *  1.18.1 raised none (review, simulated, 2026-12-14; 50 dB low and up to
     *  8 dB on the tests' voice). To 240 ms, a voice back 240 to 300 ms late
     *  was raised in up to 36 blocks of 931, by up to 7.6 dB, at the end of
     *  its phrases (the same review, another voice). CallVault searches about
     *  the same span ("Search up to 250 ms; the reports measured 59 and 75
     *  ms", EchoAligner.kt, bcfab70). With AHEAD_BLOCKS, its 26
     *  medians cost about 90 us a block on a Mac, 127 in all: 0.64% of the
     *  block's 20 ms (2026-12-14). */
    static final int ECHO_BLOCKS = 16;
    /** And at each delay of their voice ahead of their copy as read, 1 to
     *  AHEAD_BLOCKS blocks (200 ms): Voip.Capture keeps up to 200 ms of their
     *  side waiting (MAX_AHEAD), and where some waits, your microphone hears
     *  their voice before its copy is read. Each block of their copy is
     *  paired, once judged, with the blocks of your microphone before it too,
     *  as the follow check pairs them (followMicBefore). Before, every block
     *  was read against copyDb, which holds the loudest of what waits, at
     *  delay 0, where NEAR_COPY_DB saw only that loudest: their soft
     *  syllables after a loud one, heard while the loud one waited, taught
     *  the coupling up to 18 dB low (9 to 18 from 140 ms late), and their
     *  voice was raised by up to 7.6 dB (their copy read 100 to 200 ms after
     *  it; review, simulated, 2026-12-14). Recorded speech read 40 or 100 ms
     *  late: learnt 2.4 dB under to 0.1 over, and your raise kept while they
     *  talk lifted their voice by up to 1.9 dB in up to 281 blocks of 857;
     *  now 0.0 to 1.3 over, and none (five voices, 2026-12-14). Not past 200
     *  ms, all that waits: their voice heard 240 to 300 ms before its copy is
     *  read, back 18 dB under, was raised in up to 523 blocks of 1421, back 4
     *  or 10 dB under in 16 at most; 220 ms before, in none (five voices,
     *  simulated, 2026-12-14). */
    static final int AHEAD_BLOCKS = 10;
    /** Your microphone shown to follow their copy: Pearson's r of the two,
     *  block by block in dBFS over their last FOLLOW_SECONDS of talk, once
     *  FOLLOW_HEARD_S of it is heard, at the best delay of either up to
     *  LAG_BLOCKS - 1 blocks: their voice comes into your microphone up to 76
     *  ms after their copy is given (CallVault), and that copy may be read up
     *  to 200 ms after (Voip.Capture). Over 4 s from their first second, at
     *  0.4, your voice talking through theirs with no leak passed in about
     *  three quarters (34 or 35) of 48 simulated calls, for up to about 22%
     *  of their talk; over 12 s from 4 s, at 0.5, in none, while their voice
     *  4 to 12 dB under its copy passed for 79 to 86% of their talk counted
     *  from the call's start (recorded speech, review, 2026-12-14). Delays
     *  out to 200 ms let your voice through theirs pass in 4 of 48 calls, for
     *  up to 26% of their talk; out to 240 ms, up to a third. */
    static final double FOLLOWS_R = 0.5;
    static final double FOLLOW_SECONDS = 12;
    static final double FOLLOW_HEARD_S = 4;
    static final int LAG_BLOCKS = 8;
    /** A block of your side with under RUMBLE_SHARE of its power over
     *  RUMBLE_HZ is a rumble - a table, wind, a hand on the phone - not your
     *  voice: 0 to 0.3% of six recorded voices' blocks, against 95 to 100%
     *  of a rumble's under 80 Hz, with hiss 15 to 40 dB under it; a rumble
     *  from 100 to 200 Hz is not told from a deep voice (2026-12-14). Taken
     *  by its level for a voice, a rumble alone took their side down to -31
     *  dBFS (review, simulated). A mean frequency was tried first: it weighs
     *  each frequency by its square, and hiss 40 dB under a 50 Hz rumble
     *  read it as 118 Hz. */
    static final double RUMBLE_HZ = 150;
    static final double RUMBLE_SHARE = 0.2;
    /** A block of their copy this narrow (Shape.spread, low-passed at
     *  LOW_PASS_HZ) is a tone - a ringing or dial tone, from -20 to -50 dBFS
     *  whatever its phases: 425 Hz 0.01; 440 and 480 Hz 0.16, their beat
     *  skewing a 20 ms block; 350 and 440 Hz 0.18; 400 and 450 Hz 0.03; 400
     *  Hz fully modulated 16.7 or 25 times a second 0.29 or 0.23, but for
     *  0.30 at -50 dBFS in about one block in a thousand; three tones 25 Hz
     *  apart 0.25, 0.30 at -60 dBFS - not a voice: 0.65 for the tests'
     *  voice, and 0.9 to 4.6% of the blocks of five recorded voices that
     *  would teach (within 10 dB of their level) under 0.3, which then teach
     *  nothing (2026-12-14). Not every ring: the three-tone special
     *  information tone passes 0.3 in one block of its 0.82 s cycle at some
     *  alignments, and 400 Hz switched on and off 16.7 or 25 times a second
     *  in up to all of its blocks, 61 to 85% on average, by where its edges
     *  cut the wave; to this rule those blocks are a voice's. It teaches no
     *  coupling: a phone's speaker may give a 425 Hz tone back 20 dB under
     *  where it gives a voice back 10 (review, simulated, not measured), and
     *  learnt from the tone, their voice after the answer was taken for
     *  yours and raised. WebRTC's echo canceller adapts no filter while the
     *  far end is narrowband ("Do not update the filter if the render is not
     *  sufficiently excited", refined_filter_update_gain.cc,
     *  render_signal_analyzer.cc). */
    static final double TONE_SPREAD = 0.3;
    /** A copy block teaches the coupling at a delay only where it is this
     *  close to copyDb then, or louder; and each of your microphone's blocks
     *  is read against the louder of copyDb and that copy block. A soft
     *  syllable after a loud one, its echo read against the loud one, read 7
     *  to 23 dB low, most 13 to 17; their level, its loud blocks capped near
     *  the median of the soft ones (LEVEL_OUTLIER_DB), let such syllables
     *  past GATE_DB: their voice loud for 100 or 150 ms, then 15 or 18 dB
     *  softer for 300 or 250 ms, was learnt 9 to 16 dB low, taken for you
     *  over them and raised by up to 7.6 dB, 1.5 to 4.5 dB under their own
     *  side (MicLevelLeakTest, 2026-12-14). One-sided: a block louder than
     *  copyDb then - their voice back after its 150 ms hold - teaches, read
     *  against itself; held to 3 dB both ways, some delays never had their
     *  second and nothing was learnt. Read against copyDb alone, past that
     *  hold, a loud block followed by soft ones read up to 8 dB high, 300 ms
     *  late (review, simulated). Recorded speech, five voices (2026-12-14):
     *  learnt 0.1 to 1.3 dB over the leak put in at 15 to 140 ms, 0.0 to 1.3
     *  over with the copy read 40 or 100 ms after it, 0.3 to 1.5 over at 170
     *  to 300 ms; before, 1.0 under to 0.0, 3.7 to 0.8 under, and 0.5 under
     *  to 1.2 over. */
    static final double NEAR_COPY_DB = 3;
    /** A block of their copy on a straight line in dB with its last
     *  HELD_BLOCKS, each second difference within HELD_DB - a level held, or
     *  dying away at one rate - is a sound held, and so is each of the
     *  HELD_HANG_BLOCKS after one: a ring's notes, their decay, the step to
     *  the next, a ringing or dial tone of one frequency. Not a voice: not
     *  counted in the follow check, and it teaches nothing - judged for that
     *  when its line is seen, HELD_BLOCKS later, so the blocks that start a
     *  held run teach nothing either. 2.0 to 18.5% of the blocks of five
     *  recorded voices that would teach (3.0 to 22.7% with TONE_SPREAD's),
     *  none of the tests' voice, all of a melodic ring's; their voice learnt,
     *  followed and brought down as before, within 0.8 dB (2026-12-14). A
     *  melodic ring, back 24 dB under its copy, taught the coupling and the
     *  delay - a held level gives the same median at every delay - and their
     *  voice after the answer, back 8 dB under, was taken for you over them
     *  and raised by up to 11.7 dB for 3.3 s (MicLevelLeakTest). Held flat
     *  alone (each block within 0.3 dB of the last four), notes decaying 3 to
     *  48 dB a second or 0.25 to 1 dB apart taught it again, up to 109 blocks
     *  raised; judged as each block came, each burst's first four blocks
     *  taught: a 60 s ring raised their voice in 40 blocks by up to 11.7 dB,
     *  notes rising over 20 or 40 ms in 11 to 36 (reviews, simulated,
     *  2026-12-14). The hangover, 6 blocks: with 4, a 60 s ring of notes
     *  rising over 40 or 80 ms taught it again, 11.7 dB raised; 5 is the
     *  least that held them, and a block more is kept (MicLevelLeakTest,
     *  2026-12-14). Not caught: a ring wavering 1 dB or more, a tremolo, and
     *  a long ring of notes rising over about 100 ms or more (125 ms over 10
     *  s), which teach as a voice - their rise neither held nor near a held
     *  stretch; a hangover of 12 blocks held them to 120 ms (150 over 10 s),
     *  not past. WebRTC's echo canceller has a hangover too, each on its own
     *  safe side: it calls a band stationary only once it has been so for
     *  kHangoverBlocks (stationarity_estimator.cc), where this keeps a held
     *  verdict past the line; and what it calls stationary is a far end near
     *  its own noise. */
    static final double HELD_DB = 0.3;
    static final int HELD_BLOCKS = 4;
    static final int HELD_HANG_BLOCKS = 6;
    /** Their copy's loudest of the last COPY_HOLD_S, then falling this
     *  fast: their voice 280 ms late is still under it by the 9 dB of
     *  OVER_LEAK_DB; 300 ms late, one block at each word's end is not, and
     *  the copy at the learnt delay holds it (heardDb). Falling from each
     *  block's own level, their voice stepping down 16 dB, back 180 ms late,
     *  was raised 4 dB (MicLevelLeakTest), and recorded speech 140 to 240 ms
     *  late in up to 7 blocks of 857. Held 250 ms, your reply in their echo
     *  was raised 0.1 s later (2026-12-14). Falling 120 dB a second, their
     *  soft syllables taught a coupling of -7.1 dB, against -6.0 to -6.6,
     *  and dropping at once, their voice 300 ms late was raised 4 dB
     *  (MicLevelLeakTest); 30 dB a second changed nothing measured: their
     *  voice raised in no block, the rest within 0.5 dB and 0.1 s (100 calls
     *  of recorded speech, 2026-12-14). */
    static final double COPY_HOLD_S = 0.15;
    static final double COPY_DECAY_DB_PER_S = 60;

    private final int rate;

    /** Your noise floor, dBFS; NaN until a block with sound. */
    private double floorDb = Double.NaN;
    /** The quietest block of each part of the floor's window, dBFS. */
    private final double[] partMin = new double[FLOOR_PARTS];
    private int part;
    private double partSeconds;
    /** Your speech's mean power over the window below, in squared
     *  samples; NaN until heard. */
    private double levelPower = Double.NaN;
    /** Your speech heard since the level was last learnt anew, seconds. */
    private double levelSeconds;
    /** Your noise's mean power, in squared samples; NaN until heard. */
    private double noisePower = Double.NaN;
    /** The gain your level asks for, dB, before the other side's hold. */
    private double wantDb;
    /** 1 while yours is the turn (they are quiet, or you are heard over
     *  them), 0 while they talk. */
    private double open = 1;
    /** Seconds since the other side last talked. */
    private double sinceTheirs = Double.POSITIVE_INFINITY;
    /** Their talk and the hold after it over. */
    private boolean pastHold = true;
    /** Your microphone quiet at some block since they last talked. */
    private boolean quietSince;
    /** CLOSE_S, in samples. */
    private final int closeSamples;
    /** Your speech's last LEVEL_SECONDS, each block as counted. */
    private final Window window = new Window(LEVEL_SECONDS);
    /** Your speech's last RECENT_S, each block as it came: plain, and
     *  K-weighted, each to cap the windows measured so. */
    private final Window yoursRecent = new Window(RECENT_S);
    private final Window yoursRecentK = new Window(RECENT_S);
    /** Your microphone's last SHORT_S, your speech as it came, NaN for a
     *  block without it. */
    private final Window yoursShort = new Window(SHORT_S);
    /** Your speech for the balance: the blocks the level counts, past its
     *  warm-up, K-weighted, as they go into the file, over BALANCE_SECONDS. */
    private final Window yoursLong = new Window(BALANCE_SECONDS);
    /** Their sound as it goes in the file, K-weighted, over BALANCE_SECONDS. */
    private final Window theirsLong = new Window(BALANCE_SECONDS);
    /** The same blocks, plain: for THEIRS_FLOOR_DBFS. */
    private final Window theirsLongPlain = new Window(BALANCE_SECONDS);
    /** Their sound's last RECENT_S, each block as it came, plain and
     *  K-weighted. */
    private final Window theirsRecent = new Window(RECENT_S);
    private final Window theirsRecentK = new Window(RECENT_S);
    private final KWeight yoursK;
    private final KWeight theirsK;
    /** Their copy's spectral shape, measured anew each block. */
    private final Shape theirShape;
    /** Your side over RUMBLE_HZ. */
    private final HighPass yoursOverRumble;
    /** The cut their side's level and yours ask for, dB, 0 or more; held
     *  while either is not known. */
    private double cutWantDb;
    /** The cut on their side at the end of the last block, dB. */
    private double cutDb;
    /** Their copy's loudest of late, dBFS, as it came: what of it your
     *  microphone may hear now. */
    private double copyDb = -120;
    /** Their copy's last COPY_HOLD_S, each block's dBFS. */
    private final Window copyRecent = new Window(COPY_HOLD_S);
    /** Their level as it came, plain, dBFS: their 10 s window's, gated;
     *  NaN until known. */
    private double theirLevelDb = Double.NaN;
    /** Your microphone less the loudest of copyDb and their copy's own
     *  block j blocks before, dB, block by block over their last
     *  COUPLING_SECONDS of talk then. */
    private final Window[] couplingAt = new Window[ECHO_BLOCKS];
    /** The same, their copy's block read j + 1 blocks after
     *  (AHEAD_BLOCKS). */
    private final Window[] couplingAhead = new Window[AHEAD_BLOCKS];
    /** Whether each of their copy's last ECHO_BLOCKS blocks teaches the
     *  coupling, the newest judged HELD_BLOCKS before [echoAt]. */
    private final boolean[] teaches = new boolean[ECHO_BLOCKS];
    /** Their copy's last ECHO_BLOCKS blocks, dBFS as copyRecent keeps them,
     *  the newest at [echoAt]. */
    private final double[] copyBefore = new double[ECHO_BLOCKS];
    /** The same blocks as read, without what waits: what of each block
     *  your microphone hears at its delay. */
    private final double[] copyOwn = new double[ECHO_BLOCKS];
    private int echoAt;
    /** The delay, in blocks, of the highest of the coupling's medians: how
     *  late their voice comes back into your microphone; -1 until learnt,
     *  0 where it comes ahead of its copy (echoAhead). */
    private int echoBlock = -1;
    /** Blocks it comes ahead of its copy as read, 1 to AHEAD_BLOCKS; 0
     *  where it comes after, or until learnt. */
    private int echoAhead;
    /** Their talk's last FOLLOW_SECONDS, ungated, each block's dBFS as
     *  read: your microphone, and their copy j blocks before it; their copy,
     *  and your microphone j blocks before it. */
    private final Window followMic = new Window(FOLLOW_SECONDS);
    private final Window[] followCopy = new Window[LAG_BLOCKS];
    private final Window followCopyNow = new Window(FOLLOW_SECONDS);
    private final Window[] followMicBefore = new Window[LAG_BLOCKS];
    /** Each side's last LAG_BLOCKS blocks, dBFS as read, the newest at
     *  [historyAt]. */
    private final double[] copyHistory = new double[LAG_BLOCKS];
    /** Blocks since the last steady one of their copy (HELD_DB); large
     *  before the first. */
    private int sinceSteady = Integer.MAX_VALUE / 2;
    /** Whether each of their copy's last ECHO_BLOCKS blocks may teach, all
     *  but the held rule, which is judged HELD_BLOCKS later (teaches). */
    private final boolean[] mayTeach = new boolean[ECHO_BLOCKS];
    /** Your microphone's last AHEAD_BLOCKS + HELD_BLOCKS blocks, dBFS, NaN
     *  where there was no sound or before a move: taught at delays under
     *  HELD_BLOCKS, and ahead, once their copy's block is judged. */
    private final double[] pendingMicDb = new double[AHEAD_BLOCKS + HELD_BLOCKS];
    /** copyDb at each of those blocks (NEAR_COPY_DB). */
    private final double[] pendingCopyDb = new double[AHEAD_BLOCKS + HELD_BLOCKS];
    /** Where in pendingMicDb the newest block is; advanced, the oldest. */
    private int pendingAt;
    private final double[] micHistory = new double[LAG_BLOCKS];
    private int historyAt;
    private double followsR = Double.NaN;

    /** What the limiter took off the gain, dB, at most 0; coming back. */
    private double limitDb;
    /** The gain at the end of the last block, as a factor. */
    private double applied = 1;

    // For the report.
    private double maxGainDb;
    private long blocks;
    private double speechGainSum;
    private double speechPowerSum;
    private long speechBlocks;
    private double speechSeconds;
    private boolean theirsSounded;
    private double maxCutDb;
    private double whileTheyTalkPowerSum;
    private long whileTheyTalkBlocks;
    private long theirBlocks;
    private double theirPowerSum;
    private double theirCutSum;
    private boolean cutAtMost;
    private boolean cutAtFloor;
    private double maxDuckDb;
    private double duckSum;
    private long duckBlocks;
    private double overSeconds;
    private double couplingDb = Double.NaN;

    /** Their side lined up with their voice in your microphone, where it
     *  comes back late (EchoLineUp): the recording's, and learnt anew with
     *  the levels. */
    private final EchoLineUp lineUp;

    MicLevel(int rate) {
        this.rate = rate;
        this.lineUp = new EchoLineUp(rate);
        this.closeSamples = Math.max(1, (int) Math.round(rate * CLOSE_S));
        this.yoursK = new KWeight(rate);
        this.yoursOverRumble = new HighPass(rate, RUMBLE_HZ);
        this.theirsK = new KWeight(rate);
        this.theirShape = new Shape(rate);
        java.util.Arrays.fill(partMin, Double.POSITIVE_INFINITY);
        for (int j = 0; j < LAG_BLOCKS; j++) {
            followCopy[j] = new Window(FOLLOW_SECONDS);
            followMicBefore[j] = new Window(FOLLOW_SECONDS);
        }
        for (int j = 0; j < ECHO_BLOCKS; j++) {
            couplingAt[j] = new Window(COUPLING_SECONDS);
        }
        for (int j = 0; j < AHEAD_BLOCKS; j++) {
            couplingAhead[j] = new Window(COUPLING_SECONDS);
        }
        java.util.Arrays.fill(copyHistory, -90);
        java.util.Arrays.fill(pendingMicDb, Double.NaN);
        java.util.Arrays.fill(micHistory, -90);
    }

    /**
     * Your side's block: [frames] samples of [mine], raised in place. [theirs]
     * is the same stretch of the other side, [frames] interleaved stereo
     * frames, only read. [aheadDb]: the loudest 20 ms of their side already
     * come and not yet read, dBFS; -120 if none.
     */
    synchronized void level(short[] mine, short[] theirs, int frames, double aheadDb) {
        if (frames <= 0) {
            return;
        }
        blocks++;
        double seconds = frames / (double) rate;
        double peak = 0;
        double sum = 0;
        for (int i = 0; i < frames; i++) {
            int s = mine[i];
            sum += (double) s * s;
            peak = Math.max(peak, Math.abs(s));
        }
        double power = sum / frames;
        double blockDb = db(Math.sqrt(power));
        double kPower = yoursK.power(mine, 0, 1, frames);
        double overRumble = yoursOverRumble.power(mine, frames);
        theirShape.measure(theirs, 2, frames);

        double theirSum = 0;
        for (int i = 0; i < 2 * frames; i++) {
            theirSum += (double) theirs[i] * theirs[i];
        }
        double theirReadDb = db(Math.sqrt(theirSum / (2 * frames)));
        double theirDb = Math.max(theirReadDb, aheadDb);
        boolean theyTalk = theirDb > THEIRS_TALK_DBFS;
        theirsSounded |= theyTalk;
        // Their voice comes into your microphone up to 76 ms after their
        // copy (CallVault, a OnePlus earpiece): the loudest of the last
        // 150 ms, then falling as a room's echo does.
        copyRecent.keep(theirDb, seconds);
        historyAt = (historyAt + 1) % LAG_BLOCKS;
        copyHistory[historyAt] = Math.max(-90, theirReadDb);
        micHistory[historyAt] = Math.max(-90, blockDb);
        copyDb = Math.max(copyRecent.percentile(1), copyDb - COPY_DECAY_DB_PER_S * seconds);
        echoAt = (echoAt + 1) % ECHO_BLOCKS;
        copyBefore[echoAt] = theirDb;
        copyOwn[echoAt] = theirReadDb;
        boolean tone = theirShape.spread() < TONE_SPREAD;
        // A sound held at one level or dying away at one rate: the block
        // and its last HELD_BLOCKS as read on a straight line in dB, each
        // second difference within HELD_DB; and the HELD_HANG_BLOCKS after
        // one, a note's change (HELD_DB). As read, not with what waits: the
        // loudest of their waiting copy holds still across a word.
        boolean steady = theirReadDb > THEIRS_TALK_DBFS;
        for (int j = 0; j + 2 <= HELD_BLOCKS && steady; j++) {
            double now = copyHistory[(historyAt - j + LAG_BLOCKS) % LAG_BLOCKS];
            double one = copyHistory[(historyAt - j - 1 + LAG_BLOCKS) % LAG_BLOCKS];
            double two = copyHistory[(historyAt - j - 2 + LAG_BLOCKS) % LAG_BLOCKS];
            steady = Math.abs(now - 2 * one + two) <= HELD_DB;
        }
        sinceSteady = steady ? 0 : Math.min(sinceSteady + 1, Integer.MAX_VALUE / 2);
        boolean held = sinceSteady <= HELD_HANG_BLOCKS;
        // What of their copy your microphone may hear now: the held level,
        // and their copy as it was at the learnt delay, a block either side,
        // as their voice may come back later than the hold.
        double heardDb = copyDb;
        if (echoBlock >= 0) {
            for (int j = Math.max(0, echoBlock - 1); j <= Math.min(ECHO_BLOCKS - 1, echoBlock + 1); j++) {
                heardDb = Math.max(heardDb, copyBefore[(echoAt - j + ECHO_BLOCKS) % ECHO_BLOCKS]);
            }
        }
        if (theyTalk) {
            // For the report: on speaker, their voice coming into your
            // microphone.
            whileTheyTalkPowerSum += power;
            whileTheyTalkBlocks++;
        }
        boolean coupled = !Double.isNaN(couplingDb);
        sinceTheirs = theyTalk ? 0 : sinceTheirs + seconds;
        if (theyTalk) {
            pastHold = false;
            quietSince = false;
        } else if (!pastHold) {
            // Quiet at any block since they stopped, as your reply's own gap
            // before it is: a reply begun inside 0.1 s keeps every block
            // after loud. Asking for this block quiet held such a reply the
            // whole 0.4 s, half of all replies (review, 2026-12-12). With no
            // floor yet, never quiet. Where your raise would take their
            // voice in your microphone over LEAK_UNDER_DB under their side,
            // counted once it could have come back, at the learnt delay and
            // a block on: before it, the quiet of a pause in their words was
            // taken for yours, and their voice back 280 ms late was raised
            // by up to 4.6 dB as it came (MicLevelLeakTest, 2026-12-14).
            // Not where it would not: with no voice of theirs in your
            // microphone the delay learnt is the noise's, and waiting for it
            // left out their pauses' noise, the noise read 1.3 dB higher and
            // your raise 1.3 dB lower (MicLevelBalanceTest).
            boolean echoMatters = echoBlock >= 0 && couplingDb + cutDb + LEAK_UNDER_DB > -wantDb;
            if (!echoMatters || sinceTheirs > (echoBlock + 1) * seconds + EPS) {
                quietSince |= blockDb < floorDb + NOISE_SPREAD_DB;
            }
            pastHold = sinceTheirs > THEIRS_HOLD_S - EPS
                    || (sinceTheirs > MIN_HOLD_S - EPS && quietSince);
        }
        boolean theyAreQuiet = pastHold;

        if (blockDb >= NO_SOUND_DBFS && theyAreQuiet) {
            noteFloor(blockDb, seconds);
        }
        boolean speech = !Double.isNaN(floorDb) && blockDb >= SPEECH_MIN_DBFS
                && blockDb >= floorDb + SPEECH_OVER_FLOOR_DB && overRumble >= RUMBLE_SHARE * power;
        // You, heard over what your microphone hears while they talk, as
        // learnt: whatever it is, you are 9 dB over it. Judged against the
        // coupling lowered to bring nothing down, before their voice was
        // shown to follow, their
        // own voice cleared the bar: taken for yours, held from being
        // brought down and counted as you heard over them (review,
        // simulated, 2026-12-14). Taken below the coupling, their pauses'
        // level, a leak read ahead of its copy was raised by 15.7 dB
        // (MicLevelTest). One block is enough: asked for two in a row, their
        // voice was raised in no more blocks, while your words over theirs
        // lost a block each (recorded speech, simulated). A knock in your
        // room is held by the raise's half-second ceiling below.
        boolean over = !theyAreQuiet && coupled && speech && blockDb > heardDb + couplingDb + OVER_LEAK_DB;
        if (over && !theyTalk) {
            // Your reply, heard over their echo once they stopped: your turn,
            // the hold over, so its first pause is not held as theirs.
            pastHold = true;
        }
        // What of them your microphone hears, learnt from their speech, not
        // its quiet tails: the blocks their level counts (GATE_DB), where it
        // stands over your noise, and near the loudest your microphone is
        // read against (NEAR_COPY_DB). Nor from a tone (TONE_SPREAD). At each
        // delay, from the blocks whose copy that long before was such
        // speech (ECHO_BLOCKS).
        // Nor from a held sound: judged HELD_BLOCKS blocks late, as a steady
        // run is seen only at its end, so the blocks that start it - each
        // note's first, a burst's - teach nothing either; with no steady
        // block in the HELD_HANG_BLOCKS before it or the HELD_BLOCKS after.
        // Judged as they came, each burst of a ring taught at the ring's
        // level, and a 60 s ring taught it (review, simulated, 2026-12-14).
        mayTeach[echoAt] = theyTalk && !(theirDb < theirLevelDb - GATE_DB) && !tone;
        int judged = (echoAt - HELD_BLOCKS + ECHO_BLOCKS) % ECHO_BLOCKS;
        teaches[judged] = mayTeach[judged] && sinceSteady > HELD_BLOCKS + HELD_HANG_BLOCKS;
        // Each block read against the loudest of what your microphone may
        // hear of them then (copyDb) and their copy's own block: past the
        // 150 ms hold, copyDb has fallen under that block, and a loud one
        // followed by soft ones read up to 8 dB high, 300 ms late; ahead,
        // that block had not come (review, simulated, 2026-12-14). Taught
        // where that block is near copyDb (NEAR_COPY_DB).
        int pending = AHEAD_BLOCKS + HELD_BLOCKS;
        pendingAt = (pendingAt + 1) % pending;
        boolean learning = false;
        // Your microphone's blocks before the one just judged, and since it,
        // as they were: oldest first, AHEAD_BLOCKS ahead of it to
        // HELD_BLOCKS - 1 after.
        for (int i = 0; i < pending && teaches[judged]; i++) {
            double micDb = pendingMicDb[(pendingAt + i) % pending];
            double thenDb = pendingCopyDb[(pendingAt + i) % pending];
            if (!Double.isNaN(micDb) && copyOwn[judged] >= thenDb - NEAR_COPY_DB) {
                int j = i - AHEAD_BLOCKS;
                (j < 0 ? couplingAhead[-j - 1] : couplingAt[j])
                        .keep(micDb - Math.max(thenDb, copyOwn[judged]), seconds);
                learning = true;
            }
        }
        pendingMicDb[pendingAt] = blockDb >= NO_SOUND_DBFS ? blockDb : Double.NaN;
        pendingCopyDb[pendingAt] = copyDb;
        for (int j = HELD_BLOCKS; j < ECHO_BLOCKS && blockDb >= NO_SOUND_DBFS; j++) {
            int then = (echoAt - j + ECHO_BLOCKS) % ECHO_BLOCKS;
            if (teaches[then] && copyOwn[then] >= copyDb - NEAR_COPY_DB) {
                couplingAt[j].keep(blockDb - Math.max(copyDb, copyOwn[then]), seconds);
                learning = true;
            }
        }
        // Once the longest delay's median has its second (COUPLING_HEARD_S) -
        // the last to start, 300 ms of your microphone's blocks after delay 0:
        // the highest. Asked of each delay too, it took a wrong delay, up to
        // 6.8 dB low, for the first 0.2 s in 24 calls of 240, and changed
        // nothing else by over 0.1 dB or 0.1 s in 735 (reviews, recorded
        // speech, 2026-12-14).
        if (learning && couplingAt[ECHO_BLOCKS - 1].seconds() >= COUPLING_HEARD_S - EPS) {
            double learnt = Double.NEGATIVE_INFINITY;
            for (int j = -AHEAD_BLOCKS; j < ECHO_BLOCKS; j++) {
                Window at = j < 0 ? couplingAhead[-j - 1] : couplingAt[j];
                double median = at.percentile(0.5);
                if (median > learnt) {
                    learnt = median;
                    echoBlock = Math.max(0, j);
                    echoAhead = Math.max(0, -j);
                }
            }
            couplingDb = learnt;
        }
        // Not a tone's or a held sound's blocks either: a ring before the
        // answer, counted, held the duck off 8.3 to 9.7 s into their talk,
        // against 4.4 s with none (review, simulated, 2026-12-14).
        if (theyTalk && !tone && !held) {
            followMic.keep(micHistory[historyAt], seconds);
            followCopyNow.keep(copyHistory[historyAt], seconds);
            for (int j = 0; j < LAG_BLOCKS; j++) {
                int then = (historyAt - j + LAG_BLOCKS) % LAG_BLOCKS;
                followCopy[j].keep(copyHistory[then], seconds);
                followMicBefore[j].keep(micHistory[then], seconds);
            }
            if (followMic.seconds() >= FOLLOW_HEARD_S - EPS) {
                double best = Double.NaN;
                for (int j = 0; j < LAG_BLOCKS; j++) {
                    double r = Window.correlation(followMic, followCopy[j]);
                    best = Double.isNaN(best) || r > best ? r : best;
                    if (j > 0) {
                        r = Window.correlation(followMicBefore[j], followCopyNow);
                        best = Double.isNaN(best) || r > best ? r : best;
                    }
                }
                followsR = best;
            }
        }

        double countedK = kPower;
        boolean pastWarmUp = false;
        // A block over 10 dB above the median of your last second is no
        // measure of your voice: a cough, a knock.
        double outlier = yoursRecent.seconds() > 0
                ? yoursRecent.percentile(0.5) * Math.pow(10, LEVEL_OUTLIER_DB / 10) : Double.POSITIVE_INFINITY;
        if (speech && theyAreQuiet) {
            boolean warming = levelSeconds < WARM_UP_S - EPS;
            pastWarmUp = !warming;
            levelSeconds += seconds;
            if (warming) {
                window.keep(power, seconds);
                if (levelSeconds >= WARM_UP_S - EPS) {
                    // The warm-up over: none of its blocks counted over 10 dB
                    // above their median. The thump of a phone set down as
                    // the call goes to the speaker comes first, before any
                    // level to measure it by (review, 2026-12-12).
                    window.capToMedian(LEVEL_OUTLIER_DB);
                }
            } else if (power <= outlier) {
                // Not counted at all: counted 10 dB over the median, 0.3 s of
                // a bang moved the gain 1.7 to 2.4 dB for 3 s (review,
                // simulated, 2026-12-14). A voice that really rose counts
                // once the median turns, within half a second.
                window.keep(power, seconds);
            }
            yoursRecent.keep(power, seconds);
            levelPower = window.mean();
            if (pastWarmUp) {
                // The balance's own look at your voice, past the warm-up, as
                // it will go into the file once raised (below).
                countedK = Math.min(kPower, yoursRecentK.percentile(0.5) * Math.pow(10, LEVEL_OUTLIER_DB / 10));
            }
            yoursRecentK.keep(kPower, seconds);
        }
        // Counted whole, so a voice back from a whisper is answered within
        // 0.14 s. A knock looks the same in its first 0.1 s: it takes the
        // raise away until it leaves the half second, up to 0.8 s (review,
        // simulated, 2026-12-14). Counted no more than 10 dB over your last
        // second's median, the voice back from a whisper was still raised by
        // 11 dB 0.14 s on: the knock's cost is the smaller.
        yoursShort.keep(speech && (theyAreQuiet || over) ? power : Double.NaN, seconds);
        if (theyAreQuiet && blockDb >= NO_SOUND_DBFS && blockDb < floorDb + NOISE_SPREAD_DB) {
            // Never under the floor: after the noise rises, the mean starts
            // from the new floor, not from the quiet before.
            double floorPower = power(floorDb);
            noisePower = Double.isNaN(noisePower) || noisePower < floorPower ? Math.max(power, floorPower)
                    : noisePower + (power - noisePower) * Math.min(1, seconds / NOISE_SECONDS);
        }
        double cap = MAX_GAIN_DB;
        if (!Double.isNaN(floorDb)) {
            double noiseDb = Double.isNaN(noisePower) ? floorDb
                    : Math.max(floorDb, Math.min(floorDb + NOISE_SPREAD_DB, db(Math.sqrt(noisePower))));
            cap = Math.min(cap, NOISE_OUT_MAX_DBFS - noiseDb);
        }
        double asked = levelSeconds < WARM_UP_S - EPS ? 0 : TARGET_DBFS - db(Math.sqrt(levelPower));
        asked = Math.max(0, Math.min(cap, asked));
        if (pastWarmUp) {
            yoursLong.keep(countedK * Math.pow(10, asked / 10), seconds);
        }
        if (asked > wantDb) {
            wantDb = Math.min(asked, wantDb + RISE_DB_PER_S * seconds);
        } else {
            wantDb = Math.max(asked, wantDb - FALL_DB_PER_S * seconds);
        }
        // Never more than 3 dB over what your speech of the last half second
        // asks: back from a whisper, your normal voice is not raised as one.
        double shortPower = yoursShort.knownMean();
        double raiseDb = Double.isNaN(shortPower) ? wantDb
                : Math.max(0, Math.min(wantDb, TARGET_DBFS + SHORT_OVER_DB - db(Math.sqrt(shortPower))));

        // Their voice in your microphone, brought down to LEAK_UNDER_DB under
        // their side as it goes in the file, once it is shown to be their
        // voice: it follows their copy. Your voice talking through theirs is
        // learnt as the coupling too, and does not follow it.
        double duckDb = coupled && followsR >= FOLLOWS_R
                ? Math.max(0, Math.min(MAX_DUCK_DB, couplingDb + cutDb + LEAK_UNDER_DB)) : 0;
        // Your raise kept while they talk, as far as their voice in your
        // microphone stays LEAK_UNDER_DB under their side: the duck's sum
        // read the other way, so at the ear or on a headset, where it
        // hears little of them, your gain holds steady through their talk.
        // Raised only on your words over theirs, it flipped word by word,
        // 8.4 to 9.5 times a second at a -35 dB coupling (review, recorded
        // speech, 2026-12-14). Only once learnt: the median of what your
        // microphone hears of them, whatever it is - their voice, your
        // noise, or your voice under half their talk.
        double keptDb = coupled ? Math.min(raiseDb, Math.max(0, -(couplingDb + cutDb + LEAK_UNDER_DB))) : 0;
        boolean yourTurn = theyAreQuiet || over;
        // Their voice may reach your microphone in this very block, as soon
        // as their copy: down within CLOSE_S, not across the block.
        boolean closing = !yourTurn && open > 0;
        open = over ? 1 : theyAreQuiet ? Math.min(1, open + seconds / OPEN_S) : 0;
        limitDb = Math.min(0, limitDb + RELEASE_DB_PER_S * seconds);

        double duckNow = duckDb * (1 - open);
        double raiseNow = raiseDb * open + keptDb * (1 - open);
        double gainDb = Math.max(0, raiseNow + limitDb) - duckNow;
        double from = applied;
        double to = gainDb == 0 ? 1 : Math.pow(10, gainDb / 20);
        double allowed = Double.POSITIVE_INFINITY;
        // The sample the gain is down to [allowed] by; -1 if it need not be.
        int cutAt = -1;
        if (peak > 0) {
            allowed = Math.max(1, LIMIT / peak);
            if (Math.max(from, to) > allowed) {
                to = Math.min(to, allowed);
                if (from > allowed) {
                    // Down by the first sample [from] would push past the
                    // limit, not in a step at the block's start: those before
                    // it are under the limit at [from] already.
                    cutAt = 0;
                    while (cutAt < frames - 1 && Math.abs(mine[cutAt]) * from <= LIMIT) {
                        cutAt++;
                    }
                }
                // Taken off what the level asks, so the next blocks start here.
                limitDb = Math.min(0, db20(to) + duckNow - raiseNow);
            }
        }
        if (from != 1 || to != 1) {
            for (int i = 0; i < frames; i++) {
                double g;
                if (closing) {
                    // Down within CLOSE_S, to what is kept, and by the first
                    // sample [from] would push past the limit.
                    int span = Math.min(closeSamples, cutAt >= 0 ? cutAt + 1 : frames);
                    g = i + 1 >= span ? to : from + (to - from) * (i + 1) / span;
                } else if (i <= cutAt) {
                    g = from + (allowed - from) * (i + 1) / (cutAt + 1);
                } else if (cutAt >= 0) {
                    g = allowed + (to - allowed) * (i - cutAt) / (frames - 1 - cutAt);
                } else {
                    g = from + (to - from) * (i + 1) / frames;
                }
                long y = Math.round(mine[i] * g);
                mine[i] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, y));
            }
        }
        applied = to;

        double appliedDb = db20(to);
        maxGainDb = Math.max(maxGainDb, appliedDb);
        if (speech && theyAreQuiet) {
            speechBlocks++;
            speechSeconds += seconds;
            speechGainSum += appliedDb;
            speechPowerSum += power;
        }
        if (over) {
            overSeconds += seconds;
        } else if (theyTalk) {
            maxDuckDb = Math.max(maxDuckDb, -appliedDb);
            duckSum += Math.max(0, -appliedDb);
            duckBlocks++;
        }
    }

    /** [blockDb] into the floor's window, [seconds] long. */
    private void noteFloor(double blockDb, double seconds) {
        partMin[part] = Math.min(partMin[part], blockDb);
        double floor = Double.POSITIVE_INFINITY;
        for (double m : partMin) {
            floor = Math.min(floor, m);
        }
        floorDb = floor;
        partSeconds += seconds;
        if (partSeconds >= FLOOR_WINDOW_S / FLOOR_PARTS) {
            partSeconds = 0;
            part = (part + 1) % FLOOR_PARTS;
            partMin[part] = Double.POSITIVE_INFINITY;
        }
    }

    /**
     * Their side's block: [frames] interleaved stereo frames of [theirs],
     * brought down in place where it comes in louder than yours (THE OTHER
     * SIDE, above). Called on every read, with your microphone or without,
     * after {@link #level}, which reads their side as it came.
     */
    synchronized void balance(short[] theirs, int frames) {
        if (frames <= 0) {
            return;
        }
        double seconds = frames / (double) rate;
        // As the file gets it: the mean of the two channels (Checks.stereo).
        double sum = 0;
        for (int i = 0; i < frames; i++) {
            int mono = (theirs[2 * i] + theirs[2 * i + 1]) / 2;
            sum += (double) mono * mono;
        }
        double power = sum / frames;
        double kPower = theirsK.power(theirs, 0, 2, frames);
        boolean sound = db(Math.sqrt(power)) > THEIRS_TALK_DBFS;
        if (sound) {
            boolean warming = theirsLong.seconds() < WARM_UP_S - EPS;
            double counted = power;
            double countedK = kPower;
            if (!warming) {
                double over = Math.pow(10, LEVEL_OUTLIER_DB / 10);
                counted = Math.min(power, theirsRecent.percentile(0.5) * over);
                countedK = Math.min(kPower, theirsRecentK.percentile(0.5) * over);
            }
            theirsRecent.keep(power, seconds);
            theirsRecentK.keep(kPower, seconds);
            theirsLong.keep(countedK, seconds);
            theirsLongPlain.keep(counted, seconds);
            if (warming && theirsLong.seconds() >= WARM_UP_S - EPS) {
                theirsLong.capToMedian(LEVEL_OUTLIER_DB);
                theirsLongPlain.capToMedian(LEVEL_OUTLIER_DB);
            }
            if (!warming) {
                theirLevelDb = db(Math.sqrt(theirsLongPlain.gatedMean(GATE_DB)));
            }
            theirBlocks++;
            theirPowerSum += power;
        }
        // A level from a second of each side, not from its first blocks:
        // theirs counting its half-second warm-up, yours a second past its
        // own.
        if (yoursLong.seconds() >= BALANCE_HEARD_S - EPS && theirsLong.seconds() >= BALANCE_HEARD_S - EPS) {
            double gap = db(Math.sqrt(theirsLong.gatedMean(GATE_DB))) - db(Math.sqrt(yoursLong.gatedMean(GATE_DB)));
            double want = cutFor(gap);
            double room = Math.max(0, db(Math.sqrt(theirsLongPlain.gatedMean(GATE_DB))) - THEIRS_FLOOR_DBFS);
            cutWantDb = Math.min(want, room);
            if (cutDb > 0) {
                cutAtMost |= gap > MAX_CUT_DB + EPS && cutWantDb >= MAX_CUT_DB - EPS;
                cutAtFloor |= want > room + EPS;
            }
        }
        double from = cutDb;
        double step = CUT_DB_PER_S * seconds;
        cutDb = Math.max(from - step, Math.min(from + step, cutWantDb));
        if (from != 0 || cutDb != 0) {
            // Across the block, sample by sample; never louder than it came:
            // each factor is under 1, and zeros stay zeros.
            double a = Math.pow(10, -from / 20);
            double b = Math.pow(10, -cutDb / 20);
            for (int i = 0; i < frames; i++) {
                double g = a + (b - a) * (i + 1) / frames;
                theirs[2 * i] = (short) Math.round(theirs[2 * i] * g);
                theirs[2 * i + 1] = (short) Math.round(theirs[2 * i + 1] * g);
            }
        }
        maxCutDb = Math.max(maxCutDb, cutDb);
        if (sound) {
            theirCutSum += cutDb;
        }
    }

    /**
     * The cut, dB, for their side [gapDb] over where it is brought: none up
     * to 3 dB; from 3 to 6 dB, growing twice as fast as the gap, so it never
     * jumps; from 6 dB, the whole gap; never more than MAX_CUT_DB.
     */
    static double cutFor(double gapDb) {
        if (!(gapDb > BALANCE_FREE_DB)) {
            return 0;
        }
        double cut = gapDb >= BALANCE_FULL_DB ? gapDb
                : (gapDb - BALANCE_FREE_DB) * BALANCE_FULL_DB / (BALANCE_FULL_DB - BALANCE_FREE_DB);
        return Math.min(MAX_CUT_DB, cut);
    }

    /**
     * How narrow a block's spectrum is, from three sums: its power, and that
     * of its first and second differences. By Parseval, the two differences
     * weigh the block's power spectrum by a = 2 - 2 cos w and by a squared,
     * so their ratios to the power are the mean of a and of a squared, and
     * the spread is the variance of a over its mean squared. A tone is
     * exact: spread 0. No FFT, three multiplies a sample.
     *
     * Low-passed at LOW_PASS_HZ first. The differences weigh the spectrum
     * more the higher it goes, so a tone's rounding to whole samples - a
     * white noise to 24 kHz - widened a quiet tone past TONE_SPREAD: at -40
     * dBFS 425 Hz read 0.43 to 0.57 and 350 with 440 Hz 0.52 to 0.99 over
     * 300 phases (reviews, 2026-12-14), and a ringing tone that quiet taught
     * their voice's level in your microphone and had it raised by up to 7.7
     * dB after the answer. Low-passed, the steady tones measured stay at
     * 0.18 or under from -20 to -50 dBFS (350 with 440 Hz 0.20 at -60), and
     * fewer of the blocks of five voices that would teach read as narrow:
     * 0.9 to 4.6%, against 1.1 to 6.2 (2026-12-14).
     */
    static final class Shape {
        /** Over the ringing and dial tones measured (350 to 480 Hz) and a
         *  voice's first formant. At 4 kHz, 350 with 440 Hz read up to 0.41
         *  at -60 dBFS (2026-12-14). */
        static final double LOW_PASS_HZ = 2000;
        private final double b0;
        private final double a1;
        private final double a2;
        private double s1;
        private double s2;
        private double p0;
        private double p1;
        private double p2;

        /** A second-order Butterworth low-pass at LOW_PASS_HZ, the bilinear
         *  transform, as HighPass's. */
        Shape(int rate) {
            double k = Math.tan(Math.PI * LOW_PASS_HZ / rate);
            double q = Math.sqrt(0.5);
            double a0 = 1 + k / q + k * k;
            b0 = k * k / a0;
            a1 = 2 * (k * k - 1) / a0;
            a2 = (1 - k / q + k * k) / a0;
        }

        /** [frames] of [x]: mono with [channels] 1; with 2, the mean of the
         *  interleaved pair, as the file's mixes take a stereo copy. */
        void measure(short[] x, int channels, int frames) {
            p0 = 0;
            p1 = 0;
            p2 = 0;
            double before = 0;
            double before2 = 0;
            for (int i = 0; i < frames; i++) {
                double in = channels == 1 ? x[i] : (x[2 * i] + x[2 * i + 1]) / 2.0;
                // Transposed direct form II; the numerator is b0 (1, 2, 1).
                // Its state runs on from block to block, as the copy does.
                double v = b0 * in + s1;
                s1 = 2 * b0 * in - a1 * v + s2;
                s2 = b0 * in - a2 * v;
                if (i >= 2) {
                    double d1 = v - before;
                    double d2 = v - 2 * before + before2;
                    p0 += v * v;
                    p1 += d1 * d1;
                    p2 += d2 * d2;
                }
                before2 = before;
                before = v;
            }
        }

        /** How far the spectrum spreads around its mean: the variance of a
         *  over its mean squared. 0 for a tone; NaN for silence. */
        double spread() {
            return p0 <= 0 || p1 <= 0 ? Double.NaN : p0 * p2 / (p1 * p1) - 1;
        }
    }

    /** A second-order Butterworth high-pass (the bilinear transform, as
     *  KWeight's), measured as power. */
    static final class HighPass {
        private final double b0;
        private final double a1;
        private final double a2;
        private double s1;
        private double s2;

        HighPass(int rate, double hz) {
            double k = Math.tan(Math.PI * hz / rate);
            double q = Math.sqrt(0.5);
            double a0 = 1 + k / q + k * k;
            b0 = 1 / a0;
            a1 = 2 * (k * k - 1) / a0;
            a2 = (1 - k / q + k * k) / a0;
        }

        /** The mean square of [n] samples of [x], high-passed. */
        double power(short[] x, int n) {
            double sum = 0;
            for (int i = 0; i < n; i++) {
                double v = x[i];
                // Transposed direct form II; the numerator is b0 (1, -2, 1).
                double y = b0 * v + s1;
                s1 = -2 * b0 * v - a1 * y + s2;
                s2 = b0 * v - a2 * y;
                sum += y * y;
            }
            return sum / n;
        }

        void reset() {
            s1 = 0;
            s2 = 0;
        }
    }

    /**
     * ITU-R BS.1770-4's K-weighting, for the balance's measure only: a shelf
     * of +4 dB over about 1.5 kHz, then a high-pass near 38 Hz, as loudness
     * meters weigh sound for the ear. Each filter as libebur128 makes it for
     * any rate (ebur128.c, ebur128_init_filter), which at 48 kHz gives
     * BS.1770's Tables 1 and 2 (MicLevelBalanceTest).
     */
    static final class KWeight {
        final double b0;
        final double b1;
        final double b2;
        final double a1;
        final double a2;
        final double c1;
        final double c2;
        private double s1;
        private double s2;
        private double t1;
        private double t2;

        KWeight(int rate) {
            double f0 = 1681.974450955533;
            double gain = 3.999843853973347;
            double q = 0.7071752369554196;
            double k = Math.tan(Math.PI * f0 / rate);
            double vh = Math.pow(10, gain / 20);
            double vb = Math.pow(vh, 0.4996667741545416);
            double a0 = 1 + k / q + k * k;
            b0 = (vh + vb * k / q + k * k) / a0;
            b1 = 2 * (k * k - vh) / a0;
            b2 = (vh - vb * k / q + k * k) / a0;
            a1 = 2 * (k * k - 1) / a0;
            a2 = (1 - k / q + k * k) / a0;
            f0 = 38.13547087602444;
            q = 0.5003270373238773;
            k = Math.tan(Math.PI * f0 / rate);
            c1 = 2 * (k * k - 1) / (1 + k / q + k * k);
            c2 = (1 - k / q + k * k) / (1 + k / q + k * k);
        }

        /** The mean square, K-weighted, of [n] samples of [x]: each
         *  [step] apart from [from] if [step] is 1, else the mean of each
         *  stereo frame's two, as the file gets it. */
        double power(short[] x, int from, int step, int n) {
            double sum = 0;
            for (int i = 0; i < n; i++) {
                double v = step == 1 ? x[from + i] : (x[from + 2 * i] + x[from + 2 * i + 1]) / 2;
                double z = next(v);
                sum += z * z;
            }
            return sum / n;
        }

        /** The next sample [v] K-weighted. Transposed direct form II, the
         *  shelf then the high-pass, whose numerator is 1, -2, 1 (BS.1770's
         *  Table 2). Loudness filters each channel with its own. */
        double next(double v) {
            double y = b0 * v + s1;
            s1 = b1 * v - a1 * y + s2;
            s2 = b2 * v - a2 * y;
            double z = y + t1;
            t1 = -2 * y - c1 * z + t2;
            t2 = y - c2 * z;
            return z;
        }

        void reset() {
            s1 = 0;
            s2 = 0;
            t1 = 0;
            t2 = 0;
        }
    }

    /**
     * The last [span] seconds of a side's blocks, for its level: a sliding
     * window, not a running mean ("Your level" above). A ring of each
     * block's value and its seconds, oldest at [head].
     */
    static final class Window {
        private final double span;
        private double[] power = new double[256];
        private double[] seconds = new double[256];
        /** percentile's own, kept: 13 of them each block (ECHO_BLOCKS). */
        private double[] sorted = new double[256];
        private int head;
        private int n;
        private double total;

        Window(double span) {
            this.span = span;
        }

        /** A block into the window, and the oldest out once the rest still
         *  covers the span. */
        void keep(double blockPower, double blockSeconds) {
            if (n == power.length) {
                double[] p = new double[2 * n];
                double[] t = new double[2 * n];
                for (int i = 0; i < n; i++) {
                    p[i] = power[(head + i) % n];
                    t[i] = seconds[(head + i) % n];
                }
                power = p;
                seconds = t;
                head = 0;
            }
            int at = (head + n) % power.length;
            power[at] = blockPower;
            seconds[at] = blockSeconds;
            n++;
            total += blockSeconds;
            while (n > 1 && total - seconds[head] >= span - EPS) {
                total -= seconds[head];
                head = (head + 1) % power.length;
                n--;
            }
        }

        /** The window's mean power, each block by its seconds; NaN if empty. */
        double mean() {
            return gatedMean(Double.POSITIVE_INFINITY);
        }

        /** The mean of the blocks no more than [gateDb] under the mean of
         *  them all (BS.1770's relative gate); NaN if empty. */
        double gatedMean(double gateDb) {
            double sum = 0;
            double heard = 0;
            for (int i = 0; i < n; i++) {
                int at = (head + i) % power.length;
                sum += power[at] * seconds[at];
                heard += seconds[at];
            }
            if (n == 0 || gateDb == Double.POSITIVE_INFINITY) {
                return n == 0 ? Double.NaN : sum / heard;
            }
            double least = sum / heard * Math.pow(10, -gateDb / 10);
            double kept = 0;
            double keptSeconds = 0;
            for (int i = 0; i < n; i++) {
                int at = (head + i) % power.length;
                if (power[at] >= least) {
                    kept += power[at] * seconds[at];
                    keptSeconds += seconds[at];
                }
            }
            return kept / keptSeconds;
        }

        /** The mean of the blocks kept with a value, NaN if none: a window
         *  of time, a block without one kept as NaN. */
        double knownMean() {
            double sum = 0;
            double heard = 0;
            for (int i = 0; i < n; i++) {
                int at = (head + i) % power.length;
                if (!Double.isNaN(power[at])) {
                    sum += power[at] * seconds[at];
                    heard += seconds[at];
                }
            }
            return heard == 0 ? Double.NaN : sum / heard;
        }

        /** The value [share] of the blocks with one are at or under, as
         *  the block it falls on: the median at 0.5, the lower of two; NaN
         *  if none. */
        double percentile(double share) {
            if (sorted.length < n) {
                sorted = new double[power.length];
            }
            int known = 0;
            for (int i = 0; i < n; i++) {
                double v = power[(head + i) % power.length];
                if (!Double.isNaN(v)) {
                    sorted[known++] = v;
                }
            }
            if (known == 0) {
                return Double.NaN;
            }
            java.util.Arrays.sort(sorted, 0, known);
            return sorted[(int) Math.floor(share * (known - 1))];
        }

        /** Pearson's correlation of two windows kept block for block, in
         *  dB; NaN if either is flat or empty. */
        static double correlation(Window x, Window y) {
            int n = Math.min(x.n, y.n);
            double mx = 0;
            double my = 0;
            for (int i = 0; i < n; i++) {
                mx += x.power[(x.head + i) % x.power.length];
                my += y.power[(y.head + i) % y.power.length];
            }
            mx /= n;
            my /= n;
            double sxy = 0;
            double sxx = 0;
            double syy = 0;
            for (int i = 0; i < n; i++) {
                double a = x.power[(x.head + i) % x.power.length] - mx;
                double b = y.power[(y.head + i) % y.power.length] - my;
                sxy += a * b;
                sxx += a * a;
                syy += b * b;
            }
            // Flat: under 0.01 dB from the mean, a rounding's residue.
            double flat = 1e-4 * n;
            return n == 0 || sxx <= flat || syy <= flat ? Double.NaN : sxy / Math.sqrt(sxx * syy);
        }

        /** The seconds it holds. */
        double seconds() {
            return total;
        }

        /** No block over [overDb] above the window's median. */
        void capToMedian(double overDb) {
            double cap = percentile(0.5) * Math.pow(10, overDb / 10);
            for (int i = 0; i < n; i++) {
                int at = (head + i) % power.length;
                power[at] = Math.min(power[at], cap);
            }
        }

        void clear() {
            head = 0;
            n = 0;
            total = 0;
        }
    }

    /**
     * The loudest [chunk] samples of a ring's [size] from [head], back to
     * back, the last part shorter, as dBFS; -120 if none. Voip.Pump: what of
     * their side has come and waits. The last part counts from 1 ms of
     * stereo (96 samples at 48 kHz): their words' start may be in it.
     */
    static double loudest(short[] ring, int head, int size, int chunk) {
        double most = 0;
        for (int c = 0; c < size; c += chunk) {
            int n = Math.min(chunk, size - c);
            if (n < 96) {
                break;
            }
            double sum = 0;
            for (int i = c; i < c + n; i++) {
                int s = ring[(head + i) % ring.length];
                sum += (double) s * s;
            }
            most = Math.max(most, sum / n);
        }
        return db(Math.sqrt(most));
    }

    /** The delay learnt, in blocks: negative where their voice comes ahead
     *  of its copy as read; NaN until learnt. */
    synchronized double echoDelayBlocks() {
        return echoBlock < 0 ? Double.NaN : echoBlock - echoAhead;
    }

    /** Their side lined up with their voice in your microphone: Voip.Capture
     *  feeds it before level() and applies it after balance(). */
    EchoLineUp lineUp() {
        return lineUp;
    }

    /** The capture that feeds it: the mixer's (Voip.Capture), or the call
     *  capture with its two sides apart (CallSides). */
    enum Feed { MIXER, CALL }

    /** The last capture made anew that fed it; null before one. */
    private @Nullable Feed feed;

    /**
     * As reset(), for a capture of [by] made anew. Where the last one was the
     * other way, their side is learnt anew as well: the mixer's copy of their
     * voice and the call capture's downlink come at levels of their own, and
     * judged against up to 10 s of the other's, their side was brought down by
     * the other way's measure (review, 2026-12-15). Within one way their copy
     * keeps its level, as across a change of route. The cut is held, as for
     * your side, until both are heard again: from the call's start the two
     * ways give the same voice, and eased to none it would swing their side up
     * for the seconds before it is learnt.
     */
    synchronized void reset(Feed by) {
        reset(by, false);
    }

    /**
     * As reset(Feed), where their side went out as it came while the
     * capture was being looked at (CallSides' first second): the cut starts
     * from none, as heard. Held, the mixer's 14 dB landed on their side from
     * one sample to the next as levelling began (review round 2, 2026-12-15).
     */
    synchronized void reset(Feed by, boolean wentOutUncut) {
        reset();
        if (wentOutUncut) {
            cutDb = 0;
            cutWantDb = 0;
        }
        if (feed != null && feed != by) {
            theirsLong.clear();
            theirsLongPlain.clear();
            theirsRecent.clear();
            theirsRecentK.clear();
            copyRecent.clear();
            copyDb = -120;
            theirLevelDb = Double.NaN;
        }
        feed = by;
    }

    /** Back to 0 dB, as for a microphone opened again: its level is new. */
    synchronized void reset() {
        relearn();
        applied = 1;
        yoursK.reset();
        yoursOverRumble.reset();
    }

    /**
     * The call's volume moved (Voip.Capture.noteRoute): their voice comes
     * back into your microphone louder or softer by as much, their copy not
     * (ARCHITECTURE: a policy mix's output is at unit gain). How loud is
     * learnt again from their next 1.5 to 4.5 s of talk; until then nothing
     * of them is brought down, and no word over them is raised. WebRTC's
     * echo canceller takes a playout volume change as a change of the echo
     * path too (RuntimeSetting::CreatePlayoutVolumeChange, webrtc:10608).
     * Whether it follows their copy is kept, windows and all: the volume
     * does not change that, and learnt anew it held the duck off for 4 s of
     * their talk more; kept across a 16 dB move halfway through their turn,
     * r stayed 0.89 to 0.93 (MicLevelLeakTest's voice, 2026-12-14).
     */
    synchronized void volumeChanged() {
        for (int j = 0; j < ECHO_BLOCKS; j++) {
            couplingAt[j].clear();
        }
        // What came before the move teaches nothing after it: their copy's
        // verdicts, and your microphone's blocks waiting to be paired. Kept,
        // they moved the first coupling after a move by under 0.45 dB
        // (review, simulated, 2026-12-14): no test holds them.
        java.util.Arrays.fill(teaches, false);
        java.util.Arrays.fill(mayTeach, false);
        for (Window at : couplingAhead) {
            at.clear();
        }
        java.util.Arrays.fill(pendingMicDb, Double.NaN);
        couplingDb = Double.NaN;
    }

    /**
     * Learnt again, from 0 dB: the call moved to the speaker, the earpiece or
     * a headset (Voip.Capture.noteRoute), and your voice comes through
     * another microphone at another level. Without this, a voice the earpiece
     * gave loud enough went on being raised for 3 s, to -12 dBFS (simulated,
     * review, 2026-12-12). The sound goes on, so the gain goes back to 0 dB over the
     * next block, not in a step. The report's figures are kept.
     */
    synchronized void relearn() {
        lineUp.relearn();
        floorDb = Double.NaN;
        java.util.Arrays.fill(partMin, Double.POSITIVE_INFINITY);
        part = 0;
        partSeconds = 0;
        levelPower = Double.NaN;
        levelSeconds = 0;
        window.clear();
        yoursRecent.clear();
        yoursRecentK.clear();
        yoursShort.clear();
        // Your voice for the balance too: it comes through another
        // microphone now. Theirs is kept, their copy the same whatever the
        // route. The cut holds where it is until yours is heard again: kept
        // going toward what your old level asked, it took their side 9.3 dB
        // down within 1.5 s of an early move to the speaker, then back
        // (review, simulated, 2026-12-13).
        yoursLong.clear();
        cutWantDb = cutDb;
        // And how loud their voice comes back into it: the report says
        // nothing of the old route's beside the new.
        for (int j = 0; j < ECHO_BLOCKS; j++) {
            couplingAt[j].clear();
        }
        // What came before the move teaches nothing after it: their copy's
        // verdicts, and your microphone's blocks waiting to be paired. Kept,
        // they moved the first coupling after a move by under 0.45 dB
        // (review, simulated, 2026-12-14): no test holds them.
        java.util.Arrays.fill(teaches, false);
        java.util.Arrays.fill(mayTeach, false);
        for (Window at : couplingAhead) {
            at.clear();
        }
        java.util.Arrays.fill(pendingMicDb, Double.NaN);
        couplingDb = Double.NaN;
        echoBlock = -1;
        echoAhead = 0;
        followMic.clear();
        followCopyNow.clear();
        for (int j = 0; j < LAG_BLOCKS; j++) {
            followCopy[j].clear();
            followMicBefore[j].clear();
        }
        followsR = Double.NaN;
        noisePower = Double.NaN;
        wantDb = 0;
        limitDb = 0;
    }

    /** The gain at the end of the last block, dB. */
    synchronized double gainDb() {
        return db20(applied);
    }

    /** The most your side was raised, dB. */
    synchronized double maxGainDb() {
        return maxGainDb;
    }

    /** Blocks of your side seen at all: 0 if the microphone never gave one. */
    synchronized long blocks() {
        return blocks;
    }

    /** Your speech heard on its own, in blocks: 0 if none was. */
    synchronized long speechBlocks() {
        return speechBlocks;
    }

    /** How loud your speech came in, dBFS: its mean power, as it came. */
    synchronized double speechInDb() {
        return speechBlocks == 0 ? -120 : db(Math.sqrt(speechPowerSum / speechBlocks));
    }

    /** How much your speech was raised, on average, dB. */
    synchronized double speechGainDb() {
        return speechBlocks == 0 ? 0 : speechGainSum / speechBlocks;
    }

    /** Your speech heard on its own, in seconds. */
    synchronized double speechSeconds() {
        return speechSeconds;
    }

    /** The cut on their side at the end of the last block, dB. */
    synchronized double cutDb() {
        return cutDb;
    }

    /** The most their side was brought down, dB. */
    synchronized double maxCutDb() {
        return maxCutDb;
    }

    /** Whether the cut stopped at MAX_CUT_DB short of what the gap asked. */
    synchronized boolean cutAtMost() {
        return cutAtMost;
    }

    /** Whether the cut stopped at THEIRS_FLOOR_DBFS short of your side. */
    synchronized boolean cutAtFloor() {
        return cutAtFloor;
    }

    /** How loud your microphone came in while they talked, dBFS: their
     *  voice on speaker, or yours over theirs; -120 if none. */
    synchronized double micWhileTheyTalkDb() {
        return whileTheyTalkBlocks == 0 ? -120 : db(Math.sqrt(whileTheyTalkPowerSum / whileTheyTalkBlocks));
    }

    /** How far under their copy their voice came into your microphone, dB,
     *  as last learnt; NaN if it never was. */
    synchronized double couplingDb() {
        return couplingDb;
    }

    /** How closely your microphone follows their copy while they talk, as
     *  last learnt: Pearson's r; NaN if never. */
    synchronized double followsR() {
        return followsR;
    }

    /** The most your microphone was brought down while they talked, dB. */
    synchronized double maxDuckDb() {
        return maxDuckDb;
    }

    /** How far your microphone was brought down while they talked and you
     *  were not heard over them, on average, dB. */
    synchronized double duckDb() {
        return duckBlocks == 0 ? 0 : duckSum / duckBlocks;
    }

    /** How long you were heard over them, seconds. */
    synchronized double overSeconds() {
        return overSeconds;
    }

    /** Blocks of their sound: 0 if none came. */
    synchronized long theirBlocks() {
        return theirBlocks;
    }

    /** How loud their sound came in, dBFS: its mean power, as it came. */
    synchronized double theirsInDb() {
        return theirBlocks == 0 ? -120 : db(Math.sqrt(theirPowerSum / theirBlocks));
    }

    /** How much their side was brought down while it sounded, on average, dB. */
    synchronized double theirCutDb() {
        return theirBlocks == 0 ? 0 : theirCutSum / theirBlocks;
    }

    /** Whether the other side ever talked: if not, a sound of theirs leaking
     *  into your microphone could not be told from your voice. */
    synchronized boolean theirsSounded() {
        return theirsSounded;
    }

    /** Full scale, 32768, is 0 dB; silence -120. */
    static double db(double rms) {
        return rms <= 0 ? -120 : 20 * Math.log10(rms / 32768.0);
    }

    /** The mean squared sample of a block at [dbfs]. */
    private static double power(double dbfs) {
        double rms = 32768 * Math.pow(10, dbfs / 20);
        return rms * rms;
    }

    private static double db20(double factor) {
        return factor == 1 ? 0 : 20 * Math.log10(factor);
    }
}
