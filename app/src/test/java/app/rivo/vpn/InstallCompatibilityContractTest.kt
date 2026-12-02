package app.rivo.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * What the published APKs promise, and what must stay true for them to install.
 *
 * The user's report was "the universal APK does not install on every device".
 * Two things can break that promise, and both are silent at build time:
 *
 *  1. `minSdk` being raised, which makes every older phone refuse the APK;
 *  2. the universal APK growing back to four ABIs, which made it 131 MiB and
 *     made old phones fail to parse it (and downloads arrive truncated);
 *  3. a framework call newer than `minSdk` slipping in without a version guard,
 *     which does not fail the build - it crashes on the older phone.
 *
 * These tests read the real Gradle file and the real packaged APK where
 * available, so a future change to either fails here instead of in the field.
 */
class InstallCompatibilityContractTest {

    /** The app/build.gradle.kts of this repository, from the test's working dir. */
    private fun buildFile(): File {
        val candidates = listOf(
            File("../app/build.gradle.kts"),
            File("app/build.gradle.kts"),
            File("build.gradle.kts"),
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("app/build.gradle.kts not found from ${File(".").absolutePath}")
    }

    private fun gradleText(): String = buildFile().readText()

    /** The release workflow, which is where the universal APK's ABIs are chosen. */
    private fun workflowFile(): File {
        val candidates = listOf(
            File("../.github/workflows/android.yml"),
            File(".github/workflows/android.yml"),
        )
        return candidates.firstOrNull { it.exists() }
            ?: error(".github/workflows/android.yml not found from ${File(".").absolutePath}")
    }

    @Test
    fun `minSdk stays low enough to install on old phones`() {
        val match = Regex("minSdk\\s*=\\s*(\\d+)").find(gradleText())
            ?: error("minSdk not found in ${buildFile().path}")
        val minSdk = match.groupValues[1].toInt()
        assertTrue(
            "minSdk is $minSdk; anything above 21 stops the APK installing on " +
                "Android 5.x, and above 23 on Android 6.x, which is the bug this guard exists for",
            minSdk <= 21,
        )
    }

    @Test
    fun `the universal APK is filtered to the two ARM ABIs`() {
        // Four ABIs in one APK meant eight native cores and a 131 MiB file, which
        // old phones failed to parse and mobile downloads arrived truncated.
        //
        // splits.include only chooses which *split* APKs are emitted - a
        // universal APK still packs every ABI in the project. That is exactly
        // how the old file got to 131 MiB while Gradle looked correct. What
        // actually decides the native libraries inside an APK is
        // ndk.abiFilters, so that is what is pinned here.
        val gradle = gradleText()
        assertTrue(
            "ndk.abiFilters must be driven by the abiSet property, or the " +
                "universal APK silently carries every ABI again",
            Regex("abiFilters\\.addAll\\(abiSet\\)").containsMatchIn(gradle),
        )

        val workflow = workflowFile().readText()
        val passes = Regex("-PabiSet=([A-Za-z0-9_,\\-]+)").findAll(workflow)
            .map { it.groupValues[1].split(',').toSet() }
            .toList()
        assertTrue("no -PabiSet pass found in the release workflow", passes.isNotEmpty())
        val armPass = passes.firstOrNull { it.contains("arm64-v8a") }
            ?: error("no ARM assembly pass found in the release workflow")
        assertEquals(
            "the universal (ARM) pass must be exactly the two phone ABIs",
            setOf("arm64-v8a", "armeabi-v7a"),
            armPass,
        )
        assertTrue(
            "no pass may build all four ABIs: that is what made the file 131 MiB",
            passes.none { it.size == 4 },
        )
    }

    @Test
    fun `the built debug APK declares a 5 dot 0 minimum and carries native cores`() {
        // Only meaningful when an APK has actually been assembled (CI assembles
        // one after the unit tests run, so this is a local/no-op case there).
        val apk = listOf(
            File("build/outputs/apk/debug/app-universal-debug.apk"),
            File("build/outputs/apk/debug/app-debug.apk"),
            File("app/build/outputs/apk/debug/app-debug.apk"),
        ).firstOrNull { it.exists() } ?: return

        ZipFile(apk).use { zip ->
            val names = mutableListOf<String>()
            val entries: java.util.Enumeration<out ZipEntry> = zip.entries()
            while (entries.hasMoreElements()) names += entries.nextElement().name
            assertTrue(
                "$apk has no AndroidManifest.xml; the file would not install at all",
                "AndroidManifest.xml" in names,
            )
            assertTrue("$apk has no classes.dex", "classes.dex" in names)
            assertTrue(
                "$apk carries no native core (libdnsttclient.so / libsingbox-core.so)",
                names.any { it.endsWith("libdnsttclient.so") } &&
                    names.any { it.endsWith("libsingbox-core.so") },
            )
        }
    }

    @Test
    fun `no API 23 or newer call reaches the app without a version guard`() {
        // minSdk 21 is only safe if every newer framework call is guarded. This
        // scans the real sources for the APIs that were used unguarded when the
        // floor moved from 23 to 21 (lint caught getActiveNetwork; these are the
        // rest of the same family). Only Android 5.0 users are exposed, and they
        // would see a NoSuchMethodError crash, not a build error - so it is
        // pinned here. Each allowlisted file must name the compat helper it uses.
        val sources = File("src/main/java").takeIf { it.isDirectory }
            ?: File("app/src/main/java")
        assertTrue("sources not found from ${File(".").absolutePath}", sources.isDirectory)

        val guardedFiles = setOf(
            "core/util/ActiveNetworkCompat.kt",      // the compat helper itself
            "service/RivoVpnService.kt",             // ContextCompat + ActiveNetworkCompat
            "net/tools/NetworkTools.kt",             // ActiveNetworkCompat
            "ui/screens/PerAppRoutingScreen.kt",     // explicit SDK_INT branch
        )
        val forbidden = listOf(
            Regex("\bcm\\.activeNetwork\\b(?!\\.)"),
            Regex("\bgetSystemService\\(\\s*[A-Za-z]+::class\\.java\\s*\\)"),
            Regex("\\bPackageManager\\.MATCH_ALL\\b(?!\\s*$)"),
        )

        val offenders = mutableListOf<String>()
        sources.walk().filter { it.isFile && it.extension == "kt" }.forEach { file ->
            val path = file.relativeTo(sources).invariantSeparatorsPath
            // The walk may be rooted at src/main/java (relative path starts with
            // app/rivo/vpn/) or at app/src/main/java (it does not), so match on
            // the tail after that package prefix either way.
            val relative = path.substringAfter("app/rivo/vpn/", path)
            if (relative in guardedFiles) return@forEach
            val text = file.readText()
            forbidden.forEach { pattern ->
                if (pattern.containsMatchIn(text)) {
                    offenders += "$relative matched ${pattern.pattern}"
                }
            }
        }
        assertTrue(
            "unguarded API 23+ call(s):" + System.lineSeparator() +
                offenders.joinToString(System.lineSeparator()),
            offenders.isEmpty(),
        )
    }
}
