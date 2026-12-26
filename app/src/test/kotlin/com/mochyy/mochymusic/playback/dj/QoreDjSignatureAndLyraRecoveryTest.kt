package com.mochyy.mochymusic.playback.dj

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.mochyy.mochymusic.crossmix.CrossmixPerformanceRotation
import com.mochyy.mochymusic.crossmix.CrossmixPlanner
import com.mochyy.mochymusic.crossmix.CrossmixProfile
import com.mochyy.mochymusic.crossmix.CrossmixSettings
import com.mochyy.mochymusic.crossmix.CrossmixTrackInput
import com.mochyy.mochymusic.crossmix.QoreDjMixerSettings
import com.mochyy.mochymusic.crossmix.QoreDjPreviewMode
import com.mochyy.mochymusic.playback.audio.CrossmixDjDrops
import com.mochyy.mochymusic.playback.audio.CrossmixMasterBalance
import com.mochyy.mochymusic.playback.audio.CrossmixTransitionAudioProcessor
import com.mochyy.mochymusic.playback.queues.PlaybackWorkBudget
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * HiQore Music 3.5.6 regression suite covering P02–P06:
 * - P02: 24 original WAV PCM16 Signature SFX assets, manifest/budget/spectral variety, decoder & fallback
 * - P03: Bag-without-replacement weighted selection, immediate non-grid variety, -1 dBFS master limiter
 * - P04: LIGHT-thermal prioritized playback work vs MODERATE/SEVERE/saver/low-memory protection
 * - P05: Fish 5s/14s/25s adaptive latency budget, unified 12s cloud pre-stage, explicit >=1.5s resume
 * - P06: Punctual DJ QORE Clock Only during active FX, adaptive pre-stage lead, strict minute expiry
 */
class QoreDjSignatureAndLyraRecoveryTest {

    @After
    fun tearDown() {
        CrossmixDjDrops.installAssetLoader(null)
    }

    private fun locateAssetsDir(): File? {
        val candidates = listOf(
            File("src/main/assets"),
            File("app/src/main/assets"),
        )
        return candidates.firstOrNull { File(it, "dj_qore/sfx/manifest.json").isFile }
    }

    @Test
    fun p02_all24OriginalWavAssetsExistDecodeCleanlyWithin6MiBAndHaveTrueSpectralVariety() {
        val assetsRoot = locateAssetsDir()
        assertNotNull("assets/dj_qore/sfx/manifest.json must exist in module assets", assetsRoot)
        val root = assetsRoot!!
        val sfxDir = File(root, "dj_qore/sfx")
        assertTrue(File(sfxDir, "manifest.json").isFile)

        var totalBytes = 0L
        val centroids = mutableListOf<Double>()
        val durationsMs = mutableListOf<Int>()
        for (preset in CrossmixDjDrops.bank) {
            val wav = File(sfxDir, "${preset.id}.wav")
            assertTrue("Missing WAV asset for ${preset.id}", wav.isFile)
            val bytes = wav.readBytes()
            totalBytes += bytes.size
            val pcm48 = CrossmixDjDrops.decodeWavMono16(bytes, 48_000)
            assertNotNull("Failed to decode ${preset.id}.wav at 48kHz", pcm48)
            val arr = pcm48!!
            assertTrue("${preset.id} too short (${arr.size})", arr.size >= 14_400) // >= 0.3s
            val peak = arr.maxOf { abs(it) }
            val activeRms = CrossmixMasterBalance.activeWindowRms(arr, threshold = 0.01f)
            assertTrue("${preset.id} peak=$peak must be <= 0.60", peak <= 0.60f)
            assertTrue("${preset.id} activeRms=$activeRms must be in 0.06..0.35", activeRms in 0.06f..0.35f)
            // Verify 44.1 kHz resampling works cleanly
            val pcm44 = CrossmixDjDrops.decodeWavMono16(bytes, 44_100)
            assertNotNull(pcm44)
            assertTrue(abs(pcm44!!.size - (arr.size * 44_100L / 48_000L)) <= 4)

            // Zero-crossing spectral centroid approximation proves genuine timbre spread
            var zc = 0
            for (i in 1 until arr.size) {
                if ((arr[i - 1] <= 0f && arr[i] > 0f) || (arr[i - 1] >= 0f && arr[i] < 0f)) zc++
            }
            centroids += (zc.toDouble() / (2.0 * arr.size)) * 48_000.0
            durationsMs += (arr.size * 1000L / 48_000L).toInt()
        }
        assertTrue("Total bank size $totalBytes must be <= 6 MiB", totalBytes <= 6L * 1024L * 1024L)
        val spreadHz = (centroids.maxOrNull() ?: 0.0) - (centroids.minOrNull() ?: 0.0)
        assertTrue("Bank must have wide spectral variety (spread=${spreadHz.toInt()} Hz >= 3000 Hz)", spreadHz >= 3_000.0)
        assertTrue("Bank must have varied durations", durationsMs.distinct().size >= 10)
    }

