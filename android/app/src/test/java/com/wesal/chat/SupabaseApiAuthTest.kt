package com.wesal.chat

import org.junit.Assert.assertTrue
import org.junit.Test

class SupabaseApiAuthTest {
    @Test
    fun missingPhoneAccountHasAnActionableSendError() {
        assertTrue(SupabaseApi.mapArabicError("auth_required").contains("سجّل حسابك"))
    }
}
