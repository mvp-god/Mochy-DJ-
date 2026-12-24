package com.mochyy.mochymusic.ui.component

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import com.mochyy.mochymusic.ui.theme.QoreOpticalConfig

/**
 * Original HiQore lens modifier retained for lightweight layer edge bending.
 */
private const val QoreLensSource = """
    uniform shader content;
    uniform float2 extent;
    uniform float bend;

    half4 main(float2 p) {
        float2 halfExtent = max(extent * 0.5, float2(1.0));
        float2 center = p - halfExtent;
        float radius = min(halfExtent.x, halfExtent.y);
        float2 axis = sign(center) * max(abs(center) - (halfExtent - radius), float2(0.0));
        float d = length(axis);
        float rim = smoothstep(radius * 0.50, radius, d);
        float2 normal = axis / max(d, 1.0);
        float2 samplePoint = clamp(p - normal * bend * rim * rim,
            float2(0.5), max(extent - float2(0.5), float2(0.5)));
        return content.eval(samplePoint);
    }
"""

/**
 * HiQore Liquid Glass 2.0 native AGSL backdrop shader.
 *
 * Original clean-room implementation compatible with Mochy's universal glass uniform
 * contract (inspired by the Apache-2.0 Vitro optical model by Hedi Missaoui / itshedimisawi).
 * Supports arbitrary rounded rectangles, pills, beveled rim refraction, chromatic dispersion,
 * dark-glass tonal lift, directional rim lighting (diagonal/corners/horizontal), inner edge glow,
 * and active navigation tab pill refraction.
 */
