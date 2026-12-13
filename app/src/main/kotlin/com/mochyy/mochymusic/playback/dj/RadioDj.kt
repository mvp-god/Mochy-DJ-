package com.mochyy.mochymusic.playback.dj

import android.content.Context
import android.media.AudioDeviceInfo
import android.os.SystemClock
import androidx.media3.exoplayer.ExoPlayer
import com.mochyy.mochymusic.db.MusicDatabase
import com.mochyy.mochymusic.extensions.metadata
import com.mochyy.mochymusic.utils.OfflineMode
import kotlinx.coroutines.*
import java.io.File
import java.util.Calendar

/** Exactly one speech job, whether the song, the hour, or both are due. Main thread only. */
internal class RadioDj(context: Context, database: MusicDatabase, private val outputDevice: () -> AudioDeviceInfo?, private val applyVolume: () -> Unit) {
    private val app = context.applicationContext
    private val prefs = DjVoice.prefs(app)
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val gate = DjAnnouncementGate()
    private val hours = HourSchedule()
    private val facts = HourSchedule()
    private val rotation = FmPhraseRotation({ prefs.getString("fmRotation_" + it, null) }, { key, value -> prefs.edit().putString("fmRotation_" + key, value).apply() })
    private val intelligence = FmIntelligence(rotation)
    private val intro = SmartIntroLoader(database, scope)
    private var introAttempt: String? = null
    private var activeIntroEnd: Long? = null
    private val bulletins = FmBulletinCoordinator(app, prefs, scope)
    private val contextSchedule = HourSchedule()
    private val contextEngine = FmContextEngine()
    private val contextLoader = FmContextLoader(app, database, scope)
    private var currentKey: String? = null
    private var active: Job? = null
    private var target: ExoPlayer? = null
    private var speechRouteId: Int? = null
    private var generation = 0L
    private var status = ""
    var musicMultiplier = 1f
        private set
    private val phrases by lazy { app.assets.open("radio_dj_phrases.txt").bufferedReader().use { it.readLines().map(String::trim).filter(String::isNotBlank) } }
    private val cycle by lazy { PhraseCycle(phrases) }

    private fun updateStatus(value: String) {
        if (status == value) return
        status = value
        prefs.edit().putString("automaticStatus", value).apply()
    }
    fun reportFailure(reason: String) { updateStatus("Error del disparador: " + reason.take(80)) }
    private fun volume(value: Float) { musicMultiplier = value.coerceIn(0f,1f); runCatching { applyVolume() } }
    private suspend fun ramp(to: Float, duration: Int) {
        val from = musicMultiplier
        val start = SystemClock.elapsedRealtime()
        while (true) {
            val progress = (SystemClock.elapsedRealtime() - start).toFloat() / duration.coerceAtLeast(1)
            volume(SpeechLimiter.ramp(from, to, progress))
            if (progress >= 1f) break
            delay(16)
        }
    }

