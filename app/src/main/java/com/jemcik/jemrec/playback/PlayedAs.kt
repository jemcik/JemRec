package com.jemcik.jemrec.playback

import android.content.Context
import androidx.core.content.edit
import com.jemcik.jemrec.Prefs

/**
 * How recordings are played, as the user set it: one way for them all, kept
 * until changed. What is playing is opened again with it where it was
 * (SessionPlayer.settingChanged). Nothing here touches the recording itself,
 * nor a copy of it that Share makes but for [bothEars] (Transcoder).
 */
internal data class PlayedAs(
    /** Both sides of a call in both ears (BothEars). */
    val bothEars: Boolean,
    /** Seconds of the recording in a second, its voices at their own pitch. */
    val speed: Float = 1f,
    /** Long pauses gone over (Pauses). */
    val skipSilence: Boolean = false,
) {
    companion object {
        /** The settings it is made of, for whoever plays as set to watch. */
        val KEYS = listOf(BothEarsSetting.KEY, PlaySpeedSetting.KEY, SkipSilenceSetting.KEY)

        fun of(context: Context) =
            PlayedAs(BothEarsSetting.of(context), PlaySpeedSetting.of(context).times, SkipSilenceSetting.of(context))
    }
}

/** The speeds the player offers (discussion #194). Kept by name. */
enum class PlaySpeed(val times: Float) {
    SLOWER(0.75f),
    AS_RECORDED(1f),
    FASTER(1.25f),
    FAST(1.5f),
    TWICE(2f),
}

/** The player's speed: as recorded until changed, then that for every
 *  recording. The player always shows it, so a fast voice explains itself. */
internal object PlaySpeedSetting {

    const val KEY = "play_speed"

    fun of(context: Context): PlaySpeed =
        Prefs.of(context).getString(KEY, null)
            ?.let { name -> PlaySpeed.entries.firstOrNull { it.name == name } }
            ?: PlaySpeed.AS_RECORDED

    fun set(context: Context, speed: PlaySpeed) {
        Prefs.of(context).edit { putString(KEY, speed.name) }
    }
}

/** The player's "Skip silence": off until turned on - a pause is part of what
 *  was said. */
internal object SkipSilenceSetting {

    const val KEY = "skip_silence"

    fun of(context: Context): Boolean = Prefs.of(context).getBoolean(KEY, false)

    fun set(context: Context, on: Boolean) {
        Prefs.of(context).edit { putBoolean(KEY, on) }
    }
}