internal const val QoreBackdropGlassSource = """
    uniform shader content;
    uniform float2 size;
    uniform float margin;
    uniform float radius;
    uniform float density;
    uniform float quality;
    uniform float kind;
    layout(color) uniform half4 chrome;
    layout(color) uniform half4 accent;

    uniform float bevel;
    uniform float depth;
    uniform float falloff;
    uniform float dispersion;
    uniform float saturation;
    uniform float veil;
    uniform float highlight;
    uniform float rimFloor;
    uniform float rimWidth;
    uniform float rimVivid;
    uniform float rimCorners;
    uniform float rimReach;
    uniform float rimThick;
    uniform float glow;
    uniform float glowWidth;
    uniform float glowShape;
    uniform float lightMode;
    uniform float tintAlpha;
    uniform float dimming;
    uniform float miniCorner;
    uniform float navCorner;
    uniform float4 pill;
    uniform float pillShown;
    uniform float pillLift;
    uniform float pillGlass;
    uniform float pillOwn;
    uniform float frosted;

    float qoreBoxSdf(float2 p, float2 halfExt, float r) {
        float2 q = abs(p) - halfExt + float2(r);
        return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
    }

    float2 qoreBoxNormal(float2 p, float2 halfExt, float r) {
        float2 q = abs(p) - halfExt + float2(r);
        float2 s = float2(p.x < 0.0 ? -1.0 : 1.0, p.y < 0.0 ? -1.0 : 1.0);
        if (q.x > 0.0 && q.y > 0.0) {
            return normalize(max(q, float2(0.0001))) * s;
        }
        return q.x > q.y ? float2(s.x, 0.0) : float2(0.0, s.y);
    }

    float qoreRimLight(float2 p, float2 halfExt, float2 normal, float insetPx) {
        if (rimThick <= 0.0 || highlight <= 0.0) {
            return 0.0;
        }
        float outerEnd = (0.5 + rimWidth * rimThick) * density;
        if (insetPx >= outerEnd) {
            return 0.0;
        }
        float band = 1.0 - smoothstep(0.45 * density, max(outerEnd, 0.46 * density), insetPx);
        float dirCos = lightMode > 0.5 ? -normal.y : -0.70710678 * (normal.x + normal.y);
        float absCos = abs(dirCos);
        float directional = mix(absCos, smoothstep(0.68, 1.0, absCos), clamp(rimCorners, 0.0, 1.0));
        if (rimReach > 0.0) {
            float maxSpan = max(rimReach * 2.0 * halfExt.y, 1.0);
            float dTopLeft = length(p - float2(-halfExt.x, -halfExt.y));
            float dBotRight = length(p - halfExt);
            float cornerProx = 1.0 - smoothstep(0.0, maxSpan, min(dTopLeft, dBotRight));
            directional = min(directional * cornerProx * 1.24, 1.0);
        }
        return band * (rimFloor + (1.0 - rimFloor) * directional) * highlight;
    }

    half4 main(float2 coord) {
        float2 center = size * 0.5;
        float2 halfExt = max(center - float2(margin), float2(1.0));
        float2 p = coord - center;
        float maxCorner = min(halfExt.x, halfExt.y);

        float r = clamp(radius, 0.0, maxCorner);
        if (kind > 0.5 && kind < 1.5) {
            float restPx = 64.0 * density;
            float expandPx = max(2.0 * halfExt.y - restPx, 0.0);
            float baseR = miniCorner > 0.0 ? miniCorner * density : 0.5 * restPx;
            float openR = 20.0 * density * (1.0 - clamp(expandPx / (830.0 * density), 0.0, 1.0));
            r = min(r, mix(baseR, min(baseR, openR), clamp(expandPx / (48.0 * density), 0.0, 1.0)));
        } else if (kind < 0.5 && navCorner > 0.0) {
            r = min(r, navCorner * density);
        }

        float sdf = qoreBoxSdf(p, halfExt, r);
        float alphaMask = 1.0 - smoothstep(-0.75, 0.75, sdf);
        if (alphaMask <= 0.0) {
            return half4(0.0);
        }

        float inset = max(-sdf, 0.0);
        float bevelPx = max(bevel * density, 1.0);
        float rimLimit = (0.5 + rimWidth * rimThick) * density;
        float rimSlope = 1.0 - clamp(inset / bevelPx, 0.0, 1.0);

        float2 offset = float2(0.0);
        float rimSpec = 0.0;
        float shoulderSpec = 0.0;
        float shoulderShade = 0.0;
        float nearRim = 0.0;
        if (inset < max(bevelPx, rimLimit)) {
            float2 n = qoreBoxNormal(p, halfExt, r);
            if (rimSlope > 0.0 && frosted < 0.5 && depth > 0.0) {
                float curve = pow(max(rimSlope, 0.0001), max(falloff, 1.0));
                offset = -n * (depth * density * curve);
                float facing = lightMode > 0.5 ? -n.y : -0.70710678 * (n.x + n.y);
                float shoulder = (rimThick > 0.0 ? 1.0 : 0.0) * rimSlope * (1.0 - rimSlope) * 4.0;
                // A narrow highlight on the lit bevel and a transmitted glint
                // inside the opposite edge. Both fade before the flat center.
                float glint = 1.0 - smoothstep(0.0, 0.24, abs(rimSlope - 0.32));
                shoulderSpec = (max(facing, 0.0) * (0.55 + 0.85 * shoulder * shoulder) +
                    max(-facing, 0.0) * glint * 0.78) * shoulder * min(highlight, 1.0);
                shoulderShade = max(-facing, 0.0) * shoulder * min(highlight, 1.0);
                nearRim = (rimThick > 0.0 ? 1.0 : 0.0) * exp(-inset / max(2.2 * density, 1.0)) *
                    (0.22 + 0.78 * max(facing, 0.0)) * min(highlight, 1.0);
            }
            rimSpec = qoreRimLight(p, halfExt, n, inset);
        }

        float2 minUv = float2(0.5);
        float2 maxUv = max(size - float2(0.5), float2(0.5));
        float split = 2.0 * dispersion;
        float3 sampleRgb;
        if (quality < 0.5 || split <= 0.0001 || rimSlope <= 0.0 || frosted >= 0.5) {
            sampleRgb = float3(content.eval(clamp(coord + offset, minUv, maxUv)).rgb);
        } else {
            sampleRgb = float3(
                content.eval(clamp(coord + offset * (1.0 - split), minUv, maxUv)).r,
                content.eval(clamp(coord + offset, minUv, maxUv)).g,
                content.eval(clamp(coord + offset * (1.0 + split), minUv, maxUv)).b
            );
        }

        float3 lumaWeights = float3(0.2126, 0.7152, 0.0722);
        if (abs(saturation - 1.0) > 0.001) {
            float baseLuma = dot(sampleRgb, lumaWeights);
            sampleRgb = max(mix(float3(baseLuma), sampleRgb, saturation), float3(0.0));
        }
        float y = clamp(dot(sampleRgb, lumaWeights), 0.0, 1.0);

        float3 body = sampleRgb * (1.0 + veil);
        if (veil >= 0.0) {
            float dark = 1.0 - y;
            float dark2 = dark * dark;
            float dark4 = dark2 * dark2;
            float dark8 = dark4 * dark4;
            float shadowLift = 0.185 * dark8 * dark8;
            float hi = max(y - 0.34, 0.0);
            float hiHold = hi * sqrt(hi);
            float3 boosted = max(mix(float3(y), sampleRgb, 1.0 + 0.18 * veil), float3(0.0));
            body = max(boosted * (1.0 + 0.08 * veil) + veil * (shadowLift - hiHold), float3(0.0));
        }

        if (rimSpec > 0.0) {
            float3 clampedBody = min(body, float3(1.0));
            float bodyY = clamp(dot(clampedBody, lumaWeights), 0.025, 1.0);
            float3 vividRim = max(mix(float3(bodyY), clampedBody, 1.0 + rimVivid * rimSpec), float3(0.0));
            body += max(vividRim * (1.0 + rimSpec * (0.34 + 0.12 / bodyY)) - clampedBody, float3(0.0));
        }

        float innerGlow = 0.0;
        if (glowShape > 0.5 && glow > 0.0) {
            float glowSpan = max(glowWidth * density, 1.0);
            if (inset < glowSpan) {
                float fall = 1.0 - smoothstep(0.0, glowSpan, inset);
                float mask = 1.0;
                if (glowShape < 1.5) {
                    float2 gn = qoreBoxNormal(p, halfExt, r);
                    mask = smoothstep(0.38, 0.94, abs(gn.y));
                }
                innerGlow = fall * sqrt(max(fall, 0.0)) * mask * glow;
                body += float3(innerGlow);
            }
        }

        if (tintAlpha > 0.0) {
            body = mix(body, float3(chrome.rgb), clamp(tintAlpha, 0.0, 1.0));
        }
        if (dimming > 0.0) {
            body *= 1.0 - clamp(dimming, 0.0, 1.0);
        }
        // Keep the 3.4.1 transmitted colour. Narrow light and shade belong
        // only to the curved glass, leaving the flat area unmodified.
        if (frosted < 0.5 && depth > 0.0) {
            body *= 1.0 - 0.18 * shoulderShade;
            body = mix(body, float3(1.0), clamp(0.19 * shoulderSpec + 0.36 * nearRim, 0.0, 0.48));
        } else {
            float controlLuma = dot(clamp(body, float3(0.0), float3(1.0)), lumaWeights);
            float excess = max(controlLuma - 0.44, 0.0);
            float compression = kind > 2.5 ? 0.68 : 0.24;
            float compressed = controlLuma - compression * excess * smoothstep(0.0, 0.35, excess);
            body *= min(1.0, compressed / max(controlLuma, 0.001));
        }

        if (pillShown > 0.0 && pill.z > pill.x) {
            float liftGrow = pillLift * 3.0 * density;
            float2 pillCenter = float2((pill.x + pill.z) * 0.5, (pill.y + pill.w) * 0.5);
            float2 pillHalf = max(float2((pill.z - pill.x) * 0.5 + liftGrow, (pill.w - pill.y) * 0.5 + liftGrow), float2(1.0));
            float pillR = pillHalf.y;
            if (kind < 0.5 && navCorner > 0.0) {
                float topGap = max(pillCenter.y - pillHalf.y - margin, 0.0);
                pillR = clamp(navCorner * density - topGap, 0.0, pillHalf.y);
            }
            float pillSdf = qoreBoxSdf(coord - pillCenter, pillHalf, pillR);
            float pillMask = 1.0 - smoothstep(-0.75, 0.75, pillSdf);
            float flatAlpha = clamp(0.10 * (1.0 + 0.70 * pillLift), 0.0, 1.0) * pillShown * pillMask;
            float3 flatPill = mix(body, float3(1.0), flatAlpha);
            float glassBlend = pillGlass > 1.5 ? 1.0 : (pillGlass > 0.5 ? smoothstep(0.0, 1.0, clamp(pillLift * 1.6, 0.0, 1.0)) : 0.0);
            if (glassBlend <= 0.0) {
                body = flatPill;
            } else if (pillMask > 0.0) {
                float weight = pillShown * pillMask;
                float pillInset = max(-pillSdf, 0.0);
                float2 pillNormal = qoreBoxNormal(coord - pillCenter, pillHalf, pillR);
                float pillBevel = max(min(pillHalf.y, bevelPx), 1.0);
                float pillSlope = 1.0 - clamp(pillInset / pillBevel, 0.0, 1.0);
                float2 pillOffset = float2(0.0);
                if (pillSlope > 0.0 && frosted < 0.5 && depth > 0.0) {
                    float pillCurve = pow(max(pillSlope, 0.0001), max(falloff, 1.0));
                    pillOffset = -pillNormal * (depth * 0.60 * density * pillCurve * (1.0 + 0.5 * pillLift));
                }
                // The existing touch spring carries a pressure front across
                // the pill and back. Reuse the refracted sample under the icon.
                float pressure = clamp(pillLift, 0.0, 1.0);
                float wave = 0.0;
                if (pressure > 0.0 && depth > 0.0 && frosted < 0.5 && pillOwn < 0.5) {
                    float2 radial = (coord - pillCenter) / pillHalf;
                    float distanceToCenter = length(radial);
                    float phase = distanceToCenter - (0.18 + 0.66 * pressure);
                    wave = pressure * (1.0 - smoothstep(0.0, 0.24, abs(phase)));
                    pillOffset -= radial * (wave * min(depth * 0.32 * density, pillHalf.y * 0.28));
                }
                float3 unbent = float3(content.eval(clamp(coord, minUv, maxUv)).rgb);
                float3 refracted = float3(content.eval(clamp(coord + pillOffset, minUv, maxUv)).rgb);
                float3 pillBody = body + (refracted - unbent) * weight;
                if (frosted >= 0.5 || depth <= 0.0) {
                    float3 clearPill = mix(refracted, float3(chrome.rgb), 0.65 * tintAlpha);
                    pillBody = mix(pillBody, clearPill, 0.72 * weight);
                }
                float pLight = lightMode > 0.5 ? -pillNormal.y : -0.70710678 * (pillNormal.x + pillNormal.y);
                float pFacing = max(pLight, 0.0);
                float pShoulder = pillSlope * (1.0 - pillSlope) * 4.0;
                if (rimThick > 0.0 && pillOwn < 0.5 && frosted < 0.5 && depth > 0.0) {
                    float pEdge = exp(-pillInset / max(2.0 * density, 1.0));
                    float pGlint = 1.0 - smoothstep(0.0, 0.24, abs(pillSlope - 0.32));
                    float pStrength = weight * clamp(highlight, 0.0, 1.0);
                    pillBody *= 1.0 - 0.20 * max(-pLight, 0.0) * pShoulder * pStrength;
                    float pReflection = 0.26 * pFacing * pShoulder * pShoulder + 0.21 * wave +
                        0.17 * max(-pLight, 0.0) * pGlint + 0.38 * pEdge * (0.28 + 0.72 * pFacing);
                    pillBody = mix(pillBody, float3(1.0), clamp(pReflection * pStrength, 0.0, 0.62));
                }
                float liftTint = frosted < 0.5 && depth > 0.0 ? 0.05 : 0.045;
                pillBody = mix(pillBody, float3(1.0), liftTint * (1.0 + 0.70 * pillLift) * weight);
                float vGrad = clamp((coord.y - (pillCenter.y - pillHalf.y)) / max(2.0 * pillHalf.y, 1.0), 0.0, 1.0);
                pillBody += float3(0.045 * (1.0 - vGrad) * weight);
                if (pillOwn > 0.5) {
                    pillBody -= float3(innerGlow) * weight;
                } else if (rimThick > 0.0) {
                    float fineWidth = clamp(0.35 * rimWidth * rimThick, 0.3, 1.0);
                    float fineBand = 1.0 - smoothstep(0.45 * density, (0.5 + fineWidth) * density, pillInset);
                    float pCos = abs(pLight);
                    float pDir = mix(pCos, smoothstep(0.68, 1.0, pCos), clamp(rimCorners, 0.0, 1.0));
                    float pSpec = fineBand * (rimFloor + (1.0 - rimFloor) * pDir) * highlight;
                    pillBody = mix(pillBody, float3(1.0), clamp(0.45 * pSpec * weight, 0.0, 1.0));
                }
                body = mix(flatPill, pillBody, glassBlend);
            }
        }

        if (inset < 2.5) {
            body = mix(body, float3(1.0), 0.05 * (1.0 - smoothstep(1.5, 2.4, inset)));
        }
        body = clamp(body, float3(0.0), float3(1.0));
        return half4(half3(body * alphaMask), half(alphaMask));
    }
"""

