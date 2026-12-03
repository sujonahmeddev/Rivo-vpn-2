package app.rivo.vpn.ui.sound

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import app.rivo.vpn.R
import java.util.concurrent.atomic.AtomicBoolean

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
     * How loud this one may be relative to the media stream. The tap is held
     * well under the others because it fires on every button; a tap as loud as
     * a failure would be exhausting after ten seconds of use.
     */
    val volume: Float
        get() = when (this) {
            TAP -> 0.35f
            CONNECT, ERROR -> 0.7f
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
    private val loaded = AtomicBoolean(false)
    private val lastPlayed = HashMap<RivoSound, Long>()
    private val soundPool: SoundPool? = runCatching {
        SoundPool.Builder()
            .setMaxStreams(3)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    // USAGE_ASSISTANCE_SONIFICATION is the "UI beep" usage: the
                    // system routes it with touch sounds, so it obeys the same
                    // mute rules as the rest of the interface.
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .build()
            .also { pool ->
                pool.setOnLoadCompleteListener { _, _, status ->
                    if (status == 0) loaded.set(true)
                }
            }
    }.getOrNull()

    private val ids: Map<RivoSound, Int> = RivoSound.entries.associateWith { sound ->
        runCatching { soundPool?.load(appContext, sound.resourceId(), 1) ?: 0 }.getOrDefault(0)
    }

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
        if (!loaded.get()) return false
        val id = ids[sound] ?: return false
        if (id == 0) return false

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
        loaded.set(false)
        runCatching { soundPool?.release() }
    }
}
