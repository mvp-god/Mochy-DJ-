// LaunchIntro.kt

package com.mochyy.mochymusic.ui.launch

import android.content.Context
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.PathParser
import com.mochyy.mochymusic.utils.AppIcon
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

// a cold start in order, the system splash shows the filled mark and the overlay draws the same thing in the same spot, the mark holds still while the player service, theme and home come up, then flies into home's logo, and only then does the heavy work get the main thread

/** process-wide: heavy startup work waits here until the launch intro has landed */
object LaunchGate {
    private val introDone = MutableStateFlow(false)
    private val splashGone = MutableStateFlow(false)

    /** a launch that plays the intro shows Home's skeleton first, even when its data is in already */
    @Volatile
    internal var holdHome = false

    /** a fresh launch from the launcher: the intro will play */
    fun begin() {
        holdHome = true
        splashGone.value = false
        introDone.value = false
    }

    /** no intro this time (a deep link, a recreated activity): nothing waits */
    fun skip() {
        holdHome = false
        introDone.value = true
    }

    /** the system splash has stepped aside; the app's own mark is the one on screen now */
    fun onSplashGone() {
        splashGone.value = true
    }

    internal fun finish() {
        introDone.value = true
    }

    internal suspend fun awaitSplashGone(timeoutMillis: Long) {
        withTimeoutOrNull(timeoutMillis) { splashGone.first { it } }
    }

    // suspends until the intro has landed but nevr longer than the timeout, a process started for the player service alone has no intro and shouldn't wait for one
    suspend fun awaitIntro(timeoutMillis: Long = 8_000L) {
        withTimeoutOrNull(timeoutMillis) { introDone.first { it } }
    }
}

// the flight, still then a gentle start then a long settle into the logo, scale leads the move a little so the big mark has shrunk before it crosses the screen
private const val FlightMillis = 390
private const val AssemblyMillis = 480
private val MoveEasing = CubicBezierEasing(0.55f, 0f, 0.1f, 1f)
private val ScaleEasing = CubicBezierEasing(0.45f, 0f, 0.1f, 1f)

// the skeleton: each piece rises a little after the one above it
private const val RiseDelayMillis = 0
private const val RiseMillis = 300
private const val RiseStaggerMillis = 30
private const val RiseOrders = 4
private const val RiseTotalMillis = RiseMillis + (RiseOrders - 1) * RiseStaggerMillis
private val RiseEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
private val RiseDistance = 56.dp

// the essentials get this long then the intro plays regardless, generous because home's first real composition is the heaviest frame of the launch and must land while the mark stands still, a debug build can take a couple of seconds
private const val EssentialsTimeoutMillis = 2_500L

// the splash steps aside once the first frame is up; a launch with no splash at all moves on after this
private const val SplashTimeoutMillis = 1_500L

// the anime icon bouncing out into the mark, ripple and all
private const val PreludeMillis = 340

// an adaptive icon on the splash: its 108dp layers drawn at 240dp, shown through a 160dp circle
private const val SplashViewport = 2048f
private const val IconLayerSize = 240f / 288f * SplashViewport
private const val IconCircleRadius = 80f / 288f * SplashViewport

// Match the padded 2048-unit system vector; Home uses the unpadded 1536-unit artwork.
private val SplashIconSize = 288.dp
private val MarkOffset = Offset(256f, 256f)
private const val MarkViewportWidth = 1536f
private const val MarkViewportHeight = 1536f
private val Pivot = Offset(SplashViewport / 2f, SplashViewport / 2f)
private val LayerBounds = RectF(0f, 0f, SplashViewport, SplashViewport)

@Stable
class LaunchIntroState internal constructor(
    val plays: Boolean,
    // the anime icon the splash showed (android 13+); null starts from the filled mark as always
    internal val icon: AppIcon? = null,
) {
    internal val prelude = Animatable(if (plays && icon != null) 0f else 1f)
    internal val assembly = Animatable(if (plays && icon == null) 0f else 1f)
    internal val flight = Animatable(if (plays) 0f else 1f)
    internal val rise = Animatable(if (plays) 0f else 1f)

    /** Home's logo in root coordinates: where the mark lands */
    internal var markBounds by mutableStateOf<Rect?>(null)

    /** the real Home (not its shell) has composed once */
    internal var homeComposed by mutableStateOf(false)

    /** the mark has reached the logo; the real logo shows from this frame on */
    internal var landed by mutableStateOf(!plays)

    /** everything has settled; the overlay and every launch modifier step out of the way */
    var done by mutableStateOf(!plays)
        internal set

    internal fun riseAt(order: Int): Float {
        val millis = rise.value * RiseTotalMillis - order * RiseStaggerMillis
        return RiseEasing.transform((millis / RiseMillis).coerceIn(0f, 1f))
    }
}