/**
 * Zero-capture optical glass surface shader for scrolling cards and separate-window dialogs.
 * Draws the calibrated dark-glass gradient, tonal lift, directional rim light, chromatic fringe
 * hint, and inner edge glow purely in onDrawBehind without allocating offscreen blur buffers
 * or deforming foreground text and icons.
 */
internal const val QoreSurfaceMaterialSource = """
    uniform float2 size;
    uniform float radius;
    uniform float density;
    layout(color) uniform half4 chrome;
    layout(color) uniform half4 glowColor;
    layout(color) uniform half4 accent;

    uniform float veil;
    uniform float highlight;
    uniform float rimFloor;
    uniform float rimWidth;
    uniform float rimVivid;
    uniform float rimCorners;
    uniform float rimReach;
    uniform float rimThick;
    uniform float glow;
    uniform float glowWidth;
    uniform float glowShape;
    uniform float lightMode;
    uniform float tintAlpha;
    uniform float dispersion;

    float qoreCardSdf(float2 p, float2 halfExt, float r) {
        float2 q = abs(p) - halfExt + float2(r);
        return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
    }

    float2 qoreCardNormal(float2 p, float2 halfExt, float r) {
        float2 q = abs(p) - halfExt + float2(r);
        float2 s = float2(p.x < 0.0 ? -1.0 : 1.0, p.y < 0.0 ? -1.0 : 1.0);
        if (q.x > 0.0 && q.y > 0.0) {
            return normalize(max(q, float2(0.0001))) * s;
        }
        return q.x > q.y ? float2(s.x, 0.0) : float2(0.0, s.y);
    }

    half4 main(float2 coord) {
        float2 halfExt = max(size * 0.5, float2(1.0));
        float2 p = coord - halfExt;
        float r = clamp(radius, 0.0, min(halfExt.x, halfExt.y));
        float sdf = qoreCardSdf(p, halfExt, r);
        float mask = 1.0 - smoothstep(-0.75, 0.75, sdf);
        if (mask <= 0.0) {
            return half4(0.0);
        }

        float inset = max(-sdf, 0.0);
        float2 uv = coord / max(size, float2(1.0));
        float diag = clamp(1.0 - (uv.x * 0.45 + uv.y * 0.75), 0.0, 1.0);
        float3 base = mix(float3(chrome.rgb), float3(glowColor.rgb), diag * clamp(0.18 + veil * 0.42, 0.0, 0.56));
        base += float3(veil * 0.055 * (0.35 + 0.65 * (1.0 - uv.y)));

        float alpha = clamp(tintAlpha, 0.38, 0.98);
        float2 n = qoreCardNormal(p, halfExt, r);

        if (glowShape > 0.5 && glow > 0.0) {
            float glowSpan = max(glowWidth * density, 1.0);
            if (inset < glowSpan) {
                float fall = 1.0 - smoothstep(0.0, glowSpan, inset);
                float edgeMask = glowShape < 1.5 ? smoothstep(0.38, 0.94, abs(n.y)) : 1.0;
                float g = fall * sqrt(max(fall, 0.0)) * edgeMask * glow * 1.35;
                base += mix(float3(1.0), float3(glowColor.rgb), 0.30) * g;
                alpha = clamp(alpha + g * 0.35, 0.0, 1.0);
            }
        }

        if (rimThick > 0.0 && highlight > 0.0) {
            float outerEnd = (0.6 + rimWidth * rimThick) * density;
            if (inset < outerEnd) {
                float band = 1.0 - smoothstep(0.4 * density, max(outerEnd, 0.45 * density), inset);
                float dirCos = abs(lightMode > 0.5 ? -n.y : -0.70710678 * (n.x + n.y));
                float directional = mix(dirCos, smoothstep(0.68, 1.0, dirCos), clamp(rimCorners, 0.0, 1.0));
                if (rimReach > 0.0) {
                    float maxSpan = max(rimReach * 2.0 * halfExt.y, 1.0);
                    float cornerDist = min(length(p - float2(-halfExt.x, -halfExt.y)), length(p - halfExt));
                    directional = min(directional * (1.0 - smoothstep(0.0, maxSpan, cornerDist)) * 1.24, 1.0);
                }
                float spec = band * (rimFloor + (1.0 - rimFloor) * directional) * highlight;
                float3 rimTone = mix(float3(1.0), float3(accent.rgb), clamp(rimVivid * 0.32, 0.0, 0.42));
                if (dispersion > 0.001) {
                    float prism = clamp(dispersion * 10.0, 0.0, 1.0);
                    rimTone = mix(rimTone, float3(1.0, 0.94, 0.88) * max(n.x, 0.0) + float3(0.86, 0.96, 1.0) * max(-n.x, 0.0) + float3(0.95), prism * 0.55);
                }
                base = mix(base, rimTone, clamp(spec * 0.62, 0.0, 0.82));
                alpha = clamp(alpha + spec * 0.28, 0.0, 1.0);
            }
        }

        if (inset < 2.2) {
            float line = 0.07 * (1.0 - smoothstep(1.2, 2.2, inset));
            base = mix(base, float3(1.0), line);
        }

        base = clamp(base, float3(0.0), float3(1.0));
        float outA = alpha * mask;
        return half4(half3(base * outA), half(outA));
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

private class SurfaceShaderCache {
    var shader: Any? = null
    var attempted = false
}

/**
 * Draws the calibrated AGSL optical glass surface strictly in `onDrawBehind` on Android 13+,
 * keeping text and icons 100% sharp and avoiding any per-card offscreen blur pass.
 */
@RequiresApi(33)
@Composable
internal fun Modifier.qoreNativeOpticalSurface(
    config: QoreOpticalConfig,
    cornerRadiusDp: Float,
    foundation: Color,
    glowTone: Color,
    accentTone: Color,
): Modifier {
    val density = LocalDensity.current.density
    val cache = remember { SurfaceShaderCache() }
    val chromeArgb = foundation.copy(alpha = 1f).toArgb()
    val glowArgb = glowTone.copy(alpha = 1f).toArgb()
    val accentArgb = accentTone.copy(alpha = 1f).toArgb()
    return drawWithCache {
        if (!cache.attempted) {
            cache.attempted = true
            cache.shader = runCatching { createAgslShader(QoreSurfaceMaterialSource) }.getOrNull()
        }
        val shader = cache.shader
        val brush = if (shader != null && size.width > 0f && size.height > 0f) {
            val radiusPx = if (cornerRadiusDp < 0f) {
                size.minDimension * 0.5f
            } else {
                (cornerRadiusDp * density).coerceIn(0f, size.minDimension * 0.5f)
            }
            runCatching {
                shader.setAgslUniform("size", size.width, size.height)
                shader.setAgslUniform("radius", radiusPx)
                shader.setAgslUniform("density", density)
                shader.setAgslColorUniform("chrome", chromeArgb)
                shader.setAgslColorUniform("glowColor", glowArgb)
                shader.setAgslColorUniform("accent", accentArgb)
                shader.setAgslUniform("veil", config.veil)
                shader.setAgslUniform("highlight", config.highlight)
                shader.setAgslUniform("rimFloor", config.rimFloor)
                shader.setAgslUniform("rimWidth", config.rimWidthDp)
                shader.setAgslUniform("rimVivid", config.rimVivid)
                shader.setAgslUniform("rimCorners", config.rimCorners)
                shader.setAgslUniform("rimReach", config.rimReach)
                shader.setAgslUniform("rimThick", config.rimThick)
                shader.setAgslUniform("glow", config.glow)
                shader.setAgslUniform("glowWidth", config.glowWidthDp)
                shader.setAgslUniform("glowShape", config.glowShape)
                shader.setAgslUniform("lightMode", config.lightMode)
                shader.setAgslUniform("tintAlpha", config.tintAlpha)
                shader.setAgslUniform("dispersion", config.dispersion)
                ShaderBrush(shader.asAgslPaintShader())
            }.getOrNull()
        } else null
        if (brush != null) {
            onDrawBehind {
                drawRect(brush = brush)
            }
        } else {
            onDrawBehind {
                drawRect(color = foundation.copy(alpha = config.tintAlpha.coerceIn(0.6f, 1f)))
            }
        }
    }
}
