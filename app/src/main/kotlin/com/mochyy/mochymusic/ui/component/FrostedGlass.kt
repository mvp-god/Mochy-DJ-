// FrostedGlass.kt

package com.mochyy.mochymusic.ui.component

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.unit.dp
import com.mochyy.mochymusic.constants.BlurQuality
import com.mochyy.mochymusic.constants.ChromeGlassStyle
import com.mochyy.mochymusic.constants.ChromeGlassStyleKey
import com.mochyy.mochymusic.constants.DisableBlurKey
import com.mochyy.mochymusic.modules.skin.ActiveGlass
import com.mochyy.mochymusic.modules.skin.ActiveSkin
import com.mochyy.mochymusic.ui.theme.LocalQoreAppearance
import com.mochyy.mochymusic.ui.theme.LocalQoreArtworkSeed
import com.mochyy.mochymusic.ui.theme.qoreGlassArtworkSeed
import com.mochyy.mochymusic.ui.theme.LookShapes
import com.mochyy.mochymusic.ui.theme.LookTheme
import com.mochyy.mochymusic.ui.theme.QoreGlassArea
import com.mochyy.mochymusic.ui.theme.QoreGlassPolicy
import com.mochyy.mochymusic.ui.theme.QoreMotionPolicy
import com.mochyy.mochymusic.ui.theme.colors
import com.mochyy.mochymusic.ui.theme.qoreAreaGlassEnabled
import com.mochyy.mochymusic.ui.theme.qoreGlassEnabled
import com.mochyy.mochymusic.ui.theme.qoreGlassSurface
import com.mochyy.mochymusic.ui.theme.qoreMotionActive
import com.mochyy.mochymusic.ui.theme.rememberActiveModuleGlassForArea
import com.mochyy.mochymusic.utils.rememberEnumPreference
import com.mochyy.mochymusic.utils.rememberPreference

/** How much of the chrome colour covers the blurred app on classic frost. */
private const val FrostTintAlpha = 0.78f

/** The hairline is 2 real pixels on every screen, not 2dp: any thicker and it reads as a border. */
private const val ChromeOutlineWidthPx = 2f
private val ChromeOutlineColor = Color.White.copy(alpha = 0.05f)
private val ChromeOutlineStroke = Stroke(ChromeOutlineWidthPx)

/** Lifts the chrome off a light page without looking like a dark halo on a black one. */
val ChromeShadow = Shadow(radius = 6.3.dp, color = Color.Black.copy(alpha = 0.12f), spread = 2.dp)

/** The lit tab's pill in the nav bar, and the round press behind the mini player's buttons. */
val ChromeHighlightColor: Color get() = if (LookTheme.pureOutline || LookTheme.noGrey) Color.Transparent else Color.White.copy(alpha = 0.1f)

private const val FrostGrainAlpha = 0.035f
private const val FrostGrainTileSize = 64

/** A small tile of grain, half lighter and half darker pixels, repeated over the glass. Made once. */
private val FrostGrainBrush: ShaderBrush by lazy {
    val random = java.util.Random(0x6A55)
    val pixels = IntArray(FrostGrainTileSize * FrostGrainTileSize) {
        val alpha = random.nextInt(256) shl 24
        if (random.nextBoolean()) alpha or 0xFFFFFF else alpha
    }
    val tile = android.graphics.Bitmap.createBitmap(
        pixels, FrostGrainTileSize, FrostGrainTileSize, android.graphics.Bitmap.Config.ARGB_8888,
    )
    ShaderBrush(ImageShader(tile.asImageBitmap(), TileMode.Repeated, TileMode.Repeated))
}

