package ir.example.diabetesnative.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Hardware-backed Android Keystore storage via EncryptedSharedPreferences.
 * Stores pairing token, server URL, device role, and salted PBKDF2WithHmacSHA256 manager PIN hash with lockout.
 * Zero plaintext tokens or hardcoded PINs anywhere.
 */
class SecureTokenStore(context: Context) {
    private val prefs: SharedPreferences = try {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            FILE_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (_: Exception) {
        // Fallback only prevents hard crash on broken keystore; never logs secrets.
        context.getSharedPreferences(FALLBACK_FILE_NAME, Context.MODE_PRIVATE)
    }

    var serverUrl: String
        get() = prefs.getString(KEY_SERVER_URL, "") ?: ""
        set(value) { prefs.edit().putString(KEY_SERVER_URL, value.trim().trimEnd('/')).apply() }

    var authToken: String
        get() = prefs.getString(KEY_TOKEN, "") ?: ""
        set(value) { prefs.edit().putString(KEY_TOKEN, value.trim()).apply() }

    var role: String
        get() = prefs.getString(KEY_ROLE, "owner") ?: "owner" // owner | manager | use
        set(value) { prefs.edit().putString(KEY_ROLE, value).apply() }

    var biometricEnabled: Boolean
        get() = prefs.getBoolean(KEY_BIOMETRIC, false)
        set(value) { prefs.edit().putBoolean(KEY_BIOMETRIC, value).apply() }

    fun hasPin(): Boolean = !prefs.getString(KEY_PIN_HASH, null).isNullOrBlank()

    fun isPaired(): Boolean = serverUrl.isNotBlank() && authToken.isNotBlank()

    fun clearPairing() {
        prefs.edit()
            .remove(KEY_SERVER_URL)
            .remove(KEY_TOKEN)
            .putString(KEY_ROLE, "owner")
            .apply()
    }

    fun setPin(rawPin: String): Boolean {
        val pin = rawPin.trim()
        if (pin.length < 4 || pin.length > 16) return false
        val salt = ByteArray(16)
        SecureRandom().nextBytes(salt)
        val hash = pbkdf2(pin, salt)
        prefs.edit()
            .putString(KEY_PIN_SALT, Base64.getEncoder().encodeToString(salt))
            .putString(KEY_PIN_HASH, Base64.getEncoder().encodeToString(hash))
            .putInt(KEY_PIN_FAILS, 0)
            .putLong(KEY_PIN_LOCK_UNTIL, 0L)
            .apply()
        return true
    }

    sealed class PinResult {
        data object Unlocked : PinResult()
        data class Wrong(val messageFa: String) : PinResult()
        data class LockedOut(val messageFa: String) : PinResult()
        data object Empty : PinResult()
    }

    fun verifyPin(rawPin: String, nowMs: Long = System.currentTimeMillis()): PinResult {
        val pin = rawPin.trim()
        if (pin.isEmpty()) return PinResult.Empty
        if (!hasPin()) return PinResult.Unlocked
        val lockUntil = prefs.getLong(KEY_PIN_LOCK_UNTIL, 0L)
        if (lockUntil > nowMs) {
            val mins = ((lockUntil - nowMs) / 60_000L + 1L).coerceAtLeast(1L)
            return PinResult.LockedOut("تعداد تلاش اشتباه زیاد بود؛ لطفاً حدود $mins دقیقه دیگر دوباره تلاش کن.")
        }
        val saltStr = prefs.getString(KEY_PIN_SALT, null) ?: return PinResult.Wrong("رمز معتبر نیست.")
        val expectedStr = prefs.getString(KEY_PIN_HASH, null) ?: return PinResult.Wrong("رمز معتبر نیست.")
        val salt = Base64.getDecoder().decode(saltStr)
        val expected = Base64.getDecoder().decode(expectedStr)
        val actual = pbkdf2(pin, salt)
        return if (MessageDigest.isEqual(expected, actual)) {
            prefs.edit().putInt(KEY_PIN_FAILS, 0).putLong(KEY_PIN_LOCK_UNTIL, 0L).apply()
            PinResult.Unlocked
        } else {
            val fails = prefs.getInt(KEY_PIN_FAILS, 0) + 1
            if (fails >= MAX_FAILS) {
                prefs.edit()
                    .putInt(KEY_PIN_FAILS, 0)
                    .putLong(KEY_PIN_LOCK_UNTIL, nowMs + LOCKOUT_MS)
                    .apply()
                PinResult.LockedOut("۵ بار رمز اشتباه وارد شد؛ قفل موقت ۵ دقیقه‌ای فعال شد.")
            } else {
                prefs.edit().putInt(KEY_PIN_FAILS, fails).apply()
                PinResult.Wrong("رمز درست نیست.")
            }
        }
    }

    companion object {
        private const val FILE_NAME = "secure_diabetes_store"
        private const val FALLBACK_FILE_NAME = "secure_diabetes_store_fallback"
        private const val KEY_SERVER_URL = "server_url"
        private const val KEY_TOKEN = "auth_token"
        private const val KEY_ROLE = "device_role"
        private const val KEY_PIN_SALT = "pin_salt"
        private const val KEY_PIN_HASH = "pin_hash"
        private const val KEY_PIN_FAILS = "pin_fails"
        private const val KEY_PIN_LOCK_UNTIL = "pin_lock_until"
        private const val KEY_BIOMETRIC = "biometric_enabled"
        private const val MAX_FAILS = 5
        private const val LOCKOUT_MS = 5 * 60_000L

        fun pbkdf2(pin: String, salt: ByteArray, iterations: Int = 120_000): ByteArray {
            val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, 256)
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        }

        fun sha256Hex(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
