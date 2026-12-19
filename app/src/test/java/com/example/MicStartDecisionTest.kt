package com.example

import org.junit.Assert.assertEquals
import org.junit.Test

class MicStartDecisionTest {
    @Test fun waitsUntilActivityIsResumedAndFocused() {
        assertEquals(MicStartDecision.WAIT, micStartDecision(true, false, true, true))
        assertEquals(MicStartDecision.WAIT, micStartDecision(true, true, false, true))
    }

    @Test fun startsWithAnyValidGrant() {
        assertEquals(MicStartDecision.START, micStartDecision(true, true, true, true))
    }

    @Test fun requestsPermissionIfItWasRevokedWhileWaiting() {
        assertEquals(MicStartDecision.REQUEST_PERMISSION, micStartDecision(true, true, true, false))
    }

    @Test fun doesNotStartWithoutAnExplicitRequest() {
        assertEquals(MicStartDecision.WAIT, micStartDecision(false, true, true, true))
    }
}
