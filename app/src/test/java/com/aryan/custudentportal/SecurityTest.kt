package com.aryan.custudentportal

import com.aryan.custudentportal.security.AttemptPolicy
import com.aryan.custudentportal.security.PinHasher
import com.aryan.custudentportal.security.RootDetector
import org.junit.Assert.*
import org.junit.Test

class SecurityTest {
    @Test fun pinHashVerify() {
        val salt = PinHasher.newSalt()
        val hash = PinHasher.hash("2580", salt)
        assertTrue(PinHasher.verify("2580", salt, hash))
        assertFalse(PinHasher.verify("2581", salt, hash))
        assertFalse(PinHasher.verify("2580", PinHasher.newSalt(), hash))
        assertNotEquals("2580", hash)
    }

    @Test fun pinValidation() {
        assertTrue(PinHasher.isValidPin("1234"))
        assertTrue(PinHasher.isValidPin("123456"))
        assertFalse(PinHasher.isValidPin("123"))
        assertFalse(PinHasher.isValidPin("1234567"))
        assertFalse(PinHasher.isValidPin("12a4"))
        assertFalse(PinHasher.isValidPin(""))
    }

    @Test fun attemptPolicyWipeAtFive() {
        assertFalse(AttemptPolicy.shouldWipe(4))
        assertTrue(AttemptPolicy.shouldWipe(5))
        assertTrue(AttemptPolicy.shouldWipe(6))
        assertEquals(5, AttemptPolicy.remaining(0))
        assertEquals(2, AttemptPolicy.remaining(3))
        assertEquals(0, AttemptPolicy.remaining(5))
        assertFalse(AttemptPolicy.showWarning(2))
        assertTrue(AttemptPolicy.showWarning(3))
    }

    @Test fun rootCheckListsPresent() {
        assertTrue(RootDetector.suPaths.any { it.contains("magisk") })
        assertTrue(RootDetector.rootPackages.contains("com.topjohnwu.magisk"))
    }
}
