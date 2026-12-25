package com.mochyy.mochymusic.crossmix

import kotlin.math.max

/**
 * Experimental shadow-only scoring interface for Qore Neural Guide (24 -> 32 -> 12 dense MLP,
 * 1,196 float32 parameters = 4,784 bytes, pure Kotlin matrix multiply, zero ONNX/LiteRT runtime).
 *
 * Per 3.5.1 specification (A6): disabled by default because no authorized trained weights
 * exist yet. Never invents weights, never governs transport/DSP/volume, and never overrides
 * rule-based DJ Brain eligibility.
 */
internal object CrossmixNeuralGuide {
    const val InputDim = 24
    const val HiddenDim = 32
    const val OutputDim = 12
    const val TotalFloatParams = (InputDim * HiddenDim + HiddenDim) + (HiddenDim * OutputDim + OutputDim) // 1196
    const val TotalBytesFp32 = TotalFloatParams * 4 // 4784

    enum class Status { SHADOW_DISABLED_NO_TRAINED_MODEL, SHADOW_EVAL_ONLY }

    data class Weights(
        val w1: FloatArray, // 24 * 32 = 768
        val b1: FloatArray, // 32
        val w2: FloatArray, // 32 * 12 = 384
        val b2: FloatArray, // 12
    ) {
        fun isValid(): Boolean =
            w1.size == InputDim * HiddenDim &&
                b1.size == HiddenDim &&
                w2.size == HiddenDim * OutputDim &&
                b2.size == OutputDim
    }

    val status: Status = Status.SHADOW_DISABLED_NO_TRAINED_MODEL

    /** Pure Kotlin dense forward pass (runs outside PCM thread, once per pair when weights exist). */
    fun scoreShadow(features: FloatArray, weights: Weights?): FloatArray? {
        if (weights == null || !weights.isValid() || features.size != InputDim) return null
        val hidden = FloatArray(HiddenDim)
        for (h in 0 until HiddenDim) {
            var acc = weights.b1[h]
            val row = h * InputDim
            for (i in 0 until InputDim) {
                val x = features[i]
                if (x.isFinite()) acc += x * weights.w1[row + i]
            }
            hidden[h] = max(0f, acc)
        }
        val out = FloatArray(OutputDim)
        for (o in 0 until OutputDim) {
            var acc = weights.b2[o]
            val row = o * HiddenDim
            for (h in 0 until HiddenDim) {
                acc += hidden[h] * weights.w2[row + h]
            }
            out[o] = if (acc.isFinite()) acc else 0f
        }
        return out
    }
}
