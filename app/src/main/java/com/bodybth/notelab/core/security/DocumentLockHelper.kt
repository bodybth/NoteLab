package com.bodybth.notelab.core.security

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Pure-Kotlin salted SHA-256 PIN security helper for NoteLab Document Lock.
 * Stored format in DataStore: `v1:<hexSalt>:<hexSha256(salt + ":" + pin)>`.
 */
object PinSecurityHelper {
    private const val PREFIX = "v1"
    private const val SALT_BYTES = 16
    private val secureRandom = SecureRandom()

    fun isValidPinFormat(pin: String): Boolean =
        pin.length in 4..6 && pin.all { it in '0'..'9' }

    fun createSaltedHash(pin: String, fixedSaltHex: String? = null): String {
        require(isValidPinFormat(pin)) { "PIN must be 4 to 6 digits." }
        val saltHex = fixedSaltHex ?: ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }.toHex()
        val digestHex = sha256Hex("$saltHex:$pin")
        return "$PREFIX:$saltHex:$digestHex"
    }

    fun verifyPin(pin: String, storedHash: String?): Boolean {
        if (storedHash.isNullOrBlank() || !isValidPinFormat(pin)) return false
        val parts = storedHash.split(":")
        if (parts.size != 3 || parts[0] != PREFIX) return false
        val saltHex = parts[1]
        val expectedHex = parts[2]
        val actualHex = sha256Hex("$saltHex:$pin")
        return constantTimeEquals(expectedHex, actualHex)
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
            cur = (cur as? android.content.ContextWrapper)?.baseContext
        }
        return null
    }
}
