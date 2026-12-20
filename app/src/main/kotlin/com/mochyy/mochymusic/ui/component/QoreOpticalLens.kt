package com.mochyy.mochymusic.ui.component

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity

/**
 * Original HiQore lens. It bends the already-blurred chrome output near its
 * perimeter; no new screen capture, animation clock, or shader on text/icons.
 */
private const val QoreLensSource = """
    uniform shader content;
    uniform float2 extent;
    uniform float bend;

    half4 main(float2 p) {
        float2 halfExtent = max(extent * 0.5, float2(1.0));
        float2 center = p - halfExtent;
        float radius = min(halfExtent.x, halfExtent.y);
        // Distance to the rounded capsule's centerline.
        float2 axis = sign(center) * max(abs(center) - (halfExtent - radius), float2(0.0));
        float d = length(axis);
        float rim = smoothstep(radius * 0.50, radius, d);
        float2 normal = axis / max(d, 1.0);
        float2 samplePoint = clamp(p - normal * bend * rim * rim,
            float2(0.5), max(extent - float2(0.5), float2(0.5)));
        return content.eval(samplePoint);
    }
"""

@Composable
internal fun Modifier.qoreOpticalLens(strength: Float): Modifier =
    if (Build.VERSION.SDK_INT >= 33 && strength > 0f) nativeLens(strength) else this

private class LensCache {
    var shader: Any? = null
    var attempted = false
    var width = -1f
    var height = -1f
    var bend = -1f
    var effect: RenderEffect? = null
}

@RequiresApi(33)
@Composable
private fun Modifier.nativeLens(strength: Float): Modifier {
    val density = LocalDensity.current.density
    val cache = remember { LensCache() }
    return graphicsLayer {
        // Limit displacement to a few dp and never sample outside the layer.
        val bend = (density * 6f * strength).coerceAtMost(size.minDimension * .15f)
        if (size.width <= 0f || size.height <= 0f || bend <= 0f) {
            renderEffect = null
        } else {
            if (!cache.attempted) {
                cache.attempted = true
                cache.shader = runCatching { createAgslShader(QoreLensSource) }.getOrNull()
            }
            if (cache.width != size.width || cache.height != size.height || cache.bend != bend) {
                cache.width = size.width
                cache.height = size.height
                cache.bend = bend
                cache.effect = cache.shader?.let { shader ->
                    runCatching {
                        shader.setAgslUniform("extent", size.width, size.height)
                        shader.setAgslUniform("bend", bend)
                        agslRenderEffect(shader, "content").asComposeRenderEffect()
                    }.getOrNull()
                }
            }
            renderEffect = cache.effect
        }
    }
}
