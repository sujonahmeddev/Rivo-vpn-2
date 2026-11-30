package app.rivo.vpn.engine.singbox

import android.content.Context
import android.os.Build
import app.rivo.vpn.core.util.Base64Codec
import java.io.File
import java.security.MessageDigest

sealed class LibboxBinaryResult {
    data class Found(val executable: File, val abi: String) : LibboxBinaryResult()

    data class Missing(val primaryAbi: String) : LibboxBinaryResult() {
        val errorMessage: String
            get() = "sing-box core is not available on this device (processor type: $primaryAbi)"
    }
}

/**
 * Locates the pinned sing-box binary that CI packages for each ABI as
 * `libsingbox-core.so`, exactly like `libdnsttclient.so`:
 * `useLegacyPackaging = true` extracts it into `nativeLibraryDir`, where it is
 * a normal executable.
 *
 * Standalone (no libbox / gomobile) so the APK keeps a single copy of the core
 * per ABI and the existing `ProcessBuilder` + log-pipeline model keeps working
 * for both engines. See `README.md` for the rationale.
 */
object LibboxBinaryLocator {
    private val supportedAbis = setOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")

    const val BINARY_NAME = "libsingbox-core.so"

    /**
     * Runs the core's own JSON validator before it is used for traffic, so an
     * invalid generated config fails with the core's message instead of a
     * silent no-traffic tunnel. The result is cached per executable identity.
     */
    @Volatile
    private var lastCheck: Pair<String, Boolean>? = null

    fun locate(context: Context): LibboxBinaryResult {
        val abis = Build.SUPPORTED_ABIS ?: emptyArray()
        val primaryAbi = abis.firstOrNull() ?: "unknown"
        val matchingAbi = abis.firstOrNull { it in supportedAbis }
            ?: return LibboxBinaryResult.Missing(primaryAbi)

        val nativeDir = context.applicationInfo?.nativeLibraryDir
            ?: return LibboxBinaryResult.Missing(matchingAbi)

        val binary = File(nativeDir, BINARY_NAME)
        if (!binary.exists() || !binary.isFile) {
            return LibboxBinaryResult.Missing(matchingAbi)
        }
        if (!binary.canExecute()) {
            runCatching { binary.setExecutable(true, false) }
        }
        if (!binary.canExecute()) {
            return LibboxBinaryResult.Missing(matchingAbi)
        }
        return LibboxBinaryResult.Found(binary, matchingAbi)
    }

    /** `sing-box version` output, used for logs and About diagnostics. */
    fun version(executable: File): String? {
        return runCatching {
            val process = ProcessBuilder(executable.absolutePath, "version").redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            process.waitFor()
            output.lineSequence().firstOrNull { it.contains("sing-box version", ignoreCase = true) }
                ?.trim()
                ?: output.lines().firstOrNull()?.trim()
        }.getOrNull()
    }

    /**
     * Executable identity (path + size + mtime) so the "core actually runs on
     * this device" check is done once per install rather than per connect.
     */
    private fun identity(executable: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(executable.absolutePath.toByteArray())
        digest.update(executable.length().toString().toByteArray())
        digest.update(executable.lastModified().toString().toByteArray())
        return Base64Codec.encode(digest.digest())
    }

    fun markVerified(executable: File) {
        lastCheck = identity(executable) to true
    }

    fun isVerified(executable: File): Boolean = lastCheck?.let { (id, ok) ->
        ok && id == identity(executable)
    } ?: false
}