val LocalLaunchIntro = staticCompositionLocalOf<LaunchIntroState?> { null }

@Composable
fun rememberLaunchIntroState(plays: Boolean): LaunchIntroState = remember { LaunchIntroState(plays) }

// home's logo is the spot the launch mark lands on, it reports where it is and stays hidden until the flying mark gets there and then takes over in the same frame
@Composable
fun Modifier.launchMarkTarget(): Modifier {
    val state = LocalLaunchIntro.current ?: return this
    if (state.done) return this
    return this
        .onGloballyPositioned { state.markBounds = it.boundsInRoot() }
        .graphicsLayer { alpha = if (state.landed) 1f else 0f }
}

// a piece of the skeleton that rises into place during the intro, order staggers it after the pieces above, read in the draw phase only so the rise never recomposes anything
@Composable
fun Modifier.launchRise(order: Int, distance: Dp = RiseDistance): Modifier {
    val state = LocalLaunchIntro.current ?: return this
    if (state.done) return this
    return graphicsLayer {
        val e = state.riseAt(order)
        alpha = e
        translationY = (1f - e) * distance.toPx()
        // faded per draw rather than through a buffer: some of these pieces are screen-sized
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }
}

/** the real Home calls this once it has composed; the mark doesn't take off before then */
@Composable
fun ReportLaunchHomeComposed() {
    val state = LocalLaunchIntro.current ?: return
    if (state.done || state.homeComposed) return
    LaunchedEffect(state) { state.homeComposed = true }
}

// home holds its skeleton while this is true, the first home after a launch starts from bones so its content always arrives with its reveal instead of popping in under the intro
@Composable
fun rememberLaunchHold(): Boolean {
    var held by remember { mutableStateOf(LaunchGate.holdHome) }
    if (held) {
        LaunchedEffect(Unit) {
            // the intro always ends (its waits all time out), so this is only a backstop
            LaunchGate.awaitIntro(timeoutMillis = 15_000L)
            LaunchGate.holdHome = false
            held = false
        }
    }
    return held
}

/** where the mark is and how big, at one point of its flight */
private class MarkPlacement(val origin: Offset, val unit: Float)

/** this frame's placement, worked out in the layout pass and read by the layer and draw passes */
private class MarkFrame {
    var origin = Offset.Zero
    var unit = 1f
    var layerTopLeft = Offset.Zero
}

