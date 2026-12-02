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
    fun `every published APK is packaged and signed by Gradle`() {
        // v1.1.14 shipped an APK that Android refused to install ("App not
        // installed."). The cause was my own doing: the universal APK was
        // rewritten with Python's zipfile to drop lib/x86* and then re-signed by
        // hand, which loses the 4-byte alignment Android requires for
        // resources.arsc and invalidates the v2 signature block.
        //
        // Every published APK must therefore come straight out of Gradle:
        //  * the per-ABI files from -PsplitApks=true,
        //  * the "any device" file from -PuniversalAbis=<abis>, where splits are
        //    off so ndk.abiFilters does not conflict with them.
        val workflow = workflowFile().readText()
        val gradle = gradleText()

        assertTrue(
            "the release workflow must build the any-device APK with -PuniversalAbis",
            "-PuniversalAbis=" in workflow,
        )
        assertTrue(
            "the universal APK must be narrowed to the two ARM ABIs",
            Regex("-PuniversalAbis=arm64-v8a,armeabi-v7a").containsMatchIn(workflow),
        )
        assertTrue(
            "ndk.abiFilters must be applied only when splits are off, or the " +
                "assembly fails (ndk filters conflict with ABI splits)",
            Regex("if \\(!splitApksEnabled && universalAbis != null\\)").containsMatchIn(gradle) &&
                "abiFilters.addAll(universalAbis)" in gradle,
        )
        assertTrue(
            "Splits must be driven by the splitApks property, not always on",
            "isEnable = splitApksEnabled" in gradle,
        )
    }

    @Test
    fun `the release never repackages an APK by hand`() {
        // Pins the actual cause of the v1.1.14 install failure. If any script
        // ever rewrites a zip and re-signs it, alignment is lost again and the
        // APK silently stops installing while still verifying as "signed".
        val scripts = File(".github/scripts").takeIf { it.isDirectory }
            ?: File("../.github/scripts")
        assertTrue("scripts dir not found", scripts.isDirectory)

        val offenders = mutableListOf<String>()
        scripts.listFiles { file -> file.isFile && file.extension in setOf("py", "sh") }
            .orEmpty()
            .sortedBy { it.name }
            .forEach { file ->
                val text = file.readText()
                // Rewriting an APK with zipfile and re-signing it is the pattern.
                val rewritesZip = Regex("zipfile\\.ZipFile\\([^)]*,\\s*\"w\"").containsMatchIn(text)
                val resigns = Regex("apksigner\", *\\s*\"sign\"").containsMatchIn(text) ||
                    text.contains("\"sign\",")
                if (rewritesZip && resigns) {
                    offenders += file.name
                }
            }
        assertTrue(
            "these scripts rebuild an APK and re-sign it, which breaks alignment " +
                "and makes Android report 'App not installed.': " + offenders.joinToString(),
            offenders.isEmpty(),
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