@Composable
fun FrostedChromeGlass(
    state: GlassState,
    pureBlack: Boolean,
    accentWash: (() -> Color)?,
    modifier: Modifier = Modifier,
    surface: ChromeSurface = ChromeSurface.NavBar,
    pill: ((Size) -> ChromePill?)? = null,
    fallbackBlur: Boolean = true,
    obscured: (() -> Boolean)? = null,
) {
    if (LookTheme.noBlur) {
        Box(modifier = modifier.fillMaxSize().background(LookTheme.cardFill(Color.Black)))
        return
    }
    val appearance = LocalQoreAppearance.current
    val custom = qoreAreaGlassEnabled(QoreGlassArea.Bars)
    val seed = if (appearance.mode == "dynamic") {
        if (surface == ChromeSurface.Panel) LocalQoreArtworkSeed.current else qoreGlassArtworkSeed(QoreGlassArea.Bars)
    } else Color.Unspecified
    val tones = remember(appearance.mode, seed) { appearance.colors(seed) }
    val black = pureBlack || (custom && appearance.mode == "amoled")
    val moduleGlass = rememberChromeModuleGlass(pureBlack = black)
    if (moduleGlass != null) {
        val nativeTint = if ((moduleGlass.moduleId == NativeQoreGlassId || QoreGlassPolicy.isRecoveredVitro(moduleGlass)) && appearance.mode != "original") {
            lerp(tones.surface, GlassChromeColor, 0.55f)
        } else null
        if (moduleGlass.isNative && (moduleGlass.shader != null || moduleGlass.shaderSource != null) &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        ) {
            if (state.hasBackdropContent) {
                ModuleChromeGlass(
                    state = state,
                    glass = moduleGlass,
                    pureBlack = black,
                    accentWash = accentWash,
                    surface = surface,
                    modifier = modifier,
                    pill = pill,
                    chromeColor = nativeTint,
                )
                return
            }
        } else {
            val transpiled = moduleGlass.shader as? TranspiledAgsl
            var showStaticFallback = true
            if (!moduleGlass.isNative && transpiled != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                var glFailed by remember(moduleGlass) { mutableStateOf(false) }
                if (!glFailed) {
                    showStaticFallback = false
                    FallbackModuleChromeGlass(
                        state = state,
                        glass = moduleGlass,
                        transpiled = transpiled,
                        pureBlack = black,
                        accentWash = accentWash,
                        surface = surface,
                        onFailed = { glFailed = true },
                        modifier = modifier,
                        pill = pill,
                        obscuredOverride = obscured,
                    )
                    return
                }
            }
            if (showStaticFallback) {
                moduleGlass.fallback?.let { staticFallback ->
                    StaticFallbackChromeGlass(staticFallback, black, accentWash, modifier)
                    return
                }
            }
        }
    }
    val tokens = remember(appearance.mode, appearance.profile, appearance.glassOpacity, appearance.glassEdge, appearance.glassBlur) {
        QoreGlassPolicy.tokens(appearance)
    }
    val color = if (black && custom) Color(com.mochyy.mochymusic.ui.theme.QoreAmoledTones.Container)
        else if (black) Color.Black else GlassChromeColor
    val animate = custom && !black && qoreMotionActive()
    val colorDuration = QoreMotionPolicy.colorMillis(appearance)
    val specularTint by animateColorAsState(
        if (black) Color.Black else tones.glow,
        if (animate) tween(colorDuration, easing = FastOutSlowInEasing) else snap(),
        label = "qoreChromeTint",
    )
    val specularAccent by animateColorAsState(
        if (black) Color.Transparent else tones.accent,
        if (animate) tween(colorDuration, easing = FastOutSlowInEasing) else snap(),
        label = "qoreChromeAccent",
    )
    val grain = LocalBlurQuality.current == BlurQuality.HIGH && (!custom || tokens.grain)
    val nativeGlass = !custom || tokens.nativeBlur
    val (legacyDisableBlur) = rememberPreference(DisableBlurKey, defaultValue = false)
    val refraction = QoreGlassPolicy.refraction(
        appearance,
        custom && !black && !legacyDisableBlur && state.hasBackdropContent &&
            LocalBlurQuality.current == BlurQuality.HIGH,
        Build.VERSION.SDK_INT,
    )
    val recoveringBlurPx = with(androidx.compose.ui.platform.LocalDensity.current) { 3.dp.toPx() }
    val recoveringOptics = custom && !black && !legacyDisableBlur &&
        QoreGlassPolicy.nativeOpticalActive(appearance, nativeGlass = true, api = Build.VERSION.SDK_INT)
    Box(
        modifier = modifier
            .then(if (!custom || moduleGlass?.outline == true || (tokens.edgeAlpha == 0f && tokens.accentEdge == 0f)) Modifier else Modifier.drawWithCache {
                val strength = appearance.intensity
                val inset = 1.dp.toPx()
                val sheen = Brush.verticalGradient(
                    0f to Color.White.copy(alpha = tokens.edgeAlpha * if (black) .20f else .30f),
                    .22f to specularTint.copy(alpha = tokens.glowMix * strength * .30f),
                    .75f to Color.Transparent,
                    1f to Color.White.copy(alpha = tokens.edgeAlpha * .06f),
                    endY = size.height.coerceAtLeast(1f),
                )
                val outline = Brush.linearGradient(
                    listOf(
                        Color.White.copy(alpha = tokens.edgeAlpha),
                        specularAccent.copy(alpha = tokens.accentEdge * strength),
                        Color.White.copy(alpha = tokens.edgeAlpha * .22f),
                    ),
                    start = Offset.Zero,
                    end = Offset(size.width.coerceAtLeast(1f), size.height.coerceAtLeast(1f)),
                )
                val inside = Size(
                    (size.width - inset * 2f).coerceAtLeast(0f),
                    (size.height - inset * 2f).coerceAtLeast(0f),
                )
                val configuredCorner = when (surface) {
                    ChromeSurface.NavBar -> if (appearance.glassNavRounded) 20.dp.toPx() else size.height / 2f
                    ChromeSurface.MiniPlayer -> if (appearance.glassMiniRounded) 20.dp.toPx() else size.height / 2f
                    else -> size.height / 2f
                }
                val corner = CornerRadius(if (LookShapes.square) 0f else
                    (minOf(configuredCorner, size.height / 2f, size.width / 2f) - inset).coerceAtLeast(0f))
                val stroke = Stroke(inset)
                onDrawWithContent {
                    drawContent()
                    if (!black) drawRect(sheen)
                    if (inside.width > 0f && inside.height > 0f) {
                        drawRoundRect(outline, Offset(inset, inset), inside, corner, style = stroke)
                    }
                }
            })
            .drawWithContent {
                drawContent()
                if (grain && nativeGlass) drawRect(brush = FrostGrainBrush, alpha = FrostGrainAlpha)
            }
    ) {
        if (!nativeGlass) {
            val foundation = if (black) color else lerp(tones.surface, Color.Black, appearance.shade * .25f)
            Box(Modifier.fillMaxSize().background(foundation))
        } else {
            GlassPillBackground(
                state = state,
                blurRadius = { if (recoveringOptics) recoveringBlurPx else GlassChromeBlurRadius },
                tint = color.copy(alpha = if (custom) QoreGlassPolicy.recoveryChromeTint(appearance, recoveringOptics) else FrostTintAlpha),
                foundationColor = color,
                accentWash = accentWash,
                tileMode = android.graphics.Shader.TileMode.CLAMP,
                bleed = true,
                fallbackBlur = fallbackBlur,
                obscured = obscured,
                modifier = Modifier.fillMaxSize().qoreOpticalLens(refraction),
            )
        }
    }
}