    fun tick(player: ExoPlayer?, entryId: String?, blocked: String?) {
        val item = player?.currentMediaItem
        val id = item?.mediaId
        val key = id?.takeIf { it.isNotBlank() }?.let { entryId?.takeIf(String::isNotBlank) ?: it }
        val now = SystemClock.elapsedRealtime()
        val enabled = prefs.getBoolean("enabled", false)
        val playing = enabled && player?.isPlaying == true && key != null
        val hourDue = hours.tick(now, System.currentTimeMillis(), playing,
            enabled && prefs.getBoolean("time", false), DjVoice.hourInterval(app),
            prefs.getBoolean("clockAligned", true))
        val factDue = facts.tick(now, System.currentTimeMillis(), playing,
            enabled && prefs.getBoolean("fmFacts", false), prefs.getInt("fmFactsInterval", 30), false)
        val contextEnabled = enabled && prefs.getBoolean("fmContext", false)
        val contextPending = contextSchedule.tick(now, System.currentTimeMillis(), playing,
            contextEnabled, prefs.getInt("fmContextInterval", 15), false)
        if (!contextEnabled || OfflineMode.isOn) contextLoader.clear()
        if (!contextEnabled) contextEngine.reset()
        bulletins.tick(now, System.currentTimeMillis(), playing && blocked == null, enabled)
        if (!enabled) {
            intro.clear(); introAttempt = null
            intelligence.resetGreeting()
            if (currentKey != null) { generation++; currentKey = null; gate.reset() }
            cancel()
            updateStatus("Locutor desactivado")
            return
        }
        if (currentKey != key || (target != null && target !== player)) {
            generation++
            currentKey = key
            intro.clear(); introAttempt = null
            gate.observe(key)
            cancel()
        }
        if (blocked != null || !playing || player == null || item == null || key == null) {
            contextLoader.stop()
            if (active?.isActive == true) { generation++; gate.interrupted(now); cancel() }
            updateStatus(blocked ?: "Esperando reproducción")
            return
        }
        val introEnabled = prefs.getBoolean("fmSmartIntro", false)
        if (introEnabled && id != null) intro.load(key, id) else intro.clear()
        val metadata = item.metadata?.takeIf { it.id == id }
        if (contextEnabled && !OfflineMode.isOn && metadata != null) {
            val nextIndex = player.nextMediaItemIndex
            val nextMetadata = if (nextIndex in 0 until player.mediaItemCount && nextIndex != player.currentMediaItemIndex)
                player.getMediaItemAt(nextIndex).metadata else null
            contextLoader.refresh(metadata, nextMetadata)
        }
        if (active?.isCompleted == false) {
            val end = activeIntroEnd
            if (active?.isActive == true && end != null && SmartIntroWindow.stop(end, player.currentPosition)) {
                generation++; gate.interrupted(now); cancel()
                updateStatus("Ventana instrumental terminada")
                return
            }
            if (active?.isActive == true && !SpeechRouteGuard.matches(speechRouteId, outputDevice()?.id)) {
                generation++; gate.interrupted(now); cancel()
                updateStatus("Salida de audio cambiada · locución cancelada")
            }
            return
        }
        val title = item.mediaMetadata.title?.toString()?.trim().orEmpty()
        val songDue = prefs.getBoolean("announceSongs", true) && title.isNotBlank() &&
            gate.canStart(now, prefs.getInt("interval", 0).coerceIn(0,60) * 60_000L)
        val greetingDue = intelligence.greetingDue(prefs.getBoolean("fmGreeting", false), now)
        // Do not delay established song/hour announcements or combine several long interventions.
        val enabledKinds = FmContextKind.values().filter { prefs.getBoolean(it.prefKey, true) }.toSet()
        val traditionalDue = songDue || hourDue || factDue || greetingDue
        val external = if (!traditionalDue) bulletins.select(now, System.currentTimeMillis()) else null
        val contextFact = if (external == null && contextPending && !traditionalDue && metadata != null)
            contextEngine.select(contextLoader.snapshot(metadata), enabledKinds) else null
        if (!traditionalDue && contextFact == null && external == null) {
            updateStatus(if (gate.wasAnnounced()) "Canción anunciada · esperando siguiente evento" else "Esperando siguiente evento")
            return
        }
        val introEnd = if (introEnabled) intro.end else null
        if (introEnabled && (introEnd == null || introAttempt == key || !SmartIntroWindow.fits(introEnd, player.currentPosition, 1500L, player.playbackParameters.speed, DjVoice.attack(app).toLong()))) {
            updateStatus("Intro inteligente · sin ventana estimada suficiente")
            return
        }
        if (introEnabled) introAttempt = key
        val artist = item.mediaMetadata.artist?.toString().orEmpty()
        val phrasesEnabled = prefs.getBoolean("phrasesEnabled", true)
        val selection = if (songDue && phrasesEnabled) {
            val used = prefs.getString("used", "").orEmpty().split(",").mapNotNull(String::toIntOrNull).toSet()
            cycle.next(used, prefs.getInt("last", -1))
        } else null
        val hourText = if (hourDue) hourMessage(rotation.peek("hour", FmVariedPhrases.HourCount)) else null
        val prefix = selection?.let { phrases[it.first].trimEnd(':', '.', '…') + "." }.orEmpty()
        val detail = "Suena " + title + if (artist.isBlank()) "." else ", de " + artist + "."
        val songText = if (songDue) (if (selection != null) cycle.message(selection.first,title,artist,null) else detail) else null
        val greeting = if (greetingDue) intelligence.greeting(Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) else null
        val fact = if (factDue) intelligence.fact() else null
        val bulletinKey = external?.let { "bulletin_" + it.kind.name }
        val bulletinText = if (external != null && bulletinKey != null) FmVariedPhrases.bulletin(external.kind, rotation.peek(bulletinKey, FmVariedPhrases.BulletinCount), external.text) else null
        val message = listOfNotNull(greeting, hourText, fact, songText, contextFact?.text, bulletinText).joinToString(" ")
        val provider = if (external != null || (contextFact != null && OfflineMode.isOn)) "android" else DjVoice.provider(app)
        val currentGeneration = generation
        val speechDevice = outputDevice()
        speechRouteId = speechDevice?.id
        target = player
        activeIntroEnd = introEnd
        updateStatus(if (external != null) "Preparando boletín · ${external.source}" else if (contextFact != null) "Preparando contexto musical · ${contextFact.source}" else if (hourDue && !songDue) "Preparando anuncio horario…" else "Generando locución…")
        active = scope.launch {
            val clips = mutableListOf<File>()
            var started = false
            try {
                if (provider == "android") clips += DjVoice.local(app, message)
                else if (!hourDue && !factDue && !greetingDue && songDue && phrasesEnabled && prefs.getBoolean("fishCache", false)) {
                    try {
                        clips += DjVoice.cloud(app, provider, prefix, cache = true)
                        clips += DjVoice.local(app, detail)
                    } catch (e: CancellationException) {
                        if (e !is TimeoutCancellationException) throw e
                        clips.forEach { DjVoice.removeTemporary(app,it) }; clips.clear()
                        clips += DjVoice.cloud(app, provider, message)
                    } catch (e: Exception) {
                        clips.forEach { DjVoice.removeTemporary(app,it) }; clips.clear()
                        clips += DjVoice.cloud(app, provider, message)
                    }
                } else clips += DjVoice.cloud(app, provider, message)
                val duration = if (introEnd != null) SmartIntroLoader.speechDuration(clips) else null
                ensureActive()
                fun fitsIntro() = introEnd == null || (duration != null && SmartIntroWindow.fits(introEnd, player.currentPosition, duration, player.playbackParameters.speed, DjVoice.attack(app).toLong() + DjVoice.release(app).toLong()))
                fun valid() = generation == currentGeneration && player.currentMediaItem?.mediaId == id && player.isPlaying &&
                    SpeechRouteGuard.matches(speechDevice?.id, outputDevice()?.id)
                if (!valid()) return@launch
                if (!fitsIntro()) { updateStatus("Intro inteligente · locución no cabe"); return@launch }
                // A stale time announcement is never played after a slow response.
                if (hourDue && !hours.pending(SystemClock.elapsedRealtime())) return@launch
                if (factDue && !facts.pending(SystemClock.elapsedRealtime())) return@launch
                if (contextFact != null && !contextSchedule.pending(SystemClock.elapsedRealtime())) return@launch
                if (external != null && !bulletins.valid(external, SystemClock.elapsedRealtime(), System.currentTimeMillis())) return@launch
                for (clip in clips) {
                    DjVoice.play(app, clip, preferredDevice = speechDevice, beforeStart = {
                        if (!valid()) throw CancellationException("Track changed")
                        if (!started && !fitsIntro()) throw CancellationException("Intro too short")
                        if (!started) ramp(DjVoice.musicGain(DjVoice.musicPercent(app)), DjVoice.attack(app))
                        if (!valid()) throw CancellationException("Track changed")
                        if (!started && !fitsIntro()) throw CancellationException("Intro too short after attack")
                        if (introEnd != null && SmartIntroWindow.stop(introEnd, player.currentPosition)) throw CancellationException("Intro ended")
                        if (hourDue && !started && !hours.pending(SystemClock.elapsedRealtime())) throw CancellationException("Stale hour")
                        if (factDue && !started && !facts.pending(SystemClock.elapsedRealtime())) throw CancellationException("Stale fact")
                        if (contextFact != null && !started && (!contextSchedule.pending(SystemClock.elapsedRealtime()) || !prefs.getBoolean("fmContext", false) || !prefs.getBoolean(contextFact.kind.prefKey, true) || (OfflineMode.isOn && provider != "android"))) throw CancellationException("Stale or disabled context")
                        if (external != null && !started && !bulletins.valid(external, SystemClock.elapsedRealtime(), System.currentTimeMillis())) throw CancellationException("Stale bulletin")
                        if (!started && ((greetingDue && !prefs.getBoolean("fmGreeting", false)) || (factDue && !prefs.getBoolean("fmFacts", false)))) throw CancellationException("FM feature disabled")
                    }, onStart = {
                        if (!started) {
                            started = true
                            prefs.edit().putString("fmSpeechRoute", speechDevice?.productName?.toString()?.take(80) ?: "Ruta multimedia de Android").apply()
                            if (songDue) {
                                gate.started(SystemClock.elapsedRealtime())
                                selection?.let { prefs.edit().putString("used", it.second.joinToString(",")).putInt("last", it.first).apply() }
                            }
                            if (hourDue) { hours.consumed(); rotation.consume("hour", FmVariedPhrases.HourCount) }
                            if (factDue) { facts.consumed(); intelligence.consumeFact() }
                            if (greetingDue) intelligence.consumeGreeting()
                            if (contextFact != null) { contextSchedule.consumed(); contextEngine.consume(contextFact) }
                            if (external != null) { bulletins.consume(external); bulletinKey?.let { rotation.consume(it, FmVariedPhrases.BulletinCount) } }
                            updateStatus(if (hourDue && !songDue) "Anunciando hora" else "Reproduciendo locución")
                        }
                    })
                }
                ramp(1f, DjVoice.release(app))
                updateStatus(if (external != null) "Boletín anunciado · ${external.source}" else if (contextFact != null) "Contexto musical anunciado · ${contextFact.source}" else if (songDue) "Canción anunciada" else if (hourDue) "Hora anunciada" else "Intervención FM reproducida")
                prefs.edit().putString("lastStatus", "Última locución reproducida").apply()
            } catch (e: TimeoutCancellationException) {
                if (generation == currentGeneration && !started) {
                    if (songDue) gate.failed(SystemClock.elapsedRealtime())
                    if (hourDue) hours.failed(SystemClock.elapsedRealtime())
                    if (factDue) facts.failed(SystemClock.elapsedRealtime())
                    if (greetingDue) intelligence.failGreeting(SystemClock.elapsedRealtime())
                    if (contextFact != null) contextSchedule.failed(SystemClock.elapsedRealtime())
                    if (external != null) bulletins.failed(external, SystemClock.elapsedRealtime())
                    updateStatus("Tiempo de espera de locución agotado")
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (generation == currentGeneration && !started) {
                    if (songDue) gate.failed(SystemClock.elapsedRealtime())
                    if (hourDue) hours.failed(SystemClock.elapsedRealtime())
                    if (factDue) facts.failed(SystemClock.elapsedRealtime())
                    if (greetingDue) intelligence.failGreeting(SystemClock.elapsedRealtime())
                    if (contextFact != null) contextSchedule.failed(SystemClock.elapsedRealtime())
                    if (external != null) bulletins.failed(external, SystemClock.elapsedRealtime())
                }
                updateStatus("Error de locución: " + e.javaClass.simpleName)
            } finally {
                clips.forEach { DjVoice.removeTemporary(app,it) }
                volume(1f)
                target = null
                speechRouteId = null
                activeIntroEnd = null
            }
        }
    }
    private fun hourMessage(index: Int): String {
        val cal = Calendar.getInstance()
        val hour = cal.get(Calendar.HOUR).let { if (it == 0) 12 else it }
        val minute = cal.get(Calendar.MINUTE)
        val part = when (cal.get(Calendar.HOUR_OF_DAY)) { in 0..5 -> "de la madrugada"; in 6..11 -> "de la mañana"; in 12..18 -> "de la tarde"; else -> "de la noche" }
        val time = "$hour" + (if (minute == 0) " en punto" else " y $minute") + " " + part
        return FmVariedPhrases.hour(index, time, hour == 1)
    }
    private fun cancel() {
        active?.cancel()
        if (musicMultiplier != 1f) volume(1f)
    }
    fun close() { intro.clear(); bulletins.close(); contextLoader.clear(); contextEngine.reset(); cancel(); scope.cancel() }
}
