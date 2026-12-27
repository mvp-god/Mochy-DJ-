package com.mochyy.mochymusic.playback.audio

import java.io.File
import org.junit.rules.ExternalResource

internal class QoreCustomBankFixture : ExternalResource() {
    override fun before() {
        val root = listOf(File("src/main/assets"), File("app/src/main/assets"))
            .first { it.resolve("dj_qore/sfx/base.wav").isFile }
        CrossmixDjDrops.installAssetLoader { root.resolve(it).takeIf(File::isFile)?.readBytes() }
    }

    override fun after() {
        CrossmixDjDrops.installAssetLoader(null)
    }
}
