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
    fun egyptianMobileNumbersRequireElevenDigitsAndSupportedPrefix() {
        assertTrue(PhoneAuthValidation.validPhoneInput("01012345678", "20"))
        assertTrue(PhoneAuthValidation.validPhoneInput("٠١١١٢٣٤٥٦٧٨", "20"))
        assertTrue(PhoneAuthValidation.validPhoneInput("+201212345678", "20"))
        assertFalse(PhoneAuthValidation.validPhoneInput("1012345678", "20"))
        assertFalse(PhoneAuthValidation.validPhoneInput("0101234567", "20"))
        assertFalse(PhoneAuthValidation.validPhoneInput("01312345678", "20"))
        assertFalse(PhoneAuthValidation.validPhoneInput("010123456789", "20"))
    }

    @Test
    fun otherSelectedCountriesUseExistingInternationalNormalizer() {
        assertTrue(PhoneAuthValidation.validPhoneInput("0551234567", "966"))
        assertTrue(PhoneAuthValidation.validPhoneInput("+966551234567", "20"))
        assertFalse(PhoneAuthValidation.validPhoneInput("12345", "966"))
    }

    @Test
    fun displayNameMustHaveAtLeastTwoCharactersAfterTrim() {
        assertFalse(PhoneAuthValidation.validDisplayName(" "))
        assertFalse(PhoneAuthValidation.validDisplayName("A"))
        assertTrue(PhoneAuthValidation.validDisplayName("Am"))
        assertTrue(PhoneAuthValidation.validDisplayName("وصال"))
    }
}
