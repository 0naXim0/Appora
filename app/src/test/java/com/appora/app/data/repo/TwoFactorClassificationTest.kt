package com.appora.app.data.repo

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests the classification that decides whether a failed two-factor step
 * keeps the sign-in attempt alive. The engine reports a rejected code as
 * "try a fresh 2FA code" — recoverable, because the session, key and
 * password of the attempt are all still valid — while anything else (a
 * session that truly expired, a password change, a network verdict) ends the
 * attempt. Getting this boundary wrong in either direction is bad: a
 * dead session that keeps asking for codes, or a live one thrown away.
 */
class TwoFactorClassificationTest {

    @Test
    fun theEnginesFreshCodeWordingIsRecoverable() {
        assertTrue(AccountRepository.isRejectedCode("The code was rejected; try a fresh 2FA code"))
        assertTrue(AccountRepository.isRejectedCode("verification failed; try a fresh 2FA code"))
    }

    @Test
    fun plainRejectionWordingsAreRecoverable() {
        assertTrue(AccountRepository.isRejectedCode("Your 2FA code is incorrect"))
        assertTrue(AccountRepository.isRejectedCode("the 2FA code was rejected by Apple"))
        assertTrue(AccountRepository.isRejectedCode("Invalid 2FA code"))
        assertTrue(AccountRepository.isRejectedCode("wrong 2fa code"))
    }

    @Test
    fun anExpiredSessionIsNotRecoverable() {
        // The session itself is dead — keeping the attempt would ask for
        // codes that can never succeed.
        assertFalse(AccountRepository.isRejectedCode("The verification session expired. Start sign-in again."))
    }

    @Test
    fun unrelatedFailuresAreNotRecoverable() {
        assertFalse(AccountRepository.isRejectedCode(null))
        assertFalse(AccountRepository.isRejectedCode(""))
        assertFalse(AccountRepository.isRejectedCode("Apple did not respond in time"))
        assertFalse(AccountRepository.isRejectedCode("incorrect password"))
        assertFalse(AccountRepository.isRejectedCode("This action could not be completed"))
    }
}
