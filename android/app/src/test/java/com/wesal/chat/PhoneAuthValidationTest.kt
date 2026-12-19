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
    fun egyptianLocalMobileNumbersRequireElevenDigitsAndSupportedPrefix() {
        listOf("01012345678", "01112345678", "01212345678", "01512345678", "٠١٠١٢٣٤٥٦٧٨")
            .forEach { assertTrue("expected valid Egyptian mobile: $it", PhoneAuthValidation.validPhoneInput(it, "20")) }
        listOf("1012345678", "0101234567", "01312345678", "010123456789", "01612345678")
            .forEach { assertFalse("expected invalid Egyptian mobile: $it", PhoneAuthValidation.validPhoneInput(it, "20")) }
    }

    @Test
    fun egyptianInternationalNumbersRequireValidMobilePrefixAndLength() {
        assertTrue(PhoneAuthValidation.validPhoneInput("+201012345678", "20"))
        assertTrue(PhoneAuthValidation.validPhoneInput("00201112345678", "20"))
        assertFalse(PhoneAuthValidation.validPhoneInput("+201312345678", "20"))
        assertFalse(PhoneAuthValidation.validPhoneInput("+20101234567", "20"))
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
