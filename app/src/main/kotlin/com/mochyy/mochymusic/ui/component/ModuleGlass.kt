// a look module's own glass for the nav bar, the wide bar and the mini player: what's under the bar, blurred, then the module's agsl over it (docs/notes/module-glass.md)

package com.mochyy.mochymusic.ui.component

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import com.mochyy.mochymusic.ui.theme.QoreOpticalConfig
import com.mochyy.mochymusic.ui.theme.QoreGlassPolicy
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.mochyy.mochymusic.constants.BlurQuality
import com.mochyy.mochymusic.modules.skin.ActiveGlass
import kotlin.math.ceil
import timber.log.Timber

/** the effect a bar last built from a glass, kept while nothing it depends on changes */
private class GlassEffectCache {
    var glass: ActiveGlass? = null
    var width = -1f
    var height = -1f
    var margin = -1
    var low = false
    var chrome = 0
    var accent = 0
    var pillRect: androidx.compose.ui.geometry.Rect? = null
    var pillShown = 0f
    var pillLift = 0f
    var kind = -1f
    var density = -1f
    var blur = -1f
    var cornerDp = Float.NaN
    var effect: RenderEffect? = null
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
internal fun ModuleChromeGlass(
    state: GlassState,
    glass: ActiveGlass,
    pureBlack: Boolean,
    accentWash: (() -> Color)?,
    surface: ChromeSurface,
    modifier: Modifier = Modifier,
    pill: ((Size) -> ChromePill?)? = null,
    cornerRadiusDp: Float? = null,
    chromeColor: Color? = null,
) {
    val density = LocalDensity.current
    val accent = androidx.compose.material3.MaterialTheme.colorScheme.primary.toArgb()
    val low = LocalBlurQuality.current == BlurQuality.LOW
    // low quality blurs a little less, the shader hears the quality and can skip its own extras
    val blurPx = with(density) { glass.blurDp.dp.toPx() } * (if (low) 0.7f else 1f)
    // the shader may read this far past the bar, and the blur needs room past that so the edge isn't made up
    val margin = ceil(with(density) { glass.marginDp.dp.toPx() } + blurPx * 2f + 2f).toInt()
    val chrome = (if (pureBlack) Color.Black else (chromeColor ?: GlassChromeColor)).toArgb()
    var position by remember { mutableStateOf(Offset.Zero) }
    val cache = remember { GlassEffectCache() }
    // each surface owns its RuntimeShader; keyed by source so slider moves update uniforms without recompiling SkSL
    val shader = remember(glass.shaderSource, glass.shader) {
        glass.shaderSource?.let { source ->
            runCatching { createAgslShader(source) }
                .onFailure { Timber.w(it, "Glass shader unavailable: %s", glass.moduleId) }
                .getOrNull()
        } ?: glass.shader
    }
    // An API/vendor shader rejection must never silently return an identity effect and
    // pretend the lens is active; retain a shaped, readable shared-backdrop fallback.
    if (shader == null) {
        val fallbackShape = cornerRadiusDp?.let { RoundedCornerShape(it.coerceAtLeast(0f).dp) } ?: CircleShape
        GlassPillBackground(
            state = state,
            blurRadius = { blurPx },
            tint = Color(chrome).copy(alpha = .52f),
            foundationColor = Color(chrome),
            shape = fallbackShape,
            accentWash = accentWash,
            modifier = modifier.fillMaxSize(),
        )
        return
    }
    val cornerKey = cornerRadiusDp ?: -1f

    Box(
        modifier = modifier
            .bleed { margin },
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { position = it.positionInWindow() }
                .graphicsLayer {
                    clip = true
                    // read here, so the pill's slide and lift only rebuild the effect while they move and never recompose
                    val lit = if (glass.drawsPill) pill?.invoke(Size(size.width - margin * 2f, size.height - margin * 2f)) else null
                    if (cache.effect == null || cache.glass !== glass || cache.width != size.width || cache.height != size.height ||
                        cache.margin != margin || cache.low != low || cache.chrome != chrome || cache.accent != accent ||
                        cache.pillRect != lit?.rect || cache.pillShown != (lit?.shown ?: 0f) || cache.pillLift != (lit?.lift ?: 0f) ||
                        cache.kind != surface.kind || cache.density != density.density || cache.blur != blurPx || cache.cornerDp != cornerKey
                    ) {
                        cache.effect = nativeGlassEffect(
                            glass, shader, size, margin.toFloat(), density.density, low,
                            chrome, accent, surface.kind, blurPx, lit, cornerRadiusDp,
                        ).asComposeRenderEffect()
                        cache.pillRect = lit?.rect
                        cache.pillShown = lit?.shown ?: 0f
                        cache.pillLift = lit?.lift ?: 0f
                        cache.glass = glass
                        cache.width = size.width
                        cache.height = size.height
                        cache.margin = margin
                        cache.low = low
                        cache.chrome = chrome
                        cache.accent = accent
                        cache.kind = surface.kind
                        cache.density = density.density
                        cache.blur = blurPx
                        cache.cornerDp = cornerKey
                    }
                    renderEffect = cache.effect
                },
        ) {
            // reading generation makes discard/resume redraw instead of leaving a transparent bar
            state.drawGeneration
            val node = state.renderNode
            if (node == null || !glassNodeHasContent(node)) {
                drawRect(Color(chrome).copy(alpha = 0.78f))
                return@Canvas
            }
            translate(left = -(position.x - state.rootPosition.x), top = -(position.y - state.rootPosition.y)) {
                drawIntoCanvas { it.nativeCanvas.drawGlassNode(node) }
            }
            // a coloured page's wash goes in under the shader, so the glass bends it like everything else
            val wash = accentWash?.invoke()
            if (wash != null && wash.alpha > 0f) {
                val strength = if (glass.moduleId == "hiqore-native-glass" || QoreGlassPolicy.isRecoveredVitro(glass)) .22f else .6f
                drawRect(wash.copy(alpha = wash.alpha * strength))
            }
        }
    }
}

