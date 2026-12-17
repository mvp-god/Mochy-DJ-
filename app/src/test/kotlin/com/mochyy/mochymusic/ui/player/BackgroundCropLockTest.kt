package com.mochyy.mochymusic.ui.player
import org.junit.Assert.*
import org.junit.Test
class BackgroundCropLockTest {
    @Test fun stableAcrossSceneChanges() { val c=BackgroundCropLock(); val a=FrameReading(AxisReading.Inset(.1f),AxisReading.Inset(0f)); repeat(4){assertNull(c.offer(a))};assertEquals(0f to .1f,c.offer(a));repeat(20){assertNull(c.offer(FrameReading(AxisReading.Inset(0f),AxisReading.Inset(.2f))))} }
    @Test fun unknownDoesNotLock() { val c=BackgroundCropLock();repeat(20){assertNull(c.offer(FrameReading(AxisReading.Unknown,AxisReading.Unknown)))} }
}
