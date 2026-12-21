package com.mochyy.mochymusic.crossmix

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Process
import java.io.*

/** Private, bounded file protocol: avoid large Binder parcels and retain no audio after the job. */
internal object NeuralWire {
    const val Request = 1
    const val Reply = 2
    const val Progress = 3
    const val Cancel = 4
    const val Success = 0
    const val Skipped = 1
    const val Failed = 2
    private const val MaxRequestBytes = 16L * 1024 * 1024
    fun workerProcess(context: Context): Boolean {
        val name = if (Build.VERSION.SDK_INT >= 28) Application.getProcessName() else
            runCatching {
                context.getSystemService(ActivityManager::class.java)?.runningAppProcesses
                    ?.firstOrNull { it.pid == Process.myPid() }?.processName
                    ?: File("/proc/self/cmdline").readText().substringBefore('\u0000')
            }.getOrNull()
        return name == context.packageName + ":neural_analysis"
    }
    private fun directory(context: Context) = File(context.cacheDir, "neural-ipc-v1").also { it.mkdirs() }
    private fun check(token: String) { require(token.matches(Regex("[a-f0-9-]{36}"))) }
    fun request(context: Context, token: String): File { check(token); return File(directory(context), "$token.input") }
    fun response(context: Context, token: String): File { check(token); return File(directory(context), "$token.output") }
    fun cleanOld(context: Context) {
        val cutoff = System.currentTimeMillis() - 10 * 60_000L
        directory(context).listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
    }

    data class Work(val windows: List<NeuralPcmCapture.Window>, val complete: Boolean,
                    val budget: NeuralThermalPolicy.Budget)

    fun writeRequest(file: File, work: Work) {
        require(work.windows.size in 1..2 && work.budget.allowed)
        DataOutputStream(BufferedOutputStream(file.outputStream())).use { out ->
            out.writeInt(1); out.writeBoolean(work.complete)
            out.writeInt(work.budget.threads); out.writeInt(work.budget.windowSeconds); out.writeBoolean(work.budget.tail)
            out.writeInt(work.windows.size)
            for (w in work.windows) {
                require(validWindow(w.startMs, w.rate, w.stereo.size, work.budget.windowSeconds))
                out.writeLong(w.startMs); out.writeInt(w.rate); out.writeInt(w.stereo.size)
                w.stereo.forEach { out.writeShort(it.toInt()) }
            }
        }
        require(file.length() in 1..MaxRequestBytes)
    }

    fun validWindow(start: Long, rate: Int, samples: Int, seconds: Int): Boolean =
        start >= 0L && rate in 22050..96000 && seconds in 8..18 &&
            samples > 0 && samples % 2 == 0 && samples <= rate * seconds * 2

    fun readRequest(file: File): Work {
        require(file.isFile && file.length() in 1..MaxRequestBytes)
        DataInputStream(BufferedInputStream(file.inputStream())).use { input ->
            require(input.readInt() == 1)
            val complete = input.readBoolean()
            val threads = input.readInt(); val seconds = input.readInt(); val tail = input.readBoolean()
            require(threads == 1 && seconds in 8..18)
            val count = input.readInt(); require(count in 1..2 && (count == 1 || tail))
            val windows = List(count) {
                val start = input.readLong(); val rate = input.readInt(); val n = input.readInt()
                require(validWindow(start, rate, n, seconds))
                NeuralPcmCapture.Window(start, rate, ShortArray(n) { input.readShort() })
            }
            require(input.read() == -1)
            return Work(windows, complete, NeuralThermalPolicy.Budget(threads, seconds, tail))
        }
    }

    fun readEvidence(file: File): NeuralEvidence? = runCatching {
        require(file.isFile && file.length() in 1L..65536L)
        DataInputStream(BufferedInputStream(file.inputStream())).use { input ->
            val version = input.readInt()
            require(version in 1..2)
            val complete = input.readBoolean()
            val count = input.readInt(); require(count in 1..2)
            fun longs(): LongArray {
                val n = input.readInt(); require(n in 0..200)
                return LongArray(n) { input.readLong() }
            }
            val evidence = NeuralEvidence(complete && (version >= 2 || count > 1), List(count) {
                val start = input.readLong(); val end = input.readLong()
                require(start >= 0 && end > start && end - start <= 19_000L)
                val beats = longs(); val downs = longs()
                val bpm = input.readFloat(); val confidence = input.readFloat()
                val n = input.readInt(); require(n in 0..20)
                val voice = FloatArray(n) { input.readFloat() }
                require(bpm.isFinite() && confidence in 0f..1f && voice.all { it.isFinite() && it in -1f..1f })
                NeuralSegment(start, end, beats, downs, bpm, confidence, voice)
            })
            require(input.read() == -1)
            evidence
        }
    }.getOrNull()

    fun writeEvidence(file: File, value: NeuralEvidence) {
        DataOutputStream(BufferedOutputStream(file.outputStream())).use { output ->
            output.writeInt(2); output.writeBoolean(value.complete); output.writeInt(value.segments.size)
            for (s in value.segments) {
                output.writeLong(s.startMs); output.writeLong(s.endMs)
                output.writeInt(s.beats.size); s.beats.forEach(output::writeLong)
                output.writeInt(s.downbeats.size); s.downbeats.forEach(output::writeLong)
                output.writeFloat(s.bpm); output.writeFloat(s.confidence)
                output.writeInt(s.voice.size); s.voice.forEach(output::writeFloat)
            }
        }
    }
}
