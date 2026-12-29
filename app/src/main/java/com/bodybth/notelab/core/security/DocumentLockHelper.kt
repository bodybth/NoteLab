package com.bodybth.notelab.core.security

import android.content.Context
import android.content.ContextWrapper
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.bodybth.notelab.core.model.Document
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlin.math.ceil

/**
 * Outcome of verifying a PIN against a stored hash.
 * If the stored hash was a legacy v1 SHA-256 hash and the PIN matched, [upgradedHash] holds
 * the freshly computed v2 PBKDF2WithHmacSHA256 hash to persist transparently.
 */
data class PinVerifyResult(
    val isValid: Boolean,
    val upgradedHash: String? = null,
)

/**
 * Pure-Kotlin PBKDF2-HMAC-SHA256 PIN security helper for NoteLab Document Lock.
 *
 * Stored formats in DataStore:
 * - Current (`v2`): `v2:<iterations>:<hexSalt>:<hexPbkdf2>` (120,000 iterations, 256-bit key, 16-byte random salt)
 * - Legacy  (`v1`): `v1:<hexSalt>:<hexSha256(salt + ":" + pin)>` (verified for backwards compatibility
 *   and transparently upgraded to `v2` upon the next successful unlock).
 */
object PinSecurityHelper {
    private const val PREFIX_V1 = "v1"
    private const val PREFIX_V2 = "v2"
    private const val PBKDF2_ALGORITHM = "PBKDF2WithHmacSHA256"
    const val DEFAULT_PBKDF2_ITERATIONS = 120_000
    private const val KEY_LENGTH_BITS = 256
    private const val SALT_BYTES = 16
    private val secureRandom = SecureRandom()

    fun isValidPinFormat(pin: String): Boolean =
        pin.length in 4..6 && pin.all { it in '0'..'9' }

    fun isLegacySha256Hash(storedHash: String?): Boolean =
        storedHash != null && storedHash.startsWith("$PREFIX_V1:")

    fun isPbkdf2Hash(storedHash: String?): Boolean =
        storedHash != null && storedHash.startsWith("$PREFIX_V2:")

    /**
     * Generates a PBKDF2WithHmacSHA256 salted hash (`v2:<iterations>:<saltHex>:<keyHex>`).
     */
    fun createSaltedHash(
        pin: String,
        fixedSaltHex: String? = null,
        iterations: Int = DEFAULT_PBKDF2_ITERATIONS,
    ): String {
        require(isValidPinFormat(pin)) { "PIN must be 4 to 6 digits." }
        require(iterations >= 1_000) { "PBKDF2 iteration count must be >= 1000." }
        val saltBytes = if (fixedSaltHex != null) {
            hexToBytes(fixedSaltHex)
        } else {
            ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        }
        val saltHex = saltBytes.toHex()
        val keyHex = pbkdf2Hex(pin, saltBytes, iterations)
        return "$PREFIX_V2:$iterations:$saltHex:$keyHex"
    }

