package com.mochyy.mochymusic.ui.theme

import com.mochyy.mochymusic.modules.security.ShaderSecurityGuard
import com.mochyy.mochymusic.modules.skin.ActiveGlass
import com.mochyy.mochymusic.modules.skin.SkinParser
import com.mochyy.mochymusic.ui.component.AgslTranspiler
import com.mochyy.mochymusic.ui.component.QoreBackdropGlassSource
import com.mochyy.mochymusic.ui.component.QoreSurfaceMaterialSource
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class QoreGlassEngineTest {

    private fun sampleModuleGlass(
        wholeApp: Boolean = true,
        uniforms: Map<String, Float> = emptyMap(),
    ): ActiveGlass = ActiveGlass(
        moduleId = "vitro-glass-global",
        shader = null,
        blurDp = 3.5f,
        marginDp = 4f,
        uniforms = mapOf(
            "bevel" to 14f,
            "depth" to 20f,
            "dispersion" to 0.04f,
            "tintAlpha" to 0.25f,
            "veil" to 0.40f,
        ) + uniforms,
        outline = false,
        shadow = true,
        drawsPill = true,
        isNative = true,
        fallback = null,
        shaderSource = QoreBackdropGlassSource,
        wholeApp = wholeApp,
    )

    @Test fun nativeGlassUses341BlurAndBevelWithoutChangingExplicitFrost() {
        val regular = QoreAppearance(glassStyle = "regular")
        val clear = regular.copy(glassStyle = "clear")
        val frost = regular.copy(glassStyle = "frosted")
        assertEquals(3.5f, QoreGlassPolicy.opticalConfig(regular).blurDp, .001f)
        assertEquals(1.8f, QoreGlassPolicy.opticalConfig(clear).blurDp, .001f)
        assertEquals(14f, QoreGlassPolicy.opticalConfig(regular).bevelDp, .001f)
        for (area in QoreGlassArea.entries) {
            assertTrue(QoreGlassPolicy.nativeLensTint(regular, area) < QoreGlassPolicy.nativeLensTint(frost, area))
            assertTrue(QoreGlassPolicy.nativeLensTint(regular.copy(glassOpacity = 0f), area) <
                QoreGlassPolicy.nativeLensTint(regular.copy(glassOpacity = 1f), area))
        }
        assertEquals(12f, QoreGlassPolicy.opticalConfig(regular, QoreGlassArea.Overlays).blurDp, .001f)
        assertEquals(14f, QoreGlassPolicy.opticalConfig(frost, QoreGlassArea.Overlays).blurDp, .001f)
    }

    @Test fun defaultLensMatches341GeometryAndTransmission() {
        val regular = QoreAppearance()
        val lens = QoreGlassPolicy.opticalConfig(regular)
        assertEquals(20f, lens.depthDp, .001f)
        assertEquals(2f, lens.falloff, .001f)
        assertEquals(1.05f, lens.saturation, .001f)
        assertEquals(.95f, lens.highlight, .001f)
        assertEquals(1.25f, lens.rimWidthDp, .001f)
        assertEquals(.145f, lens.tintAlpha, .002f)
        assertEquals(.206f, QoreGlassPolicy.nativeLensTint(regular, QoreGlassArea.Player), .002f)
        assertEquals(.279f, QoreGlassPolicy.nativeLensTint(regular, QoreGlassArea.Cards), .002f)
        assertEquals(.340f, QoreGlassPolicy.nativeLensTint(regular, QoreGlassArea.Overlays), .002f)
        assertEquals(12f, QoreGlassPolicy.opticalConfig(regular.copy(glassBend = "strong")).bevelDp, .001f)
    }

    @Test fun touchWaveTravelsOutwardThenDisappears() {
        val peak = QoreGlassPolicy.AquaTouchRiseMillis.toFloat() / QoreGlassPolicy.AquaTouchDuration
        assertEquals(0f, QoreGlassPolicy.aquaWaveAlpha(0f), 0f)
        assertEquals(1f, QoreGlassPolicy.aquaWaveAlpha(peak), .001f)
        assertEquals(0f, QoreGlassPolicy.aquaWaveAlpha(1f), 0f)
        assertTrue(QoreGlassPolicy.aquaWaveAlpha(.75f) in 0.1f..0.5f)
        val radii = (0..10).map { QoreGlassPolicy.aquaWaveScale(it / 10f) }
        assertTrue(radii.zipWithNext().all { (a, b) -> a < b })
        assertEquals(1f, radii.last(), 0f)
    }

    @Test fun activeCapsuleRefractionRespectsExplicitOffPressedAndAlwaysPreferences() {
        val appearance = QoreAppearance()
        assertEquals(0f, QoreGlassPolicy.opticalConfig(appearance.copy(glassPillMode = "off")).pillGlass, 0f)
        assertEquals(1f, QoreGlassPolicy.opticalConfig(appearance.copy(glassPillMode = "pressed")).pillGlass, 0f)
        assertEquals(2f, QoreGlassPolicy.opticalConfig(appearance.copy(glassPillMode = "always")).pillGlass, 0f)
        assertEquals(1f, QoreGlassPolicy.opticalConfig(appearance.copy(glassPillPlain = true)).pillOwn, 0f)
    }

    @Test fun aquaTouchIsFiniteAndRetainsThermalMotionAndLookOverrides() {
        val appearance = QoreAppearance()
        fun allowed(a: QoreAppearance = appearance, motion: Boolean = true, look: Boolean = false) =
            QoreGlassPolicy.aquaTouchAllowed(a, motion, look)
        assertTrue(allowed())
        assertFalse(allowed(motion = false))
        assertFalse(allowed(look = true))
        assertFalse(allowed(appearance.copy(motion = false)))
        assertFalse(allowed(appearance.copy(profile = "economy")))
        assertFalse(allowed(appearance.copy(mode = "amoled")))
        assertFalse(allowed(appearance.copy(glassStyle = "classic")))
        assertFalse(allowed(appearance.copy(global = false)))
        assertFalse(allowed(appearance.copy(glassEnabled = false)))
        assertTrue(QoreGlassPolicy.AquaTouchRiseMillis + QoreGlassPolicy.AquaTouchFadeMillis in 180..250)
    }

    @Test fun chromeRimHasExactlyOneOwner() {
        assertFalse(QoreGlassPolicy.chromeLegacyOutline(null, qoreOwnsRim = true))
        assertTrue(QoreGlassPolicy.chromeLegacyOutline(null, qoreOwnsRim = false))
        assertTrue(QoreGlassPolicy.chromeLegacyOutline(true, qoreOwnsRim = true))
        assertFalse(QoreGlassPolicy.chromeLegacyOutline(false, qoreOwnsRim = false))
    }

    @Test fun signatureLensReadIsVisibleAndFollowsNativeThermalMaterial() {
        val normal = QoreAppearance()
        fun demand(appearance: QoreAppearance, visible: Boolean = true, enabled: Boolean = true,
                   blurDisabled: Boolean = false, api: Int = 33) =
            QoreGlassPolicy.signatureLensDemand(visible, appearance, enabled, blurDisabled, api)
        assertTrue(demand(normal))
        assertFalse(demand(normal, visible = false))
        assertFalse(demand(normal, enabled = false))
        assertFalse(demand(normal, blurDisabled = true))
        assertFalse(demand(normal, api = 32))
        assertFalse(demand(normal.copy(profile = "economy")))
        assertFalse(demand(normal.copy(mode = "amoled")))
        assertFalse(demand(normal.copy(glassStyle = "classic")))
        assertFalse(demand(normal.copy(glassBlur = false)))
    }

    @Test fun clearPlayerLensKeepsSmallBlurWhileExplicitFrostRemainsFrosted() {
        val clear = QoreGlassPolicy.opticalConfig(QoreAppearance(glassStyle = "clear"), QoreGlassArea.Player)
        val regular = QoreGlassPolicy.opticalConfig(QoreAppearance(glassStyle = "regular"), QoreGlassArea.Player)
        val frost = QoreGlassPolicy.opticalConfig(QoreAppearance(glassStyle = "frosted"), QoreGlassArea.Player)
        assertTrue(clear.blurDp < regular.blurDp)
        assertTrue(regular.blurDp < frost.blurDp)
        assertTrue(regular.depthDp > 0f)
        assertEquals(0f, frost.depthDp, 0f)
    }

    @Test fun repeatedPageCardsAvoidOpticalShadersUnlessExplicitModuleOwnsMaterial() {
        assertFalse(QoreGlassPolicy.surfaceOpticsAllowed(lightweight = true, moduleGlass = false))
        assertTrue(QoreGlassPolicy.surfaceOpticsAllowed(lightweight = false, moduleGlass = false))
        assertTrue(QoreGlassPolicy.surfaceOpticsAllowed(lightweight = true, moduleGlass = true))
        assertTrue(QoreGlassPolicy.surfaceOpticsAllowed(lightweight = false, moduleGlass = true))
    }

    @Test fun nativeOpticalActiveSupportsBalancedAndImmersiveOnApi33ExceptClassicOrEconomy() {
        val balanced = QoreAppearance(profile = "balanced", glassStyle = "regular")
        val immersive = balanced.copy(profile = "immersive", glassStyle = "clear")
        assertTrue(QoreGlassPolicy.nativeOpticalActive(balanced, nativeGlass = true, api = 33))
        assertTrue(QoreGlassPolicy.nativeOpticalActive(immersive, nativeGlass = true, api = 34))
        assertFalse(QoreGlassPolicy.nativeOpticalActive(balanced, nativeGlass = true, api = 32))
        assertFalse(QoreGlassPolicy.nativeOpticalActive(balanced, nativeGlass = false, api = 33))
        assertFalse(QoreGlassPolicy.nativeOpticalActive(balanced.copy(glassStyle = "classic"), nativeGlass = true, api = 33))
        assertFalse(QoreGlassPolicy.nativeOpticalActive(balanced.copy(profile = "economy"), nativeGlass = true, api = 33))
        assertFalse(QoreGlassPolicy.nativeOpticalActive(balanced.copy(mode = "amoled"), nativeGlass = true, api = 33))
        assertFalse(QoreGlassPolicy.nativeOpticalActive(balanced.copy(glassBlur = false), nativeGlass = true, api = 33))
    }

    @Test fun opticalConfigMapsMaterialAndBendPresetsAccurately() {
        val subtle = QoreGlassPolicy.opticalConfig(QoreAppearance(glassBend = "subtle"))
        val smooth = QoreGlassPolicy.opticalConfig(QoreAppearance(glassBend = "smooth"))
        val strong = QoreGlassPolicy.opticalConfig(QoreAppearance(glassBend = "strong"))
        val flat = QoreGlassPolicy.opticalConfig(QoreAppearance(glassBend = "off"))
        val frosted = QoreGlassPolicy.opticalConfig(QoreAppearance(glassStyle = "frosted", glassDispersion = 0.08f))

        assertTrue(subtle.depthDp < smooth.depthDp)
        assertTrue(strong.depthDp > smooth.depthDp)
        assertEquals(3f, strong.falloff, 0.001f)
        assertEquals(0f, flat.depthDp, 0.001f)
        assertEquals(1f, frosted.frosted, 0.001f)
        assertEquals(0f, frosted.depthDp, 0.001f)
        assertEquals(0f, frosted.dispersion, 0.001f)
    }

    @Test fun opticalConfigMapsRimLightingAndGlowModes() {
        val normal = QoreGlassPolicy.opticalConfig(QoreAppearance(glassRimStyle = "normal"))
        val ios = QoreGlassPolicy.opticalConfig(QoreAppearance(glassRimStyle = "ios"))
        val colorOs = QoreGlassPolicy.opticalConfig(
            QoreAppearance(
                glassRimStyle = "coloros",
                glassGlowMode = "all",
                glassGlowStrength = 0.09f,
                glassNavRounded = true,
                glassPillMode = "always",
                glassPillPlain = true,
            ),
        )

        assertEquals(0f, normal.rimReach, 0.001f)
        assertEquals(0.75f, ios.rimReach, 0.001f)
        assertEquals(1f, colorOs.lightMode, 0.001f)
        assertEquals(0.5f, colorOs.rimCorners, 0.001f)
        assertEquals(2f, colorOs.glowShape, 0.001f)
        assertEquals(0.09f, colorOs.glow, 0.001f)
        assertEquals(20f, colorOs.navCornerDp, 0.001f)
        assertEquals(2f, colorOs.pillGlass, 0.001f)
        assertEquals(1f, colorOs.pillOwn, 0.001f)
    }

    @Test fun lowQualityAndEconomySuppressChromaticDispersion() {
        val prism = QoreAppearance(glassDispersion = 0.075f)
        assertEquals(0.075f, QoreGlassPolicy.opticalConfig(prism, lowQuality = false).dispersion, 0.0001f)
        assertEquals(0f, QoreGlassPolicy.opticalConfig(prism, lowQuality = true).dispersion, 0f)
        assertEquals(0f, QoreGlassPolicy.opticalConfig(prism.copy(profile = "economy"), lowQuality = false).dispersion, 0f)
    }

    @Test fun legibleTintAlphaGuaranteesContrastAcrossAllAreas() {
        assertEquals(0.15f, QoreGlassPolicy.legibleTintAlpha(0.15f, QoreGlassArea.Bars), 0.001f)
        assertEquals(0.08f, QoreGlassPolicy.legibleTintAlpha(0.05f, QoreGlassArea.Player), 0.001f)
        assertEquals(0.18f, QoreGlassPolicy.legibleTintAlpha(0.10f, QoreGlassArea.Cards), 0.001f)
        assertEquals(0.26f, QoreGlassPolicy.legibleTintAlpha(0.10f, QoreGlassArea.Overlays), 0.001f)
        assertEquals(0.26f, QoreGlassPolicy.legibleTintAlpha(Float.NaN, QoreGlassArea.Overlays), 0.001f)
    }

    @Test fun moduleGlobalAllowedHonorsScopeAndPerAreaUniforms() {
        val global = sampleModuleGlass(wholeApp = true)
        val barsOnly = sampleModuleGlass(wholeApp = false)
        val selective = sampleModuleGlass(
            wholeApp = true,
            uniforms = mapOf("areaCards" to 0f, "areaOverlays" to 1f, "areaPlayer" to 1f),
        )
        val masterOff = sampleModuleGlass(wholeApp = true, uniforms = mapOf("globalGlass" to 0f))

        assertTrue(QoreGlassPolicy.moduleGlobalAllowed(global, QoreGlassArea.Overlays))
        assertTrue(QoreGlassPolicy.moduleGlobalAllowed(barsOnly, QoreGlassArea.Bars))
        assertFalse(QoreGlassPolicy.moduleGlobalAllowed(barsOnly, QoreGlassArea.Overlays))
        assertFalse(QoreGlassPolicy.moduleGlobalAllowed(selective, QoreGlassArea.Cards))
        assertTrue(QoreGlassPolicy.moduleGlobalAllowed(selective, QoreGlassArea.Overlays))
        assertTrue(QoreGlassPolicy.moduleGlobalAllowed(masterOff, QoreGlassArea.Bars))
        assertFalse(QoreGlassPolicy.moduleGlobalAllowed(masterOff, QoreGlassArea.Player))
    }

    @Test fun areaEnabledHonorsPerAreaTogglesAndThermalEconomyGuard() {
        val selective = QoreAppearance(glassCards = false, glassOverlays = true)
        assertFalse(QoreGlassPolicy.areaEnabled(selective, QoreGlassArea.Cards, respectGlobal = true, lookOverride = false))
        assertTrue(QoreGlassPolicy.areaEnabled(selective, QoreGlassArea.Overlays, respectGlobal = true, lookOverride = false))
        assertTrue(
            QoreGlassPolicy.areaEnabled(
                selective.copy(glassEnabled = false),
                QoreGlassArea.Cards,
                respectGlobal = true,
                lookOverride = false,
                moduleGlobal = true,
            ),
        )
        assertFalse(
            QoreGlassPolicy.areaEnabled(
                selective.copy(profile = "economy"),
                QoreGlassArea.Cards,
                respectGlobal = true,
                lookOverride = false,
                moduleGlobal = true,
            ),
        )
    }

    @Test fun adaptedModuleGlassPreservesOpticalSettingsWhileEnforcingAreaReadability() {
        val raw = sampleModuleGlass()
        val overlay = QoreGlassPolicy.adaptedModuleGlass(raw, QoreGlassArea.Overlays, lowQuality = false)
        val cardLow = QoreGlassPolicy.adaptedModuleGlass(raw, QoreGlassArea.Cards, lowQuality = true)

        assertFalse(overlay.drawsPill)
        assertTrue(overlay.blurDp >= 10f)
        assertTrue((overlay.uniforms["tintAlpha"] ?: 0f) >= 0.26f)
        assertEquals(0.04f, overlay.uniforms["dispersion"] ?: -1f, 0.0001f)
        assertEquals(13f, cardLow.uniforms["depth"] ?: -1f, 0.01f)
        assertEquals(0f, cardLow.uniforms["dispersion"] ?: -1f, 0f)
    }

    @Test fun uniformMapMatchesShaderContract() {
        val map = QoreOpticalConfig().toUniformMap()
        assertEquals(24, map.size)
        val transpiled = AgslTranspiler.transpile(QoreBackdropGlassSource)
        assertNotNull(transpiled)
        for (key in map.keys) {
            assertTrue("Missing uniform $key in QoreBackdropGlassSource", key in transpiled!!.declaredUniforms)
        }
    }

    @Test fun builtInOpticalShadersPassSandboxAndTranspileToGles3() {
        assertNull(ShaderSecurityGuard.validate(QoreBackdropGlassSource))
        assertNull(ShaderSecurityGuard.validate(QoreSurfaceMaterialSource))

        val backdrop = AgslTranspiler.transpile(QoreBackdropGlassSource)
        assertNotNull(backdrop)
        assertEquals(listOf("content"), backdrop!!.shaderInputs)
        assertTrue(backdrop.glsl.contains("#version 300 es"))

        val card = AgslTranspiler.transpile(QoreSurfaceMaterialSource)
        assertNotNull(card)
        assertTrue(card!!.shaderInputs.isEmpty())
    }

    @Test fun skinParserParsesGlobalAndBarsOnlyGlassScope() {
        val globalJson = Json.parseToJsonElement("""{"shader":"glass.agsl","blur":3.5,"margin":4,"scope":"app"}""")
        val defaultJson = Json.parseToJsonElement("""{"shader":"glass.agsl","blur":3.5,"margin":4}""")
        val barsJson = Json.parseToJsonElement("""{"shader":"glass.agsl","blur":3.5,"margin":4,"scope":"bars"}""")
        val dir = File(".")

        val globalSkin = SkinParser.parse("m1", "Global", null, null, null, dir, null, glass = globalJson)
        val defaultSkin = SkinParser.parse("m2", "Default", null, null, null, dir, null, glass = defaultJson)
        val barsSkin = SkinParser.parse("m3", "Bars", null, null, null, dir, null, glass = barsJson)

        assertTrue(globalSkin?.glass?.wholeApp == true)
        assertTrue(defaultSkin?.glass?.wholeApp == true)
        assertFalse(barsSkin?.glass?.wholeApp ?: true)
    }
    @Test fun nestedWellsKeepSelectedControlsDistinctAcrossProfiles() {
        for (appearance in listOf(QoreAppearance(profile = "balanced"),
            QoreAppearance(profile = "immersive"), QoreAppearance(profile = "economy"),
            QoreAppearance(mode = "amoled"))) {
            val normal = QoreGlassPolicy.nestedWellAlpha(appearance, false)
            val selected = QoreGlassPolicy.nestedWellAlpha(appearance, true)
            assertTrue(normal in 0f..0.2f)
            assertTrue(selected in 0f..0.2f)
            assertTrue(selected > normal)
        }
    }

    @Test fun nestedWellEconomyAndAmoledRemainDistinct() {
        assertEquals(0.09f, QoreGlassPolicy.nestedWellAlpha(QoreAppearance(profile = "economy"), false), 0.001f)
        assertEquals(0.06f, QoreGlassPolicy.nestedWellAlpha(QoreAppearance(mode = "amoled"), false), 0.001f)
        assertEquals(0.16f, QoreGlassPolicy.nestedWellAlpha(QoreAppearance(profile = "immersive"), true), 0.001f)
    }
    @Test fun previousDefaultOffRecoversTabLensButNewExplicitChoiceWins() {
        assertEquals("always", recoveredPillMode("off"))
        assertEquals("always", recoveredPillMode("always"))
        assertEquals("pressed", recoveredPillMode("pressed"))
        assertEquals("off", recoveredPillMode("off", "off"))
        assertEquals("always", recoveredPillMode("pressed", "always"))
        assertEquals("pressed", recoveredPillMode("off", "pressed"))
    }

    @Test fun cardsUseRealSharedBackdropOnlyWhenAvailableAndAllowed() {
        val a = QoreAppearance()
        fun eligible(value: QoreAppearance = a, ready: Boolean = true,
                     visible: Boolean = true, off: Boolean = false, module: Boolean = false,
                     api: Int = 33) = QoreGlassPolicy.sharedCardLens(value, ready, visible, off, module, api)
        assertTrue(eligible())
        assertTrue(eligible(a.copy(glassStyle = "clear")))
        assertFalse(eligible(ready = false))
        assertFalse(eligible(visible = false))
        assertFalse(eligible(off = true))
        assertFalse(eligible(module = true))
        assertFalse(eligible(api = 32))
        assertFalse(eligible(a.copy(profile = "economy")))
        assertFalse(eligible(a.copy(mode = "amoled")))
        assertFalse(eligible(a.copy(glassStyle = "frosted")))
        assertFalse(eligible(a.copy(glassStyle = "classic")))
        assertFalse(eligible(a.copy(glassBlur = false)))
    }

    @Test fun cardGpuRegionHasExplicitSizeBudgetAndLegacyChromeKeepsOwnTint() {
        assertTrue(QoreGlassPolicy.cardLensRegionAllowed(1080, 180, 22, 3f))
        assertFalse(QoreGlassPolicy.cardLensRegionAllowed(1080, 1200, 22, 3f))
        assertFalse(QoreGlassPolicy.cardLensRegionAllowed(Int.MAX_VALUE, 600, 22, 3f))
        assertFalse(QoreGlassPolicy.cardLensRegionAllowed(0, 180, 22, 3f))
        val a = QoreAppearance()
        assertTrue(QoreGlassPolicy.recoveryChromeTint(a, true) < .35f)
        assertEquals(QoreGlassPolicy.chromeTint(a), QoreGlassPolicy.recoveryChromeTint(a, false), 0f)
        assertTrue(QoreGlassPolicy.recoveryScrimAlpha(true) < .6f)
        assertEquals(1f, QoreGlassPolicy.recoveryScrimAlpha(false), 0f)
    }

    @Test fun exactVitroCompatibilityRetainsCoverageAndRejectsUnverifiedOrDisabledSources() {
        val original = sampleModuleGlass(uniforms = mapOf("pillGlass" to 0f, "areaCards" to 0f, "tintAlpha" to .30f))
        val a = QoreAppearance()
        val recovered = QoreGlassPolicy.recoveredVitro(original, a, verified = true, api = 33)
        assertEquals(2f, recovered.uniforms["pillGlass"]!!, 0f)
        assertEquals(20f, recovered.uniforms["depth"]!!, 0f)
        assertEquals(.30f, recovered.uniforms["tintAlpha"]!!, 0f)
        assertFalse(QoreGlassPolicy.moduleGlobalAllowed(recovered, QoreGlassArea.Cards))
        assertTrue(QoreGlassPolicy.recoveredVitro(original, a, false, 33) === original)
        assertTrue(QoreGlassPolicy.recoveredVitro(original, a.copy(profile = "economy"), true, 33) === original)
        assertTrue(QoreGlassPolicy.recoveredVitro(original, a, true, 32) === original)
        assertFalse(QoreGlassPolicy.isOriginalVitro(original)) // source is not the pinned archive
    }

    @Test fun restored341BackdropShaderRemainsCleanWithoutCloudyShade() {
        assertFalse(QoreBackdropGlassSource.contains("shoulderShade"))
        assertFalse(QoreBackdropGlassSource.contains("controlLuma"))
        assertNull(ShaderSecurityGuard.validate(QoreBackdropGlassSource))
    }

    @Test fun glassTintSliderScalesDarkTintFromCrystalClearToDeep() {
        val clearTint = QoreAppearance(glassTint = 0f)
        val defaultTint = QoreAppearance(glassTint = QoreDefaultGlassTint)
        val deepTint = QoreAppearance(glassTint = 1f)
        for (area in QoreGlassArea.entries) {
            val low = QoreGlassPolicy.nativeLensTint(clearTint, area)
            val mid = QoreGlassPolicy.nativeLensTint(defaultTint, area)
            val high = QoreGlassPolicy.nativeLensTint(deepTint, area)
            assertTrue("Expected low < mid for $area ($low vs $mid)", low < mid)
            assertTrue("Expected mid < high for $area ($mid vs $high)", mid < high)
        }
        assertTrue(QoreSurfaceMaterialSource.contains("clamp(tintAlpha, 0.16, 0.96)"))
        assertTrue(QoreSurfaceMaterialSource.contains("topSheen"))
        assertNull(ShaderSecurityGuard.validate(QoreSurfaceMaterialSource))
    }

}