private const val NativeQoreGlassId = "hiqore-native-glass"

/**
 * Resolves the active glass definition for floating chrome:
 * 1) An installed Look module's glass when BottomBar is set to MODULE, or
 * 2) HiQore's native Liquid Glass optical AGSL glass on Android 13+.
 */
@Composable
internal fun rememberChromeModuleGlass(pureBlack: Boolean = false): ActiveGlass? {
    val (style) = rememberEnumPreference(ChromeGlassStyleKey, defaultValue = ChromeGlassStyle.FROSTED)
    val (blurOff) = rememberPreference(DisableBlurKey, defaultValue = false)
    if (blurOff || LookTheme.noBlur) return null
    val appearance = LocalQoreAppearance.current
    val installed = ActiveSkin.glass
    if (style == ChromeGlassStyle.MODULE && installed != null) {
        val liveSupported = when {
            installed.isNative -> installed.shader != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
            else -> installed.shader is TranspiledAgsl && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        }
        if (liveSupported || installed.fallback != null) {
            return remember(installed, appearance, pureBlack) {
                if (pureBlack) installed else QoreGlassPolicy.recoveredVitro(
                    installed, appearance, QoreGlassPolicy.isOriginalVitro(installed), Build.VERSION.SDK_INT)
            }
        }
    }
    val nativeActive = !pureBlack && qoreAreaGlassEnabled(QoreGlassArea.Bars) &&
        QoreGlassPolicy.nativeOpticalActive(appearance, nativeGlass = true, api = Build.VERSION.SDK_INT)
    if (!nativeActive) return null
    val low = LocalBlurQuality.current == BlurQuality.LOW
    return remember(appearance, low) {
        val cfg = QoreGlassPolicy.opticalConfig(appearance, QoreGlassArea.Bars, low)
        ActiveGlass(
            moduleId = NativeQoreGlassId,
            shader = null,
            blurDp = cfg.blurDp,
            marginDp = cfg.marginDp,
            uniforms = cfg.toUniformMap(),
            outline = false,
            shadow = true,
            drawsPill = true,
            isNative = true,
            fallback = null,
            shaderSource = QoreBackdropGlassSource,
            wholeApp = true,
        )
    }
}

