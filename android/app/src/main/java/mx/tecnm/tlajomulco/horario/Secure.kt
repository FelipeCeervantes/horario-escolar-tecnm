package mx.tecnm.tlajomulco.horario

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Textos cifrados en SharedPreferences (la sesión y el token de TecTlajo) con una llave AES-GCM del
 * Android Keystore: la llave nunca sale del teléfono. Los valores viejos sin cifrar se leen igual y se
 * vuelven a guardar cifrados, así nadie tiene que cerrar sesión al actualizar.
 */
object Secure {
    private const val ALIAS = "horario-escolar"
    private const val PREFIX = "v1:"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
        }.generateKey()
    }

    private fun encrypt(s: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return PREFIX + Base64.encodeToString(c.iv + c.doFinal(s.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(s: String): String? = runCatching {
        val b = Base64.decode(s.removePrefix(PREFIX), Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12)) }
        String(c.doFinal(b, 12, b.size - 12))
    }.getOrNull()

    fun get(prefs: SharedPreferences, name: String): String? {
        val v = prefs.getString(name, null) ?: return null
        if (v.startsWith(PREFIX)) return decrypt(v)
        put(prefs, name, v)   // valor de una versión anterior: se cifra ya
        return v
    }

    fun put(prefs: SharedPreferences, name: String, value: String?) {
        prefs.edit().putString(name, value?.let(::encrypt)).apply()
    }
}