// sits on top of the whole app for the intro, the black of the splash and the mark flying from the splash's spot into home's logo, the mark waits for the essentials before it moves
@Composable
fun LaunchIntroOverlay(state: LaunchIntroState, essentialsReady: Boolean, hold: Boolean = false) {
    if (state.done) return
    val ready by rememberUpdatedState(essentialsReady)
    val currentHold by rememberUpdatedState(hold)
    val art = remember { LaunchMarkArt() }
    val frame = remember { MarkFrame() }
    val context = LocalContext.current
    // read once for the first frame: it has to match what the splash showed
    val iconArt = remember { state.icon?.let { LaunchIconArt(context, it) } }

    LaunchedEffect(state) {
        // while Who's Listening is on screen, hold the mark still instead of letting the essentials timeout fly underneath it
        if (currentHold) snapshotFlow { !currentHold }.first { it }
        val shownAt = SystemClock.uptimeMillis()
        // Assembly uses the existing readiness wait rather than inserting a separate loading screen.
        val inTime = coroutineScope {
            val assemblyJob = launch {
                LaunchGate.awaitSplashGone(SplashTimeoutMillis)
                if (state.assembly.value < 1f) {
                    state.assembly.animateTo(1f, tween(AssemblyMillis, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)))
                }
            }
            val essentials = withTimeoutOrNull(EssentialsTimeoutMillis) {
                snapshotFlow { ready && state.homeComposed && state.markBounds != null }.first { it }
            } != null
            if (essentials && state.assembly.value < 1f) {
                assemblyJob.cancel()
                assemblyJob.join()
                LaunchGate.awaitSplashGone(SplashTimeoutMillis)
                state.assembly.animateTo(1f, tween(120, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)))
            } else assemblyJob.join()
            essentials
        }
        Timber.tag("LaunchIntro").d(
            "take-off after %dms, essentials %s (player+theme=%b home=%b logo=%b)",
            SystemClock.uptimeMillis() - shownAt, if (inTime) "ready" else "timed out",
            ready, state.homeComposed, state.markBounds != null,
        )
        // whatever just came up draws its first (heavy) frame while the mark is still standing
        withFrameNanos { }
        withFrameNanos { }
        if (state.prelude.value < 1f) {
            state.prelude.animateTo(1f, tween(PreludeMillis, easing = LinearEasing))
        }
        val flightAt = SystemClock.uptimeMillis()
        var worstFrame = 0L
        coroutineScope {
            val watch = launch {
                var last = withFrameNanos { it }
                while (true) {
                    val now = withFrameNanos { it }
                    worstFrame = maxOf(worstFrame, (now - last) / 1_000_000L)
                    last = now
                }
            }
            launch { state.rise.animateTo(1f, tween(RiseTotalMillis, RiseDelayMillis, LinearEasing)) }
            state.flight.animateTo(1f, tween(FlightMillis, easing = LinearEasing))
            state.landed = true
            watch.cancel()
        }
        Timber.tag("LaunchIntro").d(
            "landed %dms after take-off, worst frame %dms", SystemClock.uptimeMillis() - flightAt, worstFrame,
        )
        LaunchGate.finish()
        state.done = true
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // the splash's black, fading off the skeleton; it also keeps taps off the skeleton
        Spacer(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                        }
                    }
                }
                .drawBehind {
                    val backdrop = 1f - smoothstep(0.18f, 0.7f, state.flight.value)
                    if (backdrop > 0f) drawRect(Color.Black.copy(alpha = backdrop))
                }
        )

        // the anime icon's ripple, running out from under the mark as it bounces in; drawn flat, never blurred
        if (iconArt != null) {
            Spacer(
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        val ripple = rippleAt(state.prelude.value) ?: return@drawBehind
                        drawCircle(
                            color = Color.White.copy(alpha = 0.32f * (1f - ripple)),
                            radius = IconCircleRadius * (0.9f + 1.3f * ripple) * frame.unit,
                            center = frame.origin + Pivot * frame.unit,
                            style = Stroke(width = (7f * (1f - ripple) + 1.5f) * frame.unit),
                        )
                    }
            )
        }

        // fixed-size layer scaled by graphicsLayer so skia reuses one fbo instead of allocating ~50 scratch render targets across the flight
        Spacer(
            modifier = Modifier
                .layout { measurable, constraints ->
                    val placement = placementAt(state, IntSize(constraints.maxWidth, constraints.maxHeight))
                    val baseUnit = SplashIconSize.toPx() / SplashViewport
                    val baseW = ceil(LayerBounds.width() * baseUnit).toInt().coerceAtLeast(1)
                    val baseH = ceil(LayerBounds.height() * baseUnit).toInt().coerceAtLeast(1)
                    frame.origin = placement.origin
                    frame.unit = placement.unit
                    frame.layerTopLeft = Offset(
                        placement.origin.x + LayerBounds.left * placement.unit,
                        placement.origin.y + LayerBounds.top * placement.unit,
                    )
                    val placeable = measurable.measure(Constraints.fixed(baseW, baseH))
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        placeable.place(0, 0)
                    }
                }
                .graphicsLayer {
                    val baseUnit = SplashIconSize.toPx() / SplashViewport
                    val ratio = frame.unit / baseUnit
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                    translationX = frame.layerTopLeft.x
                    translationY = frame.layerTopLeft.y
                    scaleX = ratio
                    scaleY = ratio
                    // The logo is vector-sharp; do not allocate an extra per-frame blur target.
                }
                .drawBehind {
                    val t = state.flight.value
                    if (state.landed) return@drawBehind
                    val baseUnit = SplashIconSize.toPx() / SplashViewport
                    val p = state.prelude.value
                    if (p < 1f && iconArt != null) {
                        val look = preludeLook(p)
                        drawIntoCanvas { canvas ->
                            val native = canvas.nativeCanvas
                            native.save()
                            native.translate(-LayerBounds.left * baseUnit, -LayerBounds.top * baseUnit)
                            native.scale(baseUnit, baseUnit)
                            iconArt.draw(native, look.iconAlpha, look.iconScale)
                            art.draw(native, look.markAlpha, 1f, look.markScale)
                            native.restore()
                        }
                        return@drawBehind
                    }
                    val fade = if (state.markBounds == null) 1f - smoothstep(0.55f, 1f, t) else 1f
                    val assembly = state.assembly.value
                    drawIntoCanvas { canvas ->
                        val native = canvas.nativeCanvas
                        native.save()
                        native.translate(-LayerBounds.left * baseUnit, -LayerBounds.top * baseUnit)
                        native.scale(baseUnit, baseUnit)
                        art.draw(native, fade, assembly)
                        native.restore()
                    }
                }
        )
    }
}

