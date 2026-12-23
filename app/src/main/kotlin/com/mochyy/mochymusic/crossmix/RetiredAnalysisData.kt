package com.mochyy.mochymusic.crossmix

import android.content.Context
import java.io.File

/** Migration for data owned only by the retired model feature. Never delete native analysis, audio or Lyra files. */
internal object RetiredAnalysisData {
    fun clean(context: Context) {
        fun removePrivateChild(parent: File, name: String) {
            val target = File(parent, name)
            if (target.exists() && target.canonicalFile.parentFile == parent.canonicalFile) {
                check(target.deleteRecursively()) { "retired data cleanup incomplete" }
            }
        }
        removePrivateChild(context.filesDir, "neural-mix-v1")
        removePrivateChild(context.cacheDir, "neural-evidence-v1")
        removePrivateChild(context.cacheDir, "neural-ipc-v1")
        // Remove the old preference file as well; future versions will never recreate its schema.
        context.deleteSharedPreferences("mochi_neural_mix_v1")
    }
}
