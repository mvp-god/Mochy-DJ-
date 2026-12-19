package com.mochyy.mochymusic.crossmix

/** No optional inference during heat, battery saver or unsupported profiles. */
internal object NeuralThermalPolicy {
    data class Budget(val threads: Int, val windowSeconds: Int, val tail: Boolean) {
        val allowed get() = threads > 0
    }
    // Android statuses: 0 none; 1 light; 2 moderate; 3 severe.
    // Profiles: saver, balanced, performance, automatic.
    fun evaluate(thermal: Int, saver: Boolean, profile: Int): Budget = when {
        saver || thermal !in 0..1 -> Budget(0, 0, false)
        thermal == 1 || profile == 0 -> Budget(1, 12, false)
        profile == 2 -> Budget(2, 18, true)
        else -> Budget(1, 18, true)
    }
}