    @Test
    fun p02_loadPcmUsesWavAssetWhenMountedAndFallsBackToSynthWhenUnmounted() {
        val assetsRoot = requireNotNull(locateAssetsDir())
        val preset = CrossmixDjDrops.bank.first { it.id == "club_airhorn_triple" }
        CrossmixDjDrops.installAssetLoader(null)
        val synthPcm = CrossmixDjDrops.loadPcm(preset, 48_000)

        CrossmixDjDrops.installAssetLoader { rel -> File(assetsRoot, rel).takeIf { it.isFile }?.readBytes() }
        val wavPcm = CrossmixDjDrops.loadPcm(preset, 48_000)
        assertTrue(wavPcm.isNotEmpty() && synthPcm.isNotEmpty())
        assertFalse("Mounted WAV asset must differ from procedural fallback", wavPcm.contentEquals(synthPcm))
    }

    @Test
    fun p02_wavBackedDropRendersThroughProcessorUnderMinus1DbfsMasterLimiter() {
        val assetsRoot = requireNotNull(locateAssetsDir())
        CrossmixDjDrops.installAssetLoader { rel -> File(assetsRoot, rel).takeIf { it.isFile }?.readBytes() }
        val proc = CrossmixTransitionAudioProcessor().apply {
            configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
            flush()
        }
        proc.mixerSettings = QoreDjMixerSettings(dropTrimDb = 10f, autoBalance = true)
        assertTrue(proc.schedulePreview(1L, "club_airhorn_triple", mode = QoreDjPreviewMode.OVER_MUSIC))
        var maxPeak = 0f
        for (b in 0 until 40) {
            val buf = ByteBuffer.allocateDirect(2048 * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until 2048) {
                val s = (sin(2.0 * PI * 220.0 * (b * 2048 + i) / 48_000.0) * 0.45 * 32767.0).toInt().toShort()
                buf.putShort(s); buf.putShort(s)
            }
            buf.flip()
            proc.queueInput(buf)
            val out = proc.getOutput()
            while (out.remaining() >= 2) {
                maxPeak = maxOf(maxPeak, abs(out.short / 32768f))
            }
        }
        assertTrue("WAV drop activeRms must be clearly audible (${proc.previewBusTelemetry().activeRms})", proc.previewBusTelemetry().activeRms > 0.08f)
        assertTrue("Master peak $maxPeak must stay <= 0.892 (-1 dBFS limiter)", maxPeak <= 0.892f)
    }

    @Test
    fun p03_weightedDropSelectionExhaustsPoolWithoutImmediateRepeat() {
        val picked = mutableListOf<String>()
        for (i in 0 until 5) {
            val next = CrossmixDjDrops.selectWeightedPreset(
                family = CrossmixDjDrops.Family.CLUB,
                recentIds = picked,
                energy = 0.85f,
                vocalBusy = false,
                seed = i * 7 + 3,
            )
            assertFalse("Must not repeat ${next.id} before pool exhausted", next.id in picked)
            picked += next.id
        }
        assertEquals(5, picked.distinct().size)
    }