/**
 * Shared live backdrop optical glass background for non-bar surfaces across the app:
 * bottom sheets (`PopupSheet`, `MenuSheetSurface`), expanded player transport & controls,
 * Lyra panels & floating button, top bars, and the live settings preview.
 * Renders strictly as a background layer so foreground text and icons are never distorted.
 */
@Composable
internal fun QoreBackdropGlassBox(
    state: GlassState?,
    area: QoreGlassArea,
    cornerRadiusDp: Float,
    fallbackColor: Color,
    modifier: Modifier = Modifier,
    pureBlack: Boolean = false,
    respectGlobal: Boolean = true,
    accentWash: (() -> Color)? = null,
    obscured: (() -> Boolean)? = null,
) {
    val shape = remember(cornerRadiusDp) { RoundedCornerShape(cornerRadiusDp.coerceAtLeast(0f).dp) }
    if (LookTheme.noBlur || !qoreAreaGlassEnabled(area, respectGlobal)) {
        Box(modifier = modifier.fillMaxSize().background(LookTheme.cardFill(fallbackColor)))
        return
    }
    val appearance = LocalQoreAppearance.current
    val (blurOff) = rememberPreference(DisableBlurKey, defaultValue = false)
    val black = pureBlack || appearance.mode == "amoled"
    val low = LocalBlurQuality.current == BlurQuality.LOW
    val installedModule = rememberActiveModuleGlassForArea(area)
    if (!black && !blurOff && !appearance.economy && state != null) {
        if (installedModule != null) {
            val adapted = remember(installedModule, area, low) {
                QoreGlassPolicy.adaptedModuleGlass(installedModule, area, low)
            }
            if (adapted.isNative && (adapted.shader != null || adapted.shaderSource != null) &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && state.hasBackdropContent
            ) {
                ModuleChromeGlass(
                    state = state,
                    glass = adapted,
                    pureBlack = false,
                    accentWash = accentWash,
                    surface = ChromeSurface.Panel,
                    modifier = modifier,
                    cornerRadiusDp = cornerRadiusDp,
                )
                return
            }
            val transpiled = adapted.shader as? TranspiledAgsl
            if (!adapted.isNative && transpiled != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                var glFailed by remember(adapted) { mutableStateOf(false) }
                if (!glFailed && state.hasBackdropContent) {
                    FallbackModuleChromeGlass(
                        state = state,
                        glass = adapted,
                        transpiled = transpiled,
                        pureBlack = false,
                        accentWash = accentWash,
                        surface = ChromeSurface.Panel,
                        onFailed = { glFailed = true },
                        modifier = modifier,
                        obscuredOverride = obscured,
                        cornerRadiusDp = cornerRadiusDp,
                    )
                    return
                }
            }
        } else if (appearance.glassBlur) {
            val seed = if (appearance.mode == "dynamic") qoreGlassArtworkSeed(area) else Color.Unspecified
            val tones = remember(appearance.mode, seed) { appearance.colors(seed) }
            val foundation = remember(tones, appearance.shade) {
                lerp(tones.surface, GlassChromeColor, 0.55f)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                state.hasBackdropContent &&
                QoreGlassPolicy.nativeOpticalActive(appearance, nativeGlass = true, api = Build.VERSION.SDK_INT)
            ) {
                val nativeGlass = remember(appearance, area, low) {
                    val cfg = QoreGlassPolicy.opticalConfig(appearance, area, low)
                    ActiveGlass(
                        moduleId = NativeQoreGlassId,
                        shader = null,
                        blurDp = cfg.blurDp,
                        marginDp = cfg.marginDp,
                        uniforms = cfg.toUniformMap(),
                        outline = false,
                        shadow = true,
                        drawsPill = false,
                        isNative = true,
                        fallback = null,
                        shaderSource = QoreBackdropGlassSource,
                        wholeApp = true,
                    )
                }
                ModuleChromeGlass(
                    state = state,
                    glass = nativeGlass,
                    pureBlack = false,
                    accentWash = accentWash,
                    surface = ChromeSurface.Panel,
                    modifier = modifier,
                    cornerRadiusDp = cornerRadiusDp,
                    chromeColor = foundation,
                )
                return
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && state.hasBackdropContent) {
                val cfg = remember(appearance, area, low) { QoreGlassPolicy.opticalConfig(appearance, area, low) }
                GlassPillBackground(
                    state = state,
                    blurRadius = { GlassChromeBlurRadius },
                    tint = foundation.copy(alpha = cfg.tintAlpha),
                    foundationColor = foundation,
                    accentWash = accentWash,
                    tileMode = android.graphics.Shader.TileMode.CLAMP,
                    bleed = false,
                    fallbackBlur = true,
                    obscured = obscured,
                    modifier = modifier.fillMaxSize(),
                )
                return
            }
        }
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .qoreGlassSurface(
                shape = shape,
                fallback = fallbackColor,
                respectGlobal = respectGlobal,
                area = area,
                cornerRadiusDp = cornerRadiusDp,
            ),
    )
}

/** the surfaces that share the optical glass engine; [kind] is the number the glass shader receives */
enum class ChromeSurface(val kind: Float) { NavBar(0f), MiniPlayer(1f), WideBar(2f), Panel(3f) }

fun DrawScope.drawChromeOutline(
    topLeft: Offset,
    size: Size,
    cornerRadius: Float,
    alpha: Float = 1f,
) {
    val line = LookTheme.line?.takeIf { LookTheme.outline > 0.dp }
    val width = if (line != null) LookTheme.outline.toPx() else ChromeOutlineWidthPx
    val half = width / 2f
    drawRoundRect(
        color = line ?: ChromeOutlineColor,
        topLeft = Offset(topLeft.x + half, topLeft.y + half),
        size = Size(size.width - width, size.height - width),
        cornerRadius = CornerRadius(if (LookShapes.square) 0f else (cornerRadius - half).coerceAtLeast(0f)),
        style = if (line != null) Stroke(width) else ChromeOutlineStroke,
        alpha = alpha,
    )
}