/** the mark's place at the flight's current point, for an overlay of [size] */
private fun Density.placementAt(state: LaunchIntroState, size: IntSize): MarkPlacement {
    val t = state.flight.value
    val splashSize = SplashIconSize.toPx()
    val startUnit = splashSize / SplashViewport
    val startOrigin = Offset(size.width / 2f - splashSize / 2f, size.height / 2f - splashSize / 2f)

    val target = state.markBounds
    val endUnit: Float
    val endOrigin: Offset
    if (target != null) {
        // the logo is an Icon: its art is fitted and centred in the logo's box
        endUnit = min(target.width / MarkViewportWidth, target.height / MarkViewportHeight)
        val artLeft = target.left + (target.width - MarkViewportWidth * endUnit) / 2f
        val artTop = target.top + (target.height - MarkViewportHeight * endUnit) / 2f
        endOrigin = Offset(artLeft, artTop) - MarkOffset * endUnit
    } else {
        // nowhere to land (Home never laid out): settle smaller where it is and fade
        endUnit = startUnit * 0.6f
        endOrigin = startOrigin + Pivot * (startUnit - endUnit)
    }

    val unit = startUnit * (endUnit / startUnit).pow(ScaleEasing.transform(t))
    val pivot = lerp(startOrigin + Pivot * startUnit, endOrigin + Pivot * endUnit, MoveEasing.transform(t))
    return MarkPlacement(origin = pivot - Pivot * unit, unit = unit)
}

/** Exact vector path data used by hiqore_mark.xml, cached once for the intro. */
private class LaunchMarkArt {
    private class Layer(val path: Path, val paint: Paint, val dx: Float, val dy: Float)

    private fun layer(color: Int, data: String, dx: Float, dy: Float) =
        Layer(PathParser.createPathFromPathData(data), Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.FILL
        }, dx, dy)

    private val layers = listOf(
        layer(0xFFE9BE50.toInt(), "M 1253 1043 C 1237 1025 1225 1012 1233 990 A 512 512 0 1 0 970 1238 C 1000 1226 1011 1233 1043 1251 A 557 557 0 1 1 1253 1043 Z", 0f, -150f),
        layer(0xFF337C48.toInt(), "M 1308 1107 C 1244 1115 1193 1083 1171 1036 C 1141 973 1172 926 1183 867 A 415 415 0 1 0 768 1183 C 858 1183 886 1146 946 1143 C 1031 1137 1100 1230 1191 1218 C 1118 1236 1050 1197 992 1188 C 935 1178 896 1226 768 1226 A 458 458 0 1 1 1223 865 C 1218 930 1178 981 1186 1033 C 1195 1083 1248 1116 1308 1107 Z", -145f, 58f),
        layer(0xFF6DBF3A.toInt(), "M 1312 1107 C 1248 1161 1171 1128 1116 1079 C 1055 1024 1046 963 1071 893 A 318 318 0 1 0 768 1086 C 846 1086 864 1057 922 1062 C 1028 1071 1100 1210 1253 1191 C 1130 1268 1067 1197 1004 1146 C 950 1103 921 1098 880 1108 C 832 1123 801 1130 768 1130 A 362 362 0 1 1 1113 879 C 1090 949 1108 1011 1153 1058 C 1207 1111 1251 1122 1312 1107 Z", 135f, -65f),
        layer(0xFFB7F322.toInt(), "M 1312 1107 C 1237 1155 1178 1131 1119 1088 C 1046 1035 953 950 978 858 A 222 222 0 1 0 768 990 C 818 990 843 970 891 978 C 1043 991 1099 1212 1253 1191 C 1138 1261 1071 1183 1000 1109 C 943 1049 907 1009 855 1022 C 823 1030 794 1034 768 1034 A 266 266 0 1 1 1023 848 C 999 916 1037 974 1092 1024 C 1163 1090 1235 1121 1312 1107 Z", -70f, 125f),
        layer(0xFFE9BE50.toInt(), "M 681 671 Q 681 646 705 646 Q 715 646 725 653 L 880 745 Q 895 754 895 768 Q 895 784 880 792 L 725 883 Q 681 908 681 866 Z", 0f, 95f),
    )
    private val glint = android.graphics.LinearGradient(
        0f, 0f, 360f, 180f,
        intArrayOf(0x00FFFFFF, 0x35FFFFFF, 0x00FFFFFF),
        floatArrayOf(0f, .5f, 1f), android.graphics.Shader.TileMode.CLAMP,
    )
    private val glintMatrix = android.graphics.Matrix()
    private val shinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = glint }

    fun draw(canvas: android.graphics.Canvas, alpha: Float, assembly: Float, scale: Float = 1f) {
        if (alpha <= 0.002f) return
        canvas.save()
        canvas.scale(scale, scale, Pivot.x, Pivot.y)
        // Match the system splash on frame one, then briefly separate and settle all five layers.
        canvas.translate(MarkOffset.x, MarkOffset.y)
        val split = sin(PI.toFloat() * assembly.coerceIn(0f, 1f))
        val shine = ((assembly - .40f) / .60f).coerceIn(0f, 1f)
        val shineActive = shine > 0f && shine < 1f
        if (shineActive) {
            glintMatrix.setTranslate(-600f + 2400f * shine, -100f)
            glint.setLocalMatrix(glintMatrix)
            shinePaint.alpha = (alpha * 255f).toInt()
        }
        for (layer in layers) {
            canvas.save()
            canvas.translate(layer.dx * split, layer.dy * split)
            layer.paint.alpha = (alpha * 255f).toInt()
            canvas.drawPath(layer.path, layer.paint)
            if (shineActive) canvas.drawPath(layer.path, shinePaint)
            canvas.restore()
        }
        canvas.restore()
    }
}