    @Test
    fun p03_noPlanDeliversImmediateNonGridVarietyWithoutThreeIdenticalMixesFirst() {
        val rotation = CrossmixPerformanceRotation()
        val settings = CrossmixSettings(profile = CrossmixProfile.Performance, alwaysMix = true)
        val a = CrossmixTrackInput("a", 200_000L, null, null)
        val b = CrossmixTrackInput("b", 200_000L, null, null)
        val styles = List(6) {
            val plan = CrossmixPlanner.plan(a, b, settings, rotation.snapshot())
            rotation.record(plan.style)
            plan.style
        }
        assertTrue("First 6 unmeasured mixes must have >= 4 distinct styles, got ${styles.distinct()}", styles.distinct().size >= 4)
        assertTrue("All alwaysMix plans must blend both decks", styles.all { it.blendsBoth })
        assertTrue("No consecutive repeats", styles.zipWithNext().none { it.first == it.second })
    }

    @Test
    fun p03_masterLimitStrictlyHonorsMinus1DbfsCeiling() {
        for (input in listOf(0.95f, 1.5f, 3.0f, 10.0f, -10.0f)) {
            val out = CrossmixMasterBalance.masterLimit(input)
            assertTrue("masterLimit($input)=$out must be <= 0.89125", abs(out) <= 0.89125f)
        }
    }

    @Test
    fun p04_priorityPlaybackWorkAllowedAtAdvisoryLightBlockedAtModerateSevereSaverOrLowMem() {
        val lightAdvisory = PlaybackWorkBudget.Pressure(
            rawThermal = 0, effectiveThermal = 1, saver = false,
            headroom = 0.5f, batteryCelsius = 39.6f, batteryRiseCelsius = 0.2f, advisoryLight = true,
        )
        assertTrue("Advisory LIGHT with raw=0 and healthy RAM must allow priority work",
            PlaybackWorkBudget.priorityPlaybackWorkAllowed(lightAdvisory, memorySafe = true))
        assertFalse("Speculative audioPrefetch remains disabled at LIGHT",
            PlaybackWorkBudget.policy(1, false).audioPrefetch)
        assertFalse("Low memory must block priority work",
            PlaybackWorkBudget.priorityPlaybackWorkAllowed(lightAdvisory, memorySafe = false))
        assertFalse("Battery saver must block priority work",
            PlaybackWorkBudget.priorityPlaybackWorkAllowed(lightAdvisory.copy(saver = true), memorySafe = true))
        assertFalse("MODERATE effective thermal must block priority work",
            PlaybackWorkBudget.priorityPlaybackWorkAllowed(lightAdvisory.copy(effectiveThermal = 2), memorySafe = true))
        assertFalse("SEVERE raw thermal must block priority work",
            PlaybackWorkBudget.priorityPlaybackWorkAllowed(lightAdvisory.copy(rawThermal = 3, effectiveThermal = 3), memorySafe = true))
    }

    @Test
    fun p05_adaptiveFishLatencyBudgetCovers5s14sAnd25sSamples() {
        assertEquals(25_000L, FmSessionSyncPolicy.adaptiveLatencyBudgetMs(emptyList()))
        assertEquals(25_000L, FmSessionSyncPolicy.adaptiveLatencyBudgetMs(listOf(5_000L)))
        assertTrue("14s Fish sample must yield >= 24s budget",
            FmSessionSyncPolicy.adaptiveLatencyBudgetMs(listOf(5_000L, 13_684L, 14_200L)) >= 25_000L)
        assertEquals(35_000L, FmSessionSyncPolicy.adaptiveLatencyBudgetMs(listOf(14_000L, 25_000L, 28_000L)))
        assertTrue("Progressive ready timeout must exceed 13.7s sample",
            FmSessionSyncPolicy.FishProgressiveReadyTimeoutMs >= 25_000L)
    }