    /**
     * Generates a legacy v1 SHA-256 hash solely for backwards-compatibility migration tests.
     */
    internal fun createLegacySha256HashForTest(pin: String, fixedSaltHex: String? = null): String {
        require(isValidPinFormat(pin)) { "PIN must be 4 to 6 digits." }
        val saltHex = fixedSaltHex ?: ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }.toHex()
        val digestHex = sha256Hex("$saltHex:$pin")
        return "$PREFIX_V1:$saltHex:$digestHex"
    }

    fun verifyPin(pin: String, storedHash: String?): Boolean =
        verifyPinWithUpgrade(pin, storedHash).isValid

    /**
     * Verifies [pin] against [storedHash]. Supports both current `v2` PBKDF2 hashes and legacy
     * `v1` SHA-256 hashes; when a legacy `v1` hash succeeds, returns a fresh `v2` PBKDF2 hash
     * in [PinVerifyResult.upgradedHash] for transparent storage upgrade.
     */
    fun verifyPinWithUpgrade(pin: String, storedHash: String?): PinVerifyResult {
        if (storedHash.isNullOrBlank() || !isValidPinFormat(pin)) {
            return PinVerifyResult(isValid = false)
        }
        val parts = storedHash.split(":")
        return when (parts.firstOrNull()) {
            PREFIX_V2 -> {
                if (parts.size != 4) return PinVerifyResult(isValid = false)
                val iterations = parts[1].toIntOrNull() ?: return PinVerifyResult(isValid = false)
                if (iterations < 1_000) return PinVerifyResult(isValid = false)
                val saltBytes = runCatching { hexToBytes(parts[2]) }.getOrNull()
                    ?: return PinVerifyResult(isValid = false)
                val expectedHex = parts[3]
                val actualHex = pbkdf2Hex(pin, saltBytes, iterations)
                PinVerifyResult(isValid = constantTimeEquals(expectedHex, actualHex))
            }
            PREFIX_V1 -> {
                if (parts.size != 3) return PinVerifyResult(isValid = false)
                val saltHex = parts[1]
                val expectedHex = parts[2]
                val actualHex = sha256Hex("$saltHex:$pin")
                if (constantTimeEquals(expectedHex, actualHex)) {
                    PinVerifyResult(
                        isValid = true,
                        upgradedHash = createSaltedHash(pin),
                    )
                } else {
                    PinVerifyResult(isValid = false)
                }
            }
            else -> PinVerifyResult(isValid = false)
        }
    }

    private fun pbkdf2Hex(pin: String, salt: ByteArray, iterations: Int): String {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, KEY_LENGTH_BITS)
        return try {
            val factory = SecretKeyFactory.getInstance(PBKDF2_ALGORITHM)
            factory.generateSecret(spec).encoded.toHex()
        } finally {
            spec.clearPassword()
        }
    }

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.toHex()
    }

    private fun ByteArray.toHex(): String {
        val hexChars = "0123456789abcdef"
        val out = CharArray(size * 2)
        for (i in indices) {
            val v = this[i].toInt() and 0xFF
            out[i * 2] = hexChars[v ushr 4]
            out[i * 2 + 1] = hexChars[v and 0x0F]
        }
        return String(out)
    }

    private fun hexToBytes(hex: String): ByteArray {
        require(hex.length % 2 == 0) { "Invalid hex string length" }
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(hex[i * 2], 16)
            val lo = Character.digit(hex[i * 2 + 1], 16)
            require(hi >= 0 && lo >= 0) { "Invalid hex character" }
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or (a[i].code xor b[i].code)
        }
        return diff == 0
    }
}

/**
 * Pure-Kotlin rate-limited brute-force lockout policy persisted in DataStore.
 * - After 5 consecutive failed PIN attempts: 30s lockout.
 * - After 10 consecutive failed attempts (2nd burst): 60s lockout.
 * - After 15+ consecutive failed attempts (3rd+ burst): 120s lockout.
 * - Resets cleanly to 0 on valid PIN or Biometric unlock.
 */
object PinLockoutPolicy {
    const val ATTEMPTS_PER_LOCKOUT_BURST = 5
    const val FIRST_LOCKOUT_MS = 30_000L
    const val SECOND_LOCKOUT_MS = 60_000L
    const val MAX_LOCKOUT_MS = 120_000L

    data class LockoutUpdate(
        val failedAttempts: Int,
        val lockoutUntilEpochMs: Long,
    )

