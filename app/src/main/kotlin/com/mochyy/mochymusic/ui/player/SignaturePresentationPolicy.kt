package com.mochyy.mochymusic.ui.player

/** Portrait presentation only: no playback or preference mutations. */
internal object SignaturePresentationPolicy {
    // Keep the thumbnail during mini-player morphs and in lyrics/editor.
    fun foregroundArtAlpha(signature: Boolean, editing: Boolean, progress: Float, lyrics: Float): Float {
        if (!signature || editing) return 1f
        val opening = ((progress - .58f) / .32f).coerceIn(0f, 1f)
        val lyricReveal = (lyrics / .25f).coerceIn(0f, 1f)
        return (1f - opening + opening * lyricReveal).coerceIn(0f, 1f)
    }

    // Once the static/live media underlay fully covers the screen, avoid drawing
    // a second blurred artwork behind it. Transitions and lyrics retain the old backdrop.
    fun mediaOnlyBackdrop(signature: Boolean, editing: Boolean, progress: Float, lyrics: Float): Boolean =
        signature && !editing && progress >= .98f && lyrics <= .02f

    fun usePlayerOverlay(progress: Float): Boolean = progress > .001f

    fun flowClock(visible: Boolean, playing: Boolean, motion: Boolean, economy: Boolean): Boolean =
        visible && playing && motion && !economy

    fun canCaptureMedia(visible: Boolean, enabled: Boolean, obscured: Boolean, now: Long, last: Long): Boolean =
        visible && enabled && !obscured && (last == Long.MIN_VALUE || now >= last && now - last >= 400L)
}
