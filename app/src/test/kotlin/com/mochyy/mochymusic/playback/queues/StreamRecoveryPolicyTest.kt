package com.mochyy.mochymusic.playback.queues

import org.junit.Assert.*
import org.junit.Test

class StreamRecoveryPolicyTest {
    @Test fun firstFailureCanAdvance() {
        assertTrue(StreamRecoveryPolicy.mayAdvance(1,0,1,3))
    }
    @Test fun fifthFailureCanAdvance() {
        assertTrue(StreamRecoveryPolicy.mayAdvance(5,4,5,7))
    }
    @Test fun repeatedFailuresStopAtLimit() {
        assertFalse(StreamRecoveryPolicy.mayAdvance(6,5,6,9))
    }
    @Test fun noNextOrSelfStops() {
        assertFalse(StreamRecoveryPolicy.mayAdvance(1,0,-1,3))
        assertFalse(StreamRecoveryPolicy.mayAdvance(1,0,0,3))
        assertFalse(StreamRecoveryPolicy.mayAdvance(1,2,3,3))
    }
    @Test fun staleRecoveryDoesNotAdvanceNewQueue() {
        assertFalse(StreamRecoveryPolicy.mayContinue(false,true,true,false))
        assertFalse(StreamRecoveryPolicy.mayContinue(true,false,true,false))
        assertFalse(StreamRecoveryPolicy.mayContinue(true,true,false,false))
    }
    @Test fun castingDisablesLocalRecovery() {
        assertFalse(StreamRecoveryPolicy.mayContinue(true,true,true,true))
    }
    @Test fun currentDeckCanRecover() {
        assertTrue(StreamRecoveryPolicy.mayContinue(true,true,true,false))
    }
    @Test fun timeoutIsBounded() {
        assertEquals(5L,StreamRecoveryPolicy.timeoutSeconds(0))
        assertEquals(20L,StreamRecoveryPolicy.timeoutSeconds(100))
        assertEquals(6L,StreamRecoveryPolicy.timeoutSeconds(6))
    }
}