// mochy's uniforms first, then the module's own; a name the shader doesn't declare is skipped, so a shader only takes what it uses
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal fun nativeGlassEffect(
    glass: ActiveGlass,
    surfaceShader: Any?,
    size: Size,
    margin: Float,
    density: Float,
    low: Boolean,
    chrome: Int,
    accent: Int,
    kind: Float,
    blur: Float,
    pill: ChromePill?,
    cornerRadiusDp: Float?,
): android.graphics.RenderEffect {
    val shader = requireNotNull(surfaceShader) { "Optical effect requires a valid shader" }
    fun set(block: () -> Unit) = runCatching(block)
    val maxCorner = (minOf(size.width, size.height) / 2f - margin).coerceAtLeast(1f)
    val radiusPx = if (cornerRadiusDp != null && cornerRadiusDp >= 0f) {
        (cornerRadiusDp * density).coerceIn(0f, maxCorner)
    } else {
        (size.height / 2f - margin).coerceAtLeast(1f)
    }
    set { shader.setAgslUniform("size", size.width, size.height) }
    set { shader.setAgslUniform("margin", margin) }
    set { shader.setAgslUniform("radius", radiusPx) }
    set { shader.setAgslUniform("density", density) }
    set { shader.setAgslUniform("quality", if (low) 0f else 1f) }
    set { shader.setAgslColorUniform("chrome", chrome) }
    set { shader.setAgslColorUniform("accent", accent) }
    set { shader.setAgslUniform("kind", kind) }
    // the lit tab's pill in the picture's pixels, all zero on a bar without one so another bar's pill never shows through the shared shader
    val rect = pill?.rect?.translate(margin, margin)
    set { shader.setAgslUniform("pill", rect?.left ?: 0f, rect?.top ?: 0f, rect?.right ?: 0f, rect?.bottom ?: 0f) }
    set { shader.setAgslUniform("pillShown", pill?.shown ?: 0f) }
    set { shader.setAgslUniform("pillLift", pill?.lift ?: 0f) }
    glass.uniforms.forEach { (name, value) -> set { shader.setAgslUniform(name, value) } }
    val lens = agslRenderEffect(shader, "content")
    // the blur goes first, then the shader works on the blurred picture
    val effect = if (blur > 0.5f) {
        android.graphics.RenderEffect.createChainEffect(
            lens,
            android.graphics.RenderEffect.createBlurEffect(blur, blur, android.graphics.Shader.TileMode.DECAL),
        )
    } else lens
    return effect
}


