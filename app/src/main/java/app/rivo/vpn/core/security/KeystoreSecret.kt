package app.rivo.vpn.core.security

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.annotation.RequiresApi
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The device's credential key, rooted in the Android Keystore.
 *
 * Why this exists: before this class, the AES key was derived from a plain
 * 32-byte seed file in `filesDir`. That file sat next to the encrypted database,
 * so anyone able to copy the app's data folder (root, a forensic image, a
 * full-backup dump) also held the key — the lock and the lock's key were in the
 * same drawer.
 *
 * From here on the key material lives inside the Keystore (TEE / StrongBox on
 * devices that have it) and never leaves it: the app can ask the chip to
 * encrypt or decrypt, but cannot copy the key out.
 *
 * Deliberate choices:
 *  * The key is bound to the device only. It is **not** tied to the lock screen
 *    or to biometrics, so a user who changes or removes their PIN keeps their
 *    saved configurations. Tying it to authentication would make their data
 *    unrecoverable, which is a far worse failure than the one we are fixing.
 *  * The legacy seed file is **not** deleted. The Keystore key and the old seed
 *    are combined, so neither one alone can decrypt anything, and a device whose
 *    Keystore is unavailable can still fall back to the old scheme instead of
 *    losing the user's data.
 *  * Below API 23 (Android 6.0) the Keystore has no AES API at all, so minSdk 21
 *    devices keep the legacy scheme and behave exactly as before.
 */
internal object KeystoreSecret {

    const val KEY_ALIAS = "rivo_credential_key_v2"

    /** True when this device/API level can do Keystore-backed AES-GCM. */
    val isSupported: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M

    /**
     * Wraps [seed] with the Keystore key. Returns `null` when the Keystore is
     * unusable on this device — callers must fall back, never fail closed.
     */
    fun wrap(seed: ByteArray): ByteArray? =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) null else wrapV23(seed)

    @RequiresApi(Build.VERSION_CODES.M)
    private fun wrapV23(seed: ByteArray): ByteArray? {
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, obtainKey())
            val iv = cipher.iv
            val wrapped = cipher.doFinal(seed)
            ByteArray(iv.size + wrapped.size).also { out ->
                System.arraycopy(iv, 0, out, 0, iv.size)
                System.arraycopy(wrapped, 0, out, iv.size, wrapped.size)
            }
        }.getOrNull()
    }

    /**
     * Reverses [wrap]. Returns `null` when the Keystore key is gone (a restore to
     * another device, a wiped Keystore) or the blob was tampered with, so the
     * caller can fall back to the legacy scheme rather than losing everything.
     */
    fun unwrap(wrapped: ByteArray): ByteArray? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return null
        if (wrapped.size <= GCM_IV_LEN) return null
        return unwrapV23(wrapped)
    }

    @RequiresApi(Build.VERSION_CODES.M)
    private fun unwrapV23(wrapped: ByteArray): ByteArray? {
        return runCatching {
            val iv = wrapped.copyOfRange(0, GCM_IV_LEN)
            val body = wrapped.copyOfRange(GCM_IV_LEN, wrapped.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, obtainKey(), GCMParameterSpec(TAG_BITS, iv))
            cipher.doFinal(body)
        }.getOrNull()
    }

    @RequiresApi(Build.VERSION_CODES.M)
    private fun obtainKey(): SecretKey {
        val keyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)
            ?.let { return it.secretKey }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                // Device-bound only: no user-authentication requirement, so
                // changing or clearing the lock screen can never brick the data.
                .setUserAuthenticationRequired(false)
                .build(),
        )
        return generator.generateKey()
    }

    private const val PROVIDER = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_IV_LEN = 12
    private const val TAG_BITS = 128
}
