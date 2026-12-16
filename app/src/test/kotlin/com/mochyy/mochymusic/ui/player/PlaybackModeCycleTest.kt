package com.mochyy.mochymusic.ui.player

import androidx.media3.common.Player
import org.junit.Assert.*
import org.junit.Test
class PlaybackModeCycleTest {
    @Test fun normalToAll() { assertEquals(PlaybackModeCycle.Mode(Player.REPEAT_MODE_ALL,false),PlaybackModeCycle.next(Player.REPEAT_MODE_OFF,false)) }
    @Test fun allToOne() { assertEquals(PlaybackModeCycle.Mode(Player.REPEAT_MODE_ONE,false),PlaybackModeCycle.next(Player.REPEAT_MODE_ALL,false)) }
    @Test fun oneToShuffle() { assertEquals(PlaybackModeCycle.Mode(Player.REPEAT_MODE_OFF,true),PlaybackModeCycle.next(Player.REPEAT_MODE_ONE,false)) }
    @Test fun shuffleToNormal() { assertEquals(PlaybackModeCycle.Mode(Player.REPEAT_MODE_OFF,false),PlaybackModeCycle.next(Player.REPEAT_MODE_OFF,true)) }
    @Test fun mixedStateResetsBoth() { assertEquals(PlaybackModeCycle.Mode(Player.REPEAT_MODE_OFF,false),PlaybackModeCycle.next(Player.REPEAT_MODE_ALL,true)) }
}
