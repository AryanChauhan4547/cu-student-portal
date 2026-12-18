package com.aryan.custudentportal

import com.aryan.custudentportal.domain.UidAutofill
import org.junit.Assert.*
import org.junit.Test

class UidAutofillTest {
    @Test fun scriptContainsUidAndNextOnly() {
        val js = UidAutofill.script("26MCC101")
        assertTrue(js.contains("\"26MCC101\""))
        assertTrue(js.contains("label==='NEXT'"))
        assertTrue(js.contains("__cuNextClicked"))
        // Password/captcha are only ever skipped, never filled.
        assertTrue(js.contains("captcha|password|otp"))
        assertFalse(js.contains("LOGIN"))
    }

    @Test fun scriptEscapesUid() {
        val js = UidAutofill.script("a\"b\\c</script>")
        assertFalse(js.contains("a\"b"))
        assertTrue(js.contains("\\\""))
    }
}