    @Test
    fun p05_unifiedCloudStageGateAllows12sTo60sUnderPriorityBudget() {
        assertTrue(FmSessionSyncPolicy.mayStageCloudSong("auto", 12_000L, priorityBudgetAllowed = true, unmetered = true))
        assertTrue(FmSessionSyncPolicy.mayStageCloudSong("auto", 45_000L, priorityBudgetAllowed = true, unmetered = true))
        assertFalse(FmSessionSyncPolicy.mayStageCloudSong("auto", 8_000L, priorityBudgetAllowed = true, unmetered = true))
        assertFalse(FmSessionSyncPolicy.mayStageCloudSong("auto", 45_000L, priorityBudgetAllowed = false, unmetered = true))
        assertFalse(FmSessionSyncPolicy.mayStageCloudSong("auto", 45_000L, priorityBudgetAllowed = true, unmetered = false))
        assertFalse(FmSessionSyncPolicy.mayStageCloudSong("local", 45_000L, priorityBudgetAllowed = true, unmetered = true))
    }

    @Test
    fun p05_explicitUserPauseResumeRestoredAt1500msWhileShortDipsStaySilent() {
        assertFalse("Sub-1.5s dip stays silent even if explicit",
            FmSessionSyncPolicy.shouldTriggerResumeReply(1_200L, sameEntry = true, crossDay = false, taskRemovedWhileIdle = false, explicitUserPause = true))
        assertTrue("Explicit 2s user pause triggers contextual resume",
            FmSessionSyncPolicy.shouldTriggerResumeReply(2_000L, sameEntry = true, crossDay = false, taskRemovedWhileIdle = false, explicitUserPause = true))
        assertTrue("Cross-day return triggers contextual resume",
            FmSessionSyncPolicy.shouldTriggerResumeReply(500L, sameEntry = true, crossDay = true, taskRemovedWhileIdle = false, explicitUserPause = true))
        assertFalse("Different track never triggers same-entry resume",
            FmSessionSyncPolicy.shouldTriggerResumeReply(5_000L, sameEntry = false, crossDay = true, taskRemovedWhileIdle = true, explicitUserPause = true))
    }

    @Test
    fun p06_djQoreClockOnlyPermitsHourDuringActiveFxAndBlocksSongs() {
        val session = FmVoiceSession(LyraReplyQueue())
        session.setLive(true) {}
        assertTrue("HOUR must be permitted in DJ QORE even when fxBusy == true",
            session.permits(listOf(FmIntervention.HOUR), enabled = true, clockEnabled = true, fxBusy = true))
        assertFalse("HOUR blocked when Lyra disabled",
            session.permits(listOf(FmIntervention.HOUR), enabled = false, clockEnabled = true, fxBusy = false))
        assertFalse("HOUR blocked when clock switch disabled",
            session.permits(listOf(FmIntervention.HOUR), enabled = true, clockEnabled = false, fxBusy = false))
        assertFalse("SONG never permitted in DJ QORE",
            session.permits(listOf(FmIntervention.SONG), enabled = true, clockEnabled = true, fxBusy = false))
        assertFalse("GREETING never permitted in DJ QORE",
            session.permits(listOf(FmIntervention.GREETING), enabled = true, clockEnabled = true, fxBusy = false))
    }

    @Test
    fun p06_djClockIgnoresOnlyNaturalTransitionBlockAndSurvivesOnlyNaturalPromotion() {
        assertEquals(null, FmClockOnlyPolicy.effectiveBlock(true, "Esperando transición"))
        assertEquals("Esperando transición", FmClockOnlyPolicy.effectiveBlock(false, "Esperando transición"))
        for (reason in listOf("Llamada activa", "Salida silenciada", "Foco de audio no disponible", "Salida remota (Cast)")) {
            assertEquals(reason, FmClockOnlyPolicy.effectiveBlock(true, reason))
        }
        assertTrue(FmClockOnlyPolicy.preservesNaturalHandoff(true, true, "next", false))
        assertFalse(FmClockOnlyPolicy.preservesNaturalHandoff(true, true, null, false))
        assertFalse(FmClockOnlyPolicy.preservesNaturalHandoff(true, true, "next", true))
        assertFalse(FmClockOnlyPolicy.preservesNaturalHandoff(true, false, "next", false))
        assertFalse(FmClockOnlyPolicy.preservesNaturalHandoff(false, true, "next", false))
    }

