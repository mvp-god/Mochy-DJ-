package com.mochyy.mochymusic.ui.player

import com.mochyy.mochymusic.lyrics.LyricsEntry
import org.junit.Assert.*
import org.junit.Test
class MochiOverlayPolicyTest {
    private val lines = listOf(LyricsEntry(2000L,"First line"), LyricsEntry(4000L,"Second line"), LyricsEntry(6000L,"Third line"))
    @Test fun expandedPortraitCanRender() { assertTrue(MochiOverlayPolicy.visible(true,true,false,true,750f)) }
    @Test fun otherStyleOrCollapsedIsHidden() {
        assertFalse(MochiOverlayPolicy.visible(false,true,false,true,750f))
        assertFalse(MochiOverlayPolicy.visible(true,false,false,true,750f))
    }
    @Test fun editorAndPagesOwnTheirRenderer() {
        assertFalse(MochiOverlayPolicy.visible(true,true,true,true,750f))
        assertFalse(MochiOverlayPolicy.visible(true,true,false,false,750f))
    }
    @Test fun shortScreenKeepsSpace() { assertFalse(MochiOverlayPolicy.visible(true,true,false,true,599f)) }
    @Test fun noPrematureLine() { assertEquals(-1,MochiOverlayPolicy.activeIndex(lines,1000L)) }
    @Test fun usesCurrentLine() { assertEquals(1,MochiOverlayPolicy.activeIndex(lines,4500L)) }
    @Test fun noLyricsIsEmpty() { assertEquals(-1,MochiOverlayPolicy.activeIndex(emptyList(),5000L)) }
}