/** the launcher icon as the splash drew it: its background and art through a circle, in splash units */
private class LaunchIconArt(context: Context, icon: AppIcon) {
    private val fill = icon.background?.let { color -> Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = context.getColor(color) } }
    // drawn into a fixed box and scaled, so a vector renders sharp at whatever size the canvas asks
    private val art = ContextCompat.getDrawable(context, icon.foreground)?.mutate()?.apply { setBounds(0, 0, ArtBox, ArtBox) }
    private val circle = Path().apply { addCircle(Pivot.x, Pivot.y, IconCircleRadius, Path.Direction.CW) }

    fun draw(canvas: android.graphics.Canvas, alpha: Float, scale: Float) {
        if (alpha <= 0.002f) return
        canvas.saveLayerAlpha(LayerBounds, (alpha * 255f).toInt())
        canvas.scale(scale, scale, Pivot.x, Pivot.y)
        canvas.clipPath(circle)
        fill?.let { canvas.drawPath(circle, it) }
        art?.let {
            canvas.translate(Pivot.x - IconLayerSize / 2f, Pivot.y - IconLayerSize / 2f)
            canvas.scale(IconLayerSize / ArtBox, IconLayerSize / ArtBox)
            it.draw(canvas)
        }
        canvas.restore()
    }

    private companion object {
        const val ArtBox = 1024
    }
}

/** the icon and mark at one point of the prelude */
private class PreludeLook(val iconAlpha: Float, val iconScale: Float, val markAlpha: Float, val markScale: Float)

// mochy winds up a little and zooms out, then the mark pops in past its size and settles while the ripple runs out
private fun preludeLook(t: Float): PreludeLook {
    val out = (t / 0.5f).coerceIn(0f, 1f)
    val pop = ((t - 0.38f) / 0.62f).coerceIn(0f, 1f)
    return PreludeLook(
        iconAlpha = 1f - smoothstep(0.55f, 1f, out),
        iconScale = 1f - 0.7f * backIn(out),
        markAlpha = smoothstep(0f, 0.25f, pop),
        markScale = 0.35f + 0.65f * springOut(pop),
    )
}

/** how far the ripple has run, 0 to 1, or null while there's none */
private fun rippleAt(t: Float): Float? = ((t - 0.5f) / 0.5f).takeIf { it in 0f..1f }

// starts by pulling back a little before it goes, the wind-up of a zoom out
private fun backIn(x: Float): Float = x * x * (2.70158f * x - 1.70158f)

// a spring let go: past 1 by about a sixth, back under, then still, landing on exactly 1
private fun springOut(x: Float): Float = (1f - exp(-6f * x) * cos(10f * x)) / (1f - exp(-6f) * cos(10f))

private fun smoothstep(from: Float, to: Float, x: Float): Float {
    val t = ((x - from) / (to - from)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/** 0 at both ends, 1 in the middle, soft all the way */
private fun bell(x: Float): Float {
    if (x <= 0f || x >= 1f) return 0f
    val s = sin(PI.toFloat() * x)
    return s * s
}