    @Test
    fun p03_sessionAccentsRemainEligibleWithoutLocalOrIncomingGrid() {
        assertTrue(CrossmixDjDrops.sessionAccentDue(28_000L, 180_000L, 26_000L, false))
        assertFalse(CrossmixDjDrops.sessionAccentDue(28_000L, 180_000L, 26_000L, true))
        assertTrue(CrossmixDjDrops.sessionAccentDue(50_000L, 180_000L, 46_000L, true))
        assertFalse(CrossmixDjDrops.sessionAccentDue(8_000L, 180_000L, 60_000L, false))
        assertFalse(CrossmixDjDrops.sessionAccentDue(175_000L, 180_000L, 60_000L, false))
        assertFalse(CrossmixDjDrops.sessionAccentDue(30_000L, 180_000L, 5_000L, false))
    }

    @Test
    fun p03_exhaustedNoGridFamilyNeverFallsBackToGridDependentDrop() {
        val family = CrossmixDjDrops.Family.LATIN
        val compatible = CrossmixDjDrops.bank.filter { it.family == family && !it.requiresGrid }
        val heard = compatible.map { it.id }
        repeat(30) { seed ->
            val selected = CrossmixDjDrops.selectWeightedPreset(family, heard, 0.85f, false, seed, false)
            assertTrue(selected.id in heard)
            assertFalse(selected.requiresGrid)
        }
    }

    @Test
    fun p06_adaptiveClockPrestageLeadAndStrictMinuteExpiry() {
        val leadDefault = LyraTimeSync.adaptiveClockPrestageLeadMs(emptyList(), djMode = true)
        assertTrue("DJ QORE clock pre-stage lead ($leadDefault) must be >= 30s", leadDefault >= 30_000L)
        val leadSlowFish = LyraTimeSync.adaptiveClockPrestageLeadMs(listOf(25_000L), djMode = true)
        assertTrue("25s Fish sample must push pre-stage lead >= 35s ($leadSlowFish)", leadSlowFish >= 35_000L)

        val slot0600 = 1_700_000_040_000L // exact minute boundary
        assertTrue("06:00:00 is valid", LyraTimeSync.isSlotValidForDjClock(slot0600, slot0600))
        assertTrue("06:00:59 is valid", LyraTimeSync.isSlotValidForDjClock(slot0600, slot0600 + 59_999L))
        assertFalse("06:01:00 is expired — never speak stale 06:00", LyraTimeSync.isSlotValidForDjClock(slot0600, slot0600 + 60_000L))
        assertFalse("Before 06:00:00 is not yet valid", LyraTimeSync.isSlotValidForDjClock(slot0600, slot0600 - 1L))
    }

    @Test
    fun p05_fishHttpTimeoutsSupportAdaptiveStagingAndProgressiveReady() {
        assertTrue(
            "Normal Fish read timeout must cover 28s progressive ready",
            FmSessionSyncPolicy.FishNormalReadTimeoutSec * 1_000L >= FmSessionSyncPolicy.FishProgressiveReadyTimeoutMs,
        )
        assertTrue(
            "Optional Fish read timeout must cover 25s+ adaptive staging",
            FmSessionSyncPolicy.FishOptionalReadTimeoutSec * 1_000L >= FmSessionSyncPolicy.FishMinStageTimeoutMs,
        )
        assertTrue(
            "Optional Fish call timeout must cover 35s adaptive ceiling",
            FmSessionSyncPolicy.FishOptionalCallTimeoutSec * 1_000L >= FmSessionSyncPolicy.FishMaxStageTimeoutMs,
        )
    }
}