    fun isLockedOut(lockoutUntilEpochMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean =
        lockoutUntilEpochMs > nowMs

    fun remainingLockoutSeconds(lockoutUntilEpochMs: Long, nowMs: Long = System.currentTimeMillis()): Int {
        val diffMs = lockoutUntilEpochMs - nowMs
        if (diffMs <= 0L) return 0
        return ceil(diffMs / 1000.0).toInt().coerceAtLeast(1)
    }

    fun attemptsRemainingBeforeNextLockout(failedAttempts: Int): Int {
        val mod = failedAttempts % ATTEMPTS_PER_LOCKOUT_BURST
        return ATTEMPTS_PER_LOCKOUT_BURST - mod
    }

    fun onFailedAttempt(
        currentFailedAttempts: Int,
        nowMs: Long = System.currentTimeMillis(),
    ): LockoutUpdate {
        val nextAttempts = (currentFailedAttempts.coerceAtLeast(0)) + 1
        val lockoutUntil = if (nextAttempts >= ATTEMPTS_PER_LOCKOUT_BURST &&
            nextAttempts % ATTEMPTS_PER_LOCKOUT_BURST == 0
        ) {
            val burstIndex = nextAttempts / ATTEMPTS_PER_LOCKOUT_BURST
            val durationMs = when {
                burstIndex <= 1 -> FIRST_LOCKOUT_MS
                burstIndex == 2 -> SECOND_LOCKOUT_MS
                else -> MAX_LOCKOUT_MS
            }
            nowMs + durationMs
        } else {
            0L
        }
        return LockoutUpdate(failedAttempts = nextAttempts, lockoutUntilEpochMs = lockoutUntil)
    }

    fun reset(): LockoutUpdate = LockoutUpdate(failedAttempts = 0, lockoutUntilEpochMs = 0L)
}

/**
 * Shared session unlock cache & single lock-gate policy used across EVERY document-opening
 * entry point: Library cards, Open in New Tab picker, Split Screen picker, Split Current Tab,
 * Tab bar switching, startup tab restoration, and external Intents.
 */
class SessionUnlockCache {
    private val unlockedDocIds = ConcurrentHashMap.newKeySet<String>()

    fun isUnlocked(documentId: String): Boolean = unlockedDocIds.contains(documentId)

    fun markUnlocked(documentId: String) {
        unlockedDocIds.add(documentId)
    }

    fun markLocked(documentId: String) {
        unlockedDocIds.remove(documentId)
    }

    fun clearAll() {
        unlockedDocIds.clear()
    }

    fun snapshot(): Set<String> = unlockedDocIds.toSet()

    fun requiresAuthentication(
        document: Document,
        pinHash: String?,
        forceVerifyEvenIfUnlocked: Boolean = false,
    ): Boolean {
        if (!document.isLocked) return false
        if (pinHash.isNullOrBlank()) return false
        if (forceVerifyEvenIfUnlocked) return true
        return !isUnlocked(document.id)
    }

    fun requiresAuthenticationById(
        documentId: String,
        isDocumentLocked: Boolean,
        pinHash: String?,
    ): Boolean {
        if (!isDocumentLocked) return false
        if (pinHash.isNullOrBlank()) return false
        return !isUnlocked(documentId)
    }
}

/**
 * Lightweight Android BiometricPrompt wrapper with graceful fallback to NoteLab's PIN pad
 * when biometric hardware is absent or not enrolled (common on Galaxy Tab A7).
 */
object BiometricUnlockHelper {
    fun canUseBiometrics(context: Context): Boolean {
        val bm = BiometricManager.from(context)
        val res = bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK)
        return res == BiometricManager.BIOMETRIC_SUCCESS
    }

    fun authenticate(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        negativeButtonText: String,
        onSuccess: () -> Unit,
        onFallbackToPin: () -> Unit,
    ) {
        if (!canUseBiometrics(activity)) {
            onFallbackToPin()
            return
        }
        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onSuccess()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    onFallbackToPin()
                }
            },
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setNegativeButtonText(negativeButtonText)
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
            .build()
        runCatching { prompt.authenticate(info) }.onFailure { onFallbackToPin() }
    }

    fun findFragmentActivity(context: Context): FragmentActivity? {
        var cur: Context? = context
        while (cur != null) {
            if (cur is FragmentActivity) return cur
            cur = (cur as? ContextWrapper)?.baseContext
        }
        return null
    }
}