/**
 * A real optical card over the shared ambient display list. This is NOT a screen
 * capture: a small, cached regional RenderNode samples the already-recorded
 * background. No offscreen full-screen copies, polling or recurring animation.
 * Only the card material is refracted; foreground drawContent remains untouched.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
internal fun Modifier.qoreSharedBackdropSurface(
    state: GlassState,
    config: QoreOpticalConfig,
    cornerRadiusDp: Float,
    foundation: Color,
    accent: Color,
): Modifier {
    val density = LocalDensity.current.density
    val low = LocalBlurQuality.current == BlurQuality.LOW
    val chrome = foundation.toArgb()
    val accentArgb = accent.toArgb()
    val blur = config.blurDp.coerceIn(0f, 3f) * density * (if (low) .7f else 1f)
    val material = remember(config) {
        ActiveGlass(
            moduleId = "hiqore-shared-card-lens",
            shader = null, blurDp = config.blurDp, marginDp = config.marginDp,
            uniforms = config.copy(dispersion = 0f, pillGlass = 0f).toUniformMap(),
            shaderSource = QoreBackdropGlassSource, outline = false,
        )
    }
    val shader = remember { runCatching { createAgslShader(QoreBackdropGlassSource) }
        .onFailure { Timber.w(it, "Shared card lens unavailable") }.getOrNull() }
    var position by remember { mutableStateOf(Offset.Zero) }
    return onGloballyPositioned { position = it.positionInWindow() }.drawWithCache {
        val w = ceil(size.width).toInt()
        val h = ceil(size.height).toInt()
        val margin = ceil(config.marginDp * density + blur * 2f + 2f).toInt()
        val node = if (shader != null && QoreGlassPolicy.cardLensRegionAllowed(w, h, margin, density)) {
            runCatching {
                android.graphics.RenderNode("QoreCardLens").apply {
                    setPosition(-margin, -margin, w + margin, h + margin)
                    setClipToBounds(true)
                    setRenderEffect(nativeGlassEffect(
                        material, shader, Size((w + margin * 2).toFloat(), (h + margin * 2).toFloat()),
                        margin.toFloat(), density, low, chrome, accentArgb,
                        ChromeSurface.Panel.kind, blur, null, cornerRadiusDp,
                    ))
                }
            }.onFailure { Timber.w(it, "Shared card lens effect unavailable") }.getOrNull()
        } else null
        var lastSource: Any? = null
        var lastOffset: Offset? = null
        onDrawBehind {
            val source = state.renderNode
            if (node == null || source == null || !state.hasBackdropContent ||
                !glassNodeHasContent(source) || !drawContext.canvas.nativeCanvas.isHardwareAccelerated
            ) {
                // Retain a legible translucent fallback, never claim it refracts.
                drawRect(foundation.copy(alpha = config.tintAlpha.coerceIn(.42f, .85f)))
                return@onDrawBehind
            }
            val relative = position - state.rootPosition
            // The shared node is live; re-record only when geometry or source
            // identity changes, not for every draw of a static settled card.
            if (lastSource !== source || lastOffset != relative || !node.hasDisplayList()) {
                val canvas = node.beginRecording()
                try {
                    canvas.drawColor(chrome)
                    canvas.translate(margin - relative.x, margin - relative.y)
                    canvas.drawGlassNode(source)
                } finally {
                    node.endRecording()
                }
                lastSource = source
                lastOffset = relative
            }
            drawIntoCanvas { it.nativeCanvas.drawRenderNode(node) }
        }
    }
}
