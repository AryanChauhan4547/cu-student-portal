package com.aryan.custudentportal.security

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** PIN is never stored plain: PBKDF2-HMAC-SHA256, random 16-byte salt, 120k iterations. */
object PinHasher {
    private const val ITERATIONS = 120_000
    private const val KEY_BITS = 256

    fun newSalt(): String {
        val b = ByteArray(16); SecureRandom().nextBytes(b)
        return Base64.getEncoder().encodeToString(b)
    }

    fun hash(pin: String, saltB64: String): String {
        val salt = Base64.getDecoder().decode(saltB64)
        val spec = PBEKeySpec(pin.toCharArray(), salt, ITERATIONS, KEY_BITS)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return Base64.getEncoder().encodeToString(bytes)
    }

    fun verify(pin: String, saltB64: String, expectedHashB64: String): Boolean {
        if (saltB64.isBlank() || expectedHashB64.isBlank()) return false
        val actual = Base64.getDecoder().decode(hash(pin, saltB64))
        val expected = Base64.getDecoder().decode(expectedHashB64)
        return MessageDigest.isEqual(actual, expected) // constant-time
    }

    fun isValidPin(pin: String): Boolean = pin.length in 4..6 && pin.all { it.isDigit() }
}

/** Pure failed-attempt policy: 5 wrong PINs wipe all local data. */
object AttemptPolicy {
    const val MAX_ATTEMPTS = 5
    fun remaining(failedSoFar: Int): Int = (MAX_ATTEMPTS - failedSoFar).coerceAtLeast(0)
    fun shouldWipe(failedSoFar: Int): Boolean = failedSoFar >= MAX_ATTEMPTS
    fun showWarning(failedSoFar: Int): Boolean = failedSoFar >= 3
}

data class SecurityState(
    val pinEnabled: Boolean = false,
    val pinHash: String = "",
    val pinSalt: String = "",
    val biometricEnabled: Boolean = false,
    val lockTimeoutMin: Int = 1,
    val failedAttempts: Int = 0,
    val screenshotBlockAll: Boolean = false,
    val setupPrompted: Boolean = false,
    val pinLength: Int = 4
)

private val Context.secDs by preferencesDataStore("security")

class SecurityPrefs(private val context: Context) {
    val state: Flow<SecurityState> = context.secDs.data.map { p ->
        SecurityState(
            pinEnabled = p[booleanPreferencesKey("pinEnabled")] ?: false,
            pinHash = p[stringPreferencesKey("pinHash")] ?: "",
            pinSalt = p[stringPreferencesKey("pinSalt")] ?: "",
            biometricEnabled = p[booleanPreferencesKey("biometric")] ?: false,
            lockTimeoutMin = p[intPreferencesKey("lockTimeoutMin")] ?: 1,
            failedAttempts = p[intPreferencesKey("failedAttempts")] ?: 0,
            screenshotBlockAll = p[booleanPreferencesKey("screenshotAll")] ?: false,
            setupPrompted = p[booleanPreferencesKey("setupPrompted")] ?: false,
            pinLength = p[intPreferencesKey("pinLength")] ?: 4
        )
    }

    suspend fun save(s: SecurityState) = context.secDs.edit {
        it[booleanPreferencesKey("pinEnabled")] = s.pinEnabled
        it[stringPreferencesKey("pinHash")] = s.pinHash
        it[stringPreferencesKey("pinSalt")] = s.pinSalt
        it[booleanPreferencesKey("biometric")] = s.biometricEnabled
        it[intPreferencesKey("lockTimeoutMin")] = s.lockTimeoutMin
        it[intPreferencesKey("failedAttempts")] = s.failedAttempts
        it[booleanPreferencesKey("screenshotAll")] = s.screenshotBlockAll
        it[booleanPreferencesKey("setupPrompted")] = s.setupPrompted
        it[intPreferencesKey("pinLength")] = s.pinLength
    }

    suspend fun clear() = context.secDs.edit { it.clear() }
}

/**
 * Best-effort root detection (su binaries, Magisk/KernelSU paths & packages,
 * test-keys build tags, dangerous system properties). Not foolproof against
 * a determined attacker hiding root, but blocks the common cases.
 */
object RootDetector {
    val suPaths = listOf(
        "/system/bin/su", "/system/xbin/su", "/sbin/su", "/system/su",
        "/system/bin/.ext/.su", "/system/usr/we-need-root/su-backup",
        "/data/local/xbin/su", "/data/local/bin/su", "/data/local/su",
        "/su/bin/su", "/magisk/.core/bin/su", "/data/adb/magisk", "/data/adb/ksu",
        "/sbin/.magisk", "/data/adb/modules"
    )
    val rootPackages = listOf(
        "com.topjohnwu.magisk", "io.github.huskydg.magisk", "me.weishu.kernelsu",
        "eu.chainfire.supersu", "com.noshufou.android.su", "com.koushikdutta.superuser",
        "com.thirdparty.superuser", "com.yellowes.su", "com.zachspong.temprootremovejb",
        "com.ramdroid.appquarantine", "com.devadvance.rootcloak", "de.robv.android.xposed.installer"
    )

    fun isRooted(context: Context): Boolean {
        if (Build.TAGS?.contains("test-keys") == true) return true
        if (suPaths.any { File(it).exists() }) return true
        val pm = context.packageManager
        if (rootPackages.any { pkg ->
                try { pm.getPackageInfo(pkg, 0); true }
                catch (e: PackageManager.NameNotFoundException) { false }
            }) return true
        // Dangerous props via reflection on android.os.SystemProperties
        try {
            val clazz = Class.forName("android.os.SystemProperties")
            val get = clazz.getMethod("get", String::class.java)
            val debuggable = get.invoke(null, "ro.debuggable") as? String
            val secure = get.invoke(null, "ro.secure") as? String
            if (debuggable == "1" || secure == "0") return true
        } catch (e: Exception) { /* ignore */ }
        return false
    }
}
