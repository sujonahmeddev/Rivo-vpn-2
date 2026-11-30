package app.rivo.vpn

import app.rivo.vpn.core.model.AppSettings
import app.rivo.vpn.core.model.Formatters
import app.rivo.vpn.ui.screens.SplitTunnelingResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FormattersAndRoutingTest {

    @Test
    fun `formatBytes and formatSpeed format B, KB, MB, GB`() {
        assertEquals("0 B", Formatters.formatBytes(0))
        assertEquals("512 B", Formatters.formatBytes(512))
        assertEquals("1.0 KB", Formatters.formatBytes(1024))
        assertEquals("2.5 MB", Formatters.formatBytes((2.5 * 1024 * 1024).toLong()))
        assertEquals("1.50 GB", Formatters.formatBytes((1.5 * 1024 * 1024 * 1024).toLong()))

        assertEquals("1.0 KB/s", Formatters.formatSpeed(1024))
        assertEquals(2048L, Formatters.computeInstantSpeedBps(1024L, 500L))
        assertEquals(0L, Formatters.computeInstantSpeedBps(-10L, 500L))
        assertEquals(0L, Formatters.computeInstantSpeedBps(100L, 0L))
    }

    @Test
    fun `formatPing and formatDuration handle edge cases`() {
        assertEquals("—", Formatters.formatPing(-1))
        assertEquals("42 ms", Formatters.formatPing(42))
        assertEquals("00:00", Formatters.formatDuration(0))
        assertEquals("05:09", Formatters.formatDuration(309))
        assertEquals("1:01:05", Formatters.formatDuration(3665))
    }

    @Test
    fun `SplitTunnelingResolver handles off, include mode, and exclude mode`() {
        val off = SplitTunnelingResolver.resolve(AppSettings(perAppEnabled = false))
        assertTrue(off.throughVpn.contains("All apps"))
        assertTrue(off.directBypassing.contains("Rivo VPN"))

        val includeZero = SplitTunnelingResolver.resolve(
            AppSettings(perAppEnabled = true, perAppMode = AppSettings.MODE_INCLUDE, perAppPackages = emptySet())
        )
        assertTrue(includeZero.throughVpn.startsWith("0 selected"))
        assertTrue(includeZero.note.contains("0 apps selected"))

        val includeTwo = SplitTunnelingResolver.resolve(
            AppSettings(perAppEnabled = true, perAppMode = AppSettings.MODE_INCLUDE, perAppPackages = setOf("a", "b"))
        )
        assertTrue(includeTwo.throughVpn.startsWith("2 selected"))
        assertEquals("Every app not selected", includeTwo.directBypassing)

        val excludeOne = SplitTunnelingResolver.resolve(
            AppSettings(perAppEnabled = true, perAppMode = AppSettings.MODE_EXCLUDE, perAppPackages = setOf("a"))
        )
        assertTrue(excludeOne.throughVpn.contains("1 bypassed"))
        assertTrue(excludeOne.directBypassing.startsWith("1 selected"))
    }

    @Test
    fun `ensureRivoFileName sanitizes and appends dot rivo only when necessary`() {
        assertEquals("my-backup.rivo", Formatters.ensureRivoFileName("my-backup"))
        assertEquals("my-backup.rivo", Formatters.ensureRivoFileName("my-backup.rivo"))
        assertEquals("my_backup.rivo", Formatters.ensureRivoFileName("MY_Backup.RIVO"))
        assertEquals("server-1-2.rivo", Formatters.ensureRivoFileName("  Server 1/2  "))
        assertEquals("rivo-export.rivo", Formatters.ensureRivoFileName("   "))
        assertEquals("rivo-export.rivo", Formatters.ensureRivoFileName(".rivo"))
    }

    @Test
    fun `deriveExportFileName formats title per Task 5-1 specification`() {
        assertEquals("rivo-export.rivo", app.rivo.vpn.ui.screens.deriveExportFileName("   "))
        assertEquals("rivo-backup.rivo", app.rivo.vpn.ui.screens.deriveExportFileName("Rivo backup"))
        assertEquals("server-1-2.rivo", app.rivo.vpn.ui.screens.deriveExportFileName("  Server 1/2  ".trimEnd('/')))
        assertEquals("team-pack-.rivo", app.rivo.vpn.ui.screens.deriveExportFileName("Team Pack!"))
    }
}
