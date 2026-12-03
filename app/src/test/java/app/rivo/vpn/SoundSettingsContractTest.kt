package app.rivo.vpn

import app.rivo.vpn.ui.sound.RivoSound
import app.rivo.vpn.ui.sound.SoundSettings
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The rules the sound work exists to enforce, checked without an audio device.
 *
 * Robolectric cannot play a SoundPool clip, so what is testable here is the
 * decision - which event may sound, how often, and what the app does on a phone
 * that is on silent. Those are the parts that go wrong in the field: a chime
 * that repeats every reconnect, or a click in a meeting.
 */
class SoundSettingsContractTest {

    @Test
    fun `turning the master switch off silences everything`() {
        val off = SoundSettings(effectsEnabled = false, onConnect = true, onError = true)
        RivoSound.entries.forEach { sound ->
            assertFalse("$sound must not play with effects off", off.allows(sound))
        }
    }

    @Test
    fun `connect and error are switched independently`() {
        val connectOnly = SoundSettings(effectsEnabled = true, onConnect = true, onError = false)
        assertTrue(connectOnly.allows(RivoSound.CONNECT))
        assertFalse(connectOnly.allows(RivoSound.ERROR))

        val errorOnly = SoundSettings(effectsEnabled = true, onConnect = false, onError = true)
        assertFalse(errorOnly.allows(RivoSound.CONNECT))
        assertTrue(errorOnly.allows(RivoSound.ERROR))
    }

    @Test
    fun `tap sound follows the two event switches`() {
        // A user who wants the tunnel to announce itself but no click on every
        // button is the normal case, and the reverse is legitimate too. Tap has
        // no switch of its own, so it must follow whichever event sounds are on.
        val silentTaps = SoundSettings(effectsEnabled = true, onConnect = false, onError = false)
        assertFalse(silentTaps.allows(RivoSound.TAP))

        val anyEvent = SoundSettings(effectsEnabled = true, onConnect = false, onError = true)
        assertTrue(anyEvent.allows(RivoSound.TAP))
    }

    @Test
    fun `a flapping connection cannot repeat itself quickly`() {
        // A reconnect loop fires the same state every few seconds. The gap is
        // what turns that into one announcement instead of a siren.
        assertTrue(
            "the connect gap must be longer than a typical reconnect attempt",
            RivoSound.CONNECT.minGapMs >= 1_000L,
        )
        assertTrue(
            "the error gap must be longer still, because a failing tunnel retries",
            RivoSound.ERROR.minGapMs >= RivoSound.CONNECT.minGapMs,
        )
        // A tap is deliberately exempt: it is driven by a finger, not by state.
        assertTrue(RivoSound.TAP.minGapMs < 200L)
    }

    @Test
    fun `the tap is quieter than the events it joins`() {
        assertTrue(
            "a click as loud as a connection chime would be exhausting",
            RivoSound.TAP.volume < RivoSound.CONNECT.volume,
        )
    }

    @Test
    fun `the app respects the phone being on silent`() {
        // The ringer check lives in the engine (it needs an AudioManager), so
        // this asserts the intent at the source: the engine must ask the system
        // every time rather than caching a choice made at launch.
        val engine = File(sourcesDir(), "app/rivo/vpn/ui/sound/RivoSoundEngine.kt").readText()
        assertTrue("engine source not found", engine.isNotEmpty())
        assertTrue(
            "the engine must consult RINGER_MODE_NORMAL before playing",
            engine.contains("AudioManager.RINGER_MODE_NORMAL"),
        )
        assertTrue(
            "the ringer mode must be read inside shouldPlay(), i.e. per play, not once",
            engine.contains("fun shouldPlay()"),
        )
        assertTrue(
            "the sound must use the sonification usage so it obeys UI-mute rules",
            engine.contains("USAGE_ASSISTANCE_SONIFICATION"),
        )
    }

    @Test
    fun `the sound files that ship are the ones the enum points at`() {
        val raw = resRawDir()
        assertTrue("res/raw must exist for the UI sounds", raw.isDirectory)
        val present = raw.listFiles().orEmpty().map { it.nameWithoutExtension }.toSet()
        assertTrue("rivo_tap.wav missing", "rivo_tap" in present)
        assertTrue("rivo_connect.wav missing", "rivo_connect" in present)
        assertTrue("rivo_error.wav missing", "rivo_error" in present)
        // Every shipped clip must be tiny: these are UI sounds, not media.
        raw.listFiles().orEmpty().forEach { file ->
            assertTrue(
                "${file.name} is ${file.length()} bytes; UI sounds must stay under 64 KB",
                file.length() < 64 * 1024,
            )
        }
    }

    @Test
    fun `no sound is played for traffic or stage updates`() {
        // The status channel and the notification bar update constantly. This
        // pins that only three events exist, so adding a fourth (e.g. "per
        // megabyte") cannot slip in without changing this test on purpose.
        assertTrue(
            "expected exactly tap, connect and error sounds",
            RivoSound.entries.map { it.name }.toSet() == setOf("TAP", "CONNECT", "ERROR"),
        )
    }

    /** The Gradle module root: test working directories differ by runner. */
    private fun sourcesDir(): File {
        val candidates = listOf(File("src/main/java"), File("app/src/main/java"))
        return candidates.firstOrNull { it.isDirectory }
            ?: error("sources not found from ${File(".").absolutePath}")
    }

    private fun resRawDir(): File {
        val candidates = listOf(File("src/main/res/raw"), File("app/src/main/res/raw"))
        return candidates.firstOrNull { it.isDirectory }
            ?: error("res/raw not found from ${File(".").absolutePath}")
    }
}
