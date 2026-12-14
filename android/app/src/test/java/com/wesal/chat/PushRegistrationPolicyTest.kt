package com.wesal.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PushRegistrationPolicyTest {
    @Test fun sameTokenAndAccountDoesNotReregister() {
        assertFalse(PushRegistrationPolicy.needsRegistration(true, "token-a", "account-a", "token-a", "account-a"))
    }

    @Test fun sameTokenButDifferentAccountMustReregister() {
        assertTrue(PushRegistrationPolicy.needsRegistration(true, "token-a", "account-a", "token-a", "account-b"))
    }

    @Test fun changedFcmTokenMustReregister() {
        assertTrue(PushRegistrationPolicy.needsRegistration(true, "old-token", "account-a", "new-token", "account-a"))
    }

    @Test fun cannotRegisterWithoutPhoneAccountOrTokenOrAccountId() {
        assertFalse(PushRegistrationPolicy.needsRegistration(false, "", "", "token-a", "account-a"))
        assertFalse(PushRegistrationPolicy.needsRegistration(true, "", "", "", "account-a"))
        assertFalse(PushRegistrationPolicy.needsRegistration(true, "", "", "token-a", ""))
    }
}
