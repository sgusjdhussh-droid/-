package com.wesal.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneAuthValidationTest {
    @Test
    fun passwordMustBeAtLeastFourCharactersAfterTrim() {
        assertFalse(PhoneAuthValidation.validPassword("  "))
        assertFalse(PhoneAuthValidation.validPassword("abc"))
        assertTrue(PhoneAuthValidation.validPassword("abcd"))
        assertTrue(PhoneAuthValidation.validPassword(" كلمة مرور "))
    }

    @Test
    fun displayNameMustHaveAtLeastTwoCharactersAfterTrim() {
        assertFalse(PhoneAuthValidation.validDisplayName(" "))
        assertFalse(PhoneAuthValidation.validDisplayName("A"))
        assertTrue(PhoneAuthValidation.validDisplayName("Am"))
        assertTrue(PhoneAuthValidation.validDisplayName("وصال"))
    }
}
