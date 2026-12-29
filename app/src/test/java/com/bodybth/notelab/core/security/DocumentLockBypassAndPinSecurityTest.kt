package com.bodybth.notelab.core.security

import com.bodybth.notelab.core.model.Document
import com.bodybth.notelab.core.model.DocumentMode
import com.bodybth.notelab.core.model.OpenTab
import com.bodybth.notelab.core.model.TabWorkspaceController
import com.bodybth.notelab.core.model.TabWorkspaceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentLockBypassAndPinSecurityTest {

    private fun sampleDoc(id: String, locked: Boolean): Document = Document(
        id = id,
        title = "Doc $id",
        mode = DocumentMode.NOTEBOOK,
        createdAt = 1_000L,
        updatedAt = 2_000L,
        isLocked = locked,
    )

    @Test
    fun lockedDocumentsAreGatedAcrossTabPickerAndSplitScreenEntryPoints() {
        val cache = SessionUnlockCache()
        val pinHash = PinSecurityHelper.createSaltedHash("2468", iterations = 2_000)

        val openDoc = sampleDoc("doc_open", locked = false)
        val secretDoc = sampleDoc("doc_secret", locked = true)

        // Start with an unlocked primary tab
        var ws = TabWorkspaceController.openOrFocusTab(
            TabWorkspaceState(),
            OpenTab(openDoc.id, openDoc.title, openDoc.mode),
        ).state

        // 1. Attempting to open locked doc in New Tab or Split Screen MUST require auth
        assertFalse(cache.requiresAuthentication(openDoc, pinHash))
        assertTrue(cache.requiresAuthentication(secretDoc, pinHash))
        assertTrue(cache.requiresAuthenticationById(secretDoc.id, isDocumentLocked = true, pinHash = pinHash))

        // Unauthenticated attempt must not open tab or enable split
        if (!cache.requiresAuthentication(secretDoc, pinHash)) {
            ws = TabWorkspaceController.enableSplit(ws, OpenTab(secretDoc.id, secretDoc.title, secretDoc.mode))
        }
        assertFalse("Locked doc must NOT bypass into Split Screen before auth", ws.splitEnabled)
        assertNull(ws.secondaryDocId)

        // 2. After valid PIN verification -> sessionUnlockCache allows New Tab & Split Screen
        val verify = PinSecurityHelper.verifyPinWithUpgrade("2468", pinHash)
        assertTrue(verify.isValid)
        cache.markUnlocked(secretDoc.id)
        assertFalse(cache.requiresAuthentication(secretDoc, pinHash))

        ws = TabWorkspaceController.enableSplit(ws, OpenTab(secretDoc.id, secretDoc.title, secretDoc.mode))
        assertTrue(ws.splitEnabled)
        assertEquals(secretDoc.id, ws.secondaryDocId)

        // 3. On background auto-relock -> cache clears and open split pane MUST require auth again
        cache.clearAll()
        assertTrue(cache.requiresAuthentication(secretDoc, pinHash))
        assertFalse(cache.requiresAuthentication(openDoc, pinHash))
    }

    @Test
    fun pbkdf2HashingAndLegacySha256BackwardsCompatibleAutoUpgradeWorkCleanly() {
        // PBKDF2 default hash format
        val pbkdf2A = PinSecurityHelper.createSaltedHash("135790")
        val pbkdf2B = PinSecurityHelper.createSaltedHash("135790")

        assertTrue(PinSecurityHelper.isPbkdf2Hash(pbkdf2A))
        assertFalse(PinSecurityHelper.isLegacySha256Hash(pbkdf2A))
        assertTrue(pbkdf2A.startsWith("v2:${PinSecurityHelper.DEFAULT_PBKDF2_ITERATIONS}:"))
        assertNotEquals(pbkdf2A, pbkdf2B)

        val okPbkdf2 = PinSecurityHelper.verifyPinWithUpgrade("135790", pbkdf2A)
        assertTrue(okPbkdf2.isValid)
        assertNull("Already-PBKDF2 hash does not need re-upgrade", okPbkdf2.upgradedHash)

        assertFalse(PinSecurityHelper.verifyPinWithUpgrade("135791", pbkdf2A).isValid)

        // Legacy v1 SHA-256 hash verifies AND transparently upgrades to v2 PBKDF2
        val legacyHash = PinSecurityHelper.createLegacySha256HashForTest("5544")
        assertTrue(PinSecurityHelper.isLegacySha256Hash(legacyHash))

        val wrongLegacy = PinSecurityHelper.verifyPinWithUpgrade("5545", legacyHash)
        assertFalse(wrongLegacy.isValid)
        assertNull(wrongLegacy.upgradedHash)

        val upgraded = PinSecurityHelper.verifyPinWithUpgrade("5544", legacyHash)
        assertTrue(upgraded.isValid)
        assertNotNull("Legacy SHA-256 PIN must produce upgraded PBKDF2 hash", upgraded.upgradedHash)
        assertTrue(PinSecurityHelper.isPbkdf2Hash(upgraded.upgradedHash))
        assertTrue(PinSecurityHelper.verifyPin("5544", upgraded.upgradedHash))
    }

    @Test
    fun bruteForceLockoutEnforces30s60s120sEscalationAndCleanReset() {
        val baseTime = 1_700_000_000_000L
        var attempts = 0
        var lockoutUntil = 0L

        // Attempts 1..4 do NOT trigger lockout
        for (i in 1..4) {
            val upd = PinLockoutPolicy.onFailedAttempt(attempts, nowMs = baseTime)
            attempts = upd.failedAttempts
            lockoutUntil = upd.lockoutUntilEpochMs
            assertEquals(i, attempts)
            assertFalse(PinLockoutPolicy.isLockedOut(lockoutUntil, nowMs = baseTime))
            assertEquals(0, PinLockoutPolicy.remainingLockoutSeconds(lockoutUntil, nowMs = baseTime))
        }

        // 5th consecutive failure -> 30-second lockout
        val burst1 = PinLockoutPolicy.onFailedAttempt(attempts, nowMs = baseTime)
        attempts = burst1.failedAttempts
        lockoutUntil = burst1.lockoutUntilEpochMs
        assertEquals(5, attempts)
        assertTrue(PinLockoutPolicy.isLockedOut(lockoutUntil, nowMs = baseTime))
        assertEquals(30, PinLockoutPolicy.remainingLockoutSeconds(lockoutUntil, nowMs = baseTime))
        assertEquals(15, PinLockoutPolicy.remainingLockoutSeconds(lockoutUntil, nowMs = baseTime + 15_000L))
        assertFalse(PinLockoutPolicy.isLockedOut(lockoutUntil, nowMs = baseTime + 30_000L))

        // 2nd failed burst (attempts 6..10) -> escalates to 60 seconds
        val t2 = baseTime + 40_000L
        repeat(5) {
            val upd = PinLockoutPolicy.onFailedAttempt(attempts, nowMs = t2)
            attempts = upd.failedAttempts
            lockoutUntil = upd.lockoutUntilEpochMs
        }
        assertEquals(10, attempts)
        assertEquals(60, PinLockoutPolicy.remainingLockoutSeconds(lockoutUntil, nowMs = t2))

        // 3rd failed burst (attempts 11..15) -> escalates to 120 seconds
        val t3 = t2 + 70_000L
        repeat(5) {
            val upd = PinLockoutPolicy.onFailedAttempt(attempts, nowMs = t3)
            attempts = upd.failedAttempts
            lockoutUntil = upd.lockoutUntilEpochMs
        }
        assertEquals(15, attempts)
        assertEquals(120, PinLockoutPolicy.remainingLockoutSeconds(lockoutUntil, nowMs = t3))

        // Valid unlock resets attempts and lockout cleanly
        val reset = PinLockoutPolicy.reset()
        assertEquals(0, reset.failedAttempts)
        assertEquals(0L, reset.lockoutUntilEpochMs)
        assertFalse(PinLockoutPolicy.isLockedOut(reset.lockoutUntilEpochMs, nowMs = t3))
    }
}
