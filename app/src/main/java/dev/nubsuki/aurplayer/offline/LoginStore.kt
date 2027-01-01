// Keeps the server login, encrypted with a key that never leaves the phone.
package dev.nubsuki.aurplayer.offline

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONException
import org.json.JSONObject

private const val KEYSTORE = "AndroidKeyStore"
private const val KEY = "offline-login"
private const val CIPHER = "AES/GCM/NoPadding"
private const val IV_SIZE = 12
private const val TAG_BITS = 128

class LoginStore(context: Context) {
    private val preferences = context.getSharedPreferences("offline-login", Context.MODE_PRIVATE)

    fun save(login: Login) {
        val json = JSONObject()
            .put("server", login.server)
            .put("username", login.username)
            .put("salt", login.salt)
            .put("token", login.token)
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val secret = cipher.iv + cipher.doFinal(json.toString().toByteArray())
        preferences.edit().putString("login", Base64.encodeToString(secret, Base64.NO_WRAP)).apply()
    }

    /** Null without a login, or when the phone lost its key. */
    fun load(): Login? {
        val secret = Base64.decode(preferences.getString("login", null) ?: return null, Base64.NO_WRAP)
        return try {
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, secret, 0, IV_SIZE))
            val json = JSONObject(String(cipher.doFinal(secret, IV_SIZE, secret.size - IV_SIZE)))
            Login(
                json.getString("server"), json.getString("username"),
                json.getString("salt"), json.getString("token"),
            )
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: JSONException) {
            null
        }
    }

    fun clear() = preferences.edit().clear().apply()

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(KEY, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }
}
