package com.mochyy.mochymusic.ui.screens.setup.hiqore

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mochyy.mochymusic.LocalAppContentObscured
import com.mochyy.mochymusic.R
import com.mochyy.mochymusic.ui.component.damageBoundary
import com.mochyy.mochymusic.ui.theme.LocalQoreAppearance
import com.mochyy.mochymusic.ui.theme.QoreMotionSpec
import com.mochyy.mochymusic.ui.theme.QoreMotionTier
import com.mochyy.mochymusic.ui.theme.QoreSignatureTokens
import com.mochyy.mochymusic.ui.theme.qoreGlassSurface
import com.mochyy.mochymusic.ui.theme.rememberQoreMotionBudget
import kotlin.math.PI
import kotlin.math.sin

/**
 * Política pura para decidir si las ondas animadas de bienvenida deben ejecutarse.
 * Corrección C02: detiene el ciclo de animación fuera de primer plano, bajo overlays o en modo estático.
 */
object QoreWelcomeWavePolicy {
    fun shouldAnimate(
        tier: QoreMotionTier,
        isObscured: Boolean,
        isHiding: Boolean,
        lifecycleAtLeastStarted: Boolean,
    ): Boolean = tier != QoreMotionTier.STATIC && !isObscured && !isHiding && lifecycleAtLeastStarted
}

/**
 * Pantalla de bienvenida Signature de HiQore Music 3.4.4.
 *
 * Correcciones aplicadas:
 * - C01: consume [rememberQoreMotionBudget] conectado a [LocalQoreThermalState].
 * - C02: sustituye el bucle manual por retardo fijo por [rememberInfiniteTransition] nativo de Compose,
 *   leído exclusivamente en fase de dibujo ([Canvas]) sin recomposición global por fotograma.
 * - C03: reemplaza por completo el contenido heredado de WelcomeStep sin código inalcanzable.
 */
@Composable
fun QoreSignatureWelcome(
    isHiding: Boolean,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val appearance = LocalQoreAppearance.current
    val budget = rememberQoreMotionBudget()
    val obscured = LocalAppContentObscured.current
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    val animateWaves = QoreWelcomeWavePolicy.shouldAnimate(
        tier = budget.tier,
        isObscured = obscured.value,
        isHiding = isHiding,
        lifecycleAtLeastStarted = lifecycleState.isAtLeast(Lifecycle.State.STARTED),
    )

    val enter = remember { Animatable(if (budget.tier == QoreMotionTier.STATIC) 1f else 0f) }
    LaunchedEffect(budget.enterDurationMs) {
        if (budget.enterDurationMs <= 0) {
            enter.snapTo(1f)
        } else {
            enter.animateTo(1f, tween(budget.enterDurationMs, easing = QoreMotionSpec.SignatureEasing))
        }
    }
    val leave by animateFloatAsState(
        targetValue = if (isHiding) 1f else 0f,
        animationSpec = tween(budget.exitDurationMs.coerceAtLeast(1), easing = QoreMotionSpec.CrispEasing),
        label = "qoreWelcomeLeave",
    )

    val emerald = QoreSignatureTokens.resolvedPrimaryAccent(appearance)
    val lime = QoreSignatureTokens.resolvedSecondaryAccent(appearance)
    val heroBrush = remember(appearance) { QoreSignatureTokens.signatureHeroBrush(appearance, pureBlack = false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(heroBrush)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClickLabel = stringResource(R.string.next),
                role = Role.Button,
                onClick = onNext,
            )
            .damageBoundary(),
    ) {
        QoreSignatureWavesCanvas(
            animate = animateWaves,
            cycleMs = budget.waveCycleMs.coerceAtLeast(1_800),
            emerald = emerald,
            lime = lime,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = (1f - leave) * 0.85f },
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 28.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier.graphicsLayer {
                    alpha = enter.value * (1f - leave)
                    translationY = (1f - enter.value) * 24f
                },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .qoreGlassSurface(RoundedCornerShape(16.dp), QoreSignatureTokens.Forest.copy(alpha = 0.72f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.hiqore_isotipo),
                            contentDescription = stringResource(R.string.hiqore_welcome_brand_cd),
                            tint = Color.Unspecified,
                            modifier = Modifier.size(34.dp),
                        )
                    }
                    Text(
                        text = stringResource(R.string.hiqore_welcome_badge),
                        color = lime,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.2.sp,
                    )
                }

                Spacer(Modifier.height(22.dp))
                Text(
                    text = stringResource(R.string.welcome_to),
                    color = QoreSignatureTokens.Pearl.copy(alpha = 0.74f),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = stringResource(R.string.app_name),
                    color = QoreSignatureTokens.Pearl,
                    fontSize = 46.sp,
                    lineHeight = 50.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.hiqore_welcome_subtitle),
                    color = QoreSignatureTokens.Pearl.copy(alpha = 0.78f),
                    fontSize = 15.sp,
                    lineHeight = 22.sp,
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer { alpha = enter.value * (1f - leave) },
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .qoreGlassSurface(RoundedCornerShape(22.dp), QoreSignatureTokens.Obsidian.copy(alpha = 0.78f))
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = stringResource(R.string.welcome_lets_listen),
                            color = QoreSignatureTokens.Pearl,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = stringResource(R.string.welcome_tap_anywhere),
                            color = emerald,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.hiqore_welcome_legal_credit),
                    color = QoreSignatureTokens.Pearl.copy(alpha = 0.56f),
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
            }
        }
    }
}

@Composable
private fun QoreSignatureWavesCanvas(
    animate: Boolean,
    cycleMs: Int,
    emerald: Color,
    lime: Color,
    modifier: Modifier = Modifier,
) {
    val phaseState = if (animate) {
        val transition = rememberInfiniteTransition(label = "qoreWelcomeWaves")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = cycleMs, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "qoreWavePhase",
        )
    } else {
        null
    }

    val wavePath = remember { Path() }
    val waveBrush = remember(emerald, lime) {
        Brush.horizontalGradient(listOf(emerald.copy(alpha = 0.65f), lime.copy(alpha = 0.72f), emerald.copy(alpha = 0.40f)))
    }

    Canvas(modifier = modifier) {
        val phase = phaseState?.value ?: 0.75f
        val width = size.width
        val height = size.height
        val centerY = height * 0.54f
        val step = (width / 48f).coerceAtLeast(12f)

        for (layer in 0 until 3) {
            wavePath.reset()
            val amp = (22f + layer * 14f)
            val freq = 0.0085f + layer * 0.002f
            val layerPhase = phase + layer * 1.15f
            var x = 0f
            while (x <= width + step) {
                val y = centerY + sin(x * freq + layerPhase) * amp + (layer - 1) * 26f
                if (x == 0f) wavePath.moveTo(x, y) else wavePath.lineTo(x, y)
                x += step
            }
            drawPath(
                path = wavePath,
                brush = waveBrush,
                alpha = 0.45f - layer * 0.11f,
                style = Stroke(width = (3.2f - layer * 0.6f).dp.toPx(), cap = StrokeCap.Round),
            )
        }

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(emerald.copy(alpha = 0.22f), Color.Transparent),
                center = Offset(width * 0.78f, height * 0.26f),
                radius = width * 0.55f,
            ),
            radius = width * 0.55f,
            center = Offset(width * 0.78f, height * 0.26f),
        )
    }
}
