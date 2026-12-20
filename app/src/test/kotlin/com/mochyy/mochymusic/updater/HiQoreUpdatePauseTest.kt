package com.mochyy.mochymusic.updater

import com.mochyy.mochymusic.core.updater.HiQoreAppUpdateChecksEnabled
import com.mochyy.mochymusic.core.updater.UpdateChannel
import com.mochyy.mochymusic.core.updater.getLatestRelease
import com.mochyy.mochymusic.core.updater.getPreviousRelease
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HiQoreUpdatePauseTest {
    @Test
    fun candidateDisablesUpdateDiscovery() {
        assertFalse(HiQoreAppUpdateChecksEnabled)
    }

    @Test
    fun bothChannelsReturnNoReleaseWithoutForcedLookup() = runBlocking {
        assertFalse(HiQoreAppUpdateChecksEnabled)
        for (channel in UpdateChannel.entries) {
            val latest = getLatestRelease(channel)
            assertTrue(latest.isSuccess)
            assertNull(latest.getOrThrow())
        }
    }

    @Test
    fun forcedLookupAndDowngradeAlsoStayPaused() = runBlocking {
        assertFalse(HiQoreAppUpdateChecksEnabled)
        for (channel in UpdateChannel.entries) {
            val latest = getLatestRelease(channel, force = true)
            val previous = getPreviousRelease(channel, force = true)
            assertTrue(latest.isSuccess)
            assertTrue(previous.isSuccess)
            assertNull(latest.getOrThrow())
            assertNull(previous.getOrThrow())
        }
    }
}
