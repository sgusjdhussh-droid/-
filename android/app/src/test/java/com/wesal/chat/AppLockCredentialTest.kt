package com.wesal.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockCredentialTest {
    @Test
    fun rejectsShortOrLowComplexityCredentials() {
        assertFalse(AppLockCredential.isStrongEnough("1234567"))
        assertFalse(AppLockCredential.isStrongEnough("abcdefgh"))
        assertTrue(AppLockCredential.isStrongEnough("Wesal2026"))
        assertTrue(AppLockCredential.isStrongEnough("a-long-passphrase"))
    }

    @Test
    fun credentialRecordIsSaltedAndVerifiesOnlyCorrectPassword() {
        val password = "WesalPass2026!"
        val one = AppLockCredential.createRecord(password)
        val two = AppLockCredential.createRecord(password)
        assertNotEquals(one, two)
        assertTrue(AppLockCredential.verify(password, one))
        assertFalse(AppLockCredential.verify("wrong-password", one))
    }
}
