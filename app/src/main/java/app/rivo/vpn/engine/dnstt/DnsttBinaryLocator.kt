package app.rivo.vpn.engine.dnstt

import android.content.Context
import android.os.Build
import java.io.File

sealed class DnsttBinaryResult {
    data class Found(val executable: File, val abi: String) : DnsttBinaryResult()
    data class Missing(val primaryAbi: String) : DnsttBinaryResult() {
        val errorMessage: String
            get() = "dnstt client is not available on this device (processor type: $primaryAbi)"
    }
}

object DnsttBinaryLocator {
    private val supportedAbis = setOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
    private const val BINARY_NAME = "libdnsttclient.so"

    fun locate(context: Context): DnsttBinaryResult {
        val abis = Build.SUPPORTED_ABIS ?: emptyArray()
        val primaryAbi = abis.firstOrNull() ?: "unknown"
        val matchingAbi = abis.firstOrNull { it in supportedAbis }
            ?: return DnsttBinaryResult.Missing(primaryAbi)

        val nativeDir = context.applicationInfo?.nativeLibraryDir
            ?: return DnsttBinaryResult.Missing(matchingAbi)

        val binary = File(nativeDir, BINARY_NAME)
        if (!binary.exists() || !binary.isFile) {
            return DnsttBinaryResult.Missing(matchingAbi)
        }
        if (!binary.canExecute()) {
            runCatching { binary.setExecutable(true, false) }
        }
        if (!binary.canExecute()) {
            return DnsttBinaryResult.Missing(matchingAbi)
        }
        return DnsttBinaryResult.Found(binary, matchingAbi)
    }
}
