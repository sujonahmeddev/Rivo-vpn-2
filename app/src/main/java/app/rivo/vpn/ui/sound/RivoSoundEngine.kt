package app.rivo.vpn.ui.sound

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import app.rivo.vpn.R

/**
 * Played once per event, and never more often than [minGapMs].
 *
 * A connection can flap: a network change retries every few seconds, and each
 * retry would otherwise re-announce itself with the same rising chime, which
 * turns useful feedback into a siren. The gap is per event, so an error right
 * after a connect still sounds.
 */
enum class RivoSound(private val resId: Int, val minGapMs: Long) {
    /** A tap. Deliberately almost silent: it must read as touch, not alert. */
    TAP(R.raw.rivo_tap, 40L),

    /** Connected. */
    CONNECT(R.raw.rivo_connect, 1_500L),

    /** Failed or blocked. */
    ERROR(R.raw.rivo_error, 2_500L),
    ;

    /**
     * How loud this one may be relative to the media stream.
     *
     * The tap used to sit at 0.35 on a 40 ms clip, which on a phone speaker was
     * effectively inaudible - the user's report was exactly that. It is now a
     * short, clearly audible click, still well under the event sounds so it never
     * becomes the loudest thing on screen.
     */
    val volume: Float
        get() = when (this) {
            TAP -> 0.6f
            CONNECT, ERROR -> 0.8f
        }

    internal fun resourceId(): Int = resId
}

/** What the user allows, independent of the phone's silent mode. */
data class SoundSettings(
    val effectsEnabled: Boolean = true,
    val onConnect: Boolean = true,
    val onError: Boolean = true,
) {
    fun allows(sound: RivoSound): Boolean = when {
        !effectsEnabled -> false
        sound == RivoSound.TAP -> onConnect || onError
        sound == RivoSound.CONNECT -> onConnect
        sound == RivoSound.ERROR -> onError
        else -> true
    }
}

/**
 * Short UI sounds, loaded once and replayed from memory.
 *
 * Why SoundPool and not MediaPlayer: these are 40-360 ms clips triggered by
 * taps and state changes. MediaPlayer allocates a decoder per clip and starts
 * asynchronously, which turns a 40 ms tap into a late, sometimes dropped one.
 *
 * Why not play a sound at all when the phone is silent: a VPN is the kind of
 * app that runs while the user is in a meeting. Ringer mode is checked on every
 * play rather than cached, because a phone that goes silent while Rivo is open
 * must go quiet immediately (see [shouldPlay]).
 *
 * Everything here is best-effort. A device with no audio output, a failed
 * decoder, or a SoundPool that is still loading must never break a tap or a
 * connection: every call is wrapped and returns quietly.
 */
class RivoSoundEngine(context: Context) {

    private val appContext = context.applicationContext
    // One flag per sound, not one for the lot.
    //
    // The single flag was set by whichever sample finished decoding first, and a
    // tap arriving before its own 40 ms clip was ready was dropped in silence -
    // most visibly in the first seconds after launch, which is exactly when a
    // user tries the app. Each sound is now ready on its own.
    private val ready = java.util.concurrent.ConcurrentHashMap<RivoSound, Boolean>()
    private val lastPlayed = HashMap<RivoSound, Long>()
    private val soundPool: SoundPool? = runCatching {
        SoundPool.Builder()
            .setMaxStreams(3)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    // Media, deliberately.
                    //
                    // USAGE_ASSISTANCE_SONIFICATION is the "UI beep" usage, and it
                    // is the channel many phones mute whenever Settings -> Sound ->
                    // "Touch sounds" / "System sounds" is off - the app then plays
                    // into a muted channel while its own volume check (media
                    // volume) reports that everything is fine. That was the "no
                    // sound anywhere" report. Media is the stream the user actually
                    // controls, and [shouldPlay] already refuses to play when the
                    // ringer is silent or the media volume is zero.
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .build()
    }.getOrNull()

    private val ids: Map<RivoSound, Int> = RivoSound.entries.associateWith { sound ->
        runCatching { soundPool?.load(appContext, sound.resourceId(), 1) ?: 0 }.getOrDefault(0)
    }

    /** SoundPool id -> the app sound it belongs to, for the load callback. */
    private val bySampleId: Map<Int, RivoSound> = ids.entries.associate { it.value to it.key }

    init {
        // Registered after `ids` exists: the SoundPool load callback fires on a
        // worker thread and needs the reverse map, which cannot be read from an
        // initialiser that is still running.
        soundPool?.setOnLoadCompleteListener { _, sampleId, status ->
            val which = bySampleId[sampleId]
            if (which != null && status == 0) ready[which] = true
        }
    }

    /** True once a sound has finished decoding and may be played. */
    private fun isReady(sound: RivoSound): Boolean = ready[sound] == true

    /** True when the phone is not in silent/vibrate mode and media volume is up. */
    fun shouldPlay(): Boolean {
        val audio = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return false
        if (audio.ringerMode != AudioManager.RINGER_MODE_NORMAL) return false
        return runCatching {
            audio.getStreamVolume(AudioManager.STREAM_MUSIC) > 0
        }.getOrDefault(true)
    }

    /**
     * Plays [sound] if the settings allow it, the phone is not silent, and this
     * same sound has not just played. Returns true only when it actually played,
     * which is what the tests assert on.
     */
    fun play(sound: RivoSound, settings: SoundSettings, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!settings.allows(sound)) return false
        if (!shouldPlay()) return false
        val pool = soundPool ?: return false
        val id = ids[sound] ?: return false
        if (id == 0) return false
        if (!isReady(sound)) return false

        synchronized(lastPlayed) {
            val previous = lastPlayed[sound]
            if (previous != null && nowMs - previous < sound.minGapMs) return false
            lastPlayed[sound] = nowMs
        }
        return runCatching {
            pool.play(id, sound.volume, sound.volume, 1, 0, 1f) != 0
        }.getOrDefault(false)
    }

    /** Forgets the debounce window: used when the user switches sounds back on. */
    fun resetDebounce() {
        synchronized(lastPlayed) { lastPlayed.clear() }
    }

    fun release() {
        ready.clear()
        runCatching { soundPool?.release() }
    }
}
