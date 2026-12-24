package com.mochyy.mochymusic.ui.screens.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.mochyy.mochymusic.playback.dj.DjVoice
import com.mochyy.mochymusic.playback.dj.LyraPresentationMode
import com.mochyy.mochymusic.playback.dj.SpeechMasteringProfile
import com.mochyy.mochymusic.playback.queues.AdaptiveRadio
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

const val MochyDjSettingsRoute = "mochy_dj_settings"

@Composable
fun MochyDjSettingsScreen(navController: androidx.navigation.NavController) {
    com.mochyy.mochymusic.ui.component.SubSettingsScaffold(
        title = "Lyra · Asistente musical",
        onBack = { navController.navigateUp() }
    ) {
        MochyDjSettings()
        Spacer(Modifier.height(140.dp))
    }
}

@Composable
internal fun MochyDjSettings() {
    val context = LocalContext.current
    val prefs = remember(context) { DjVoice.prefs(context) }
    val radio = remember(context) { AdaptiveRadio.prefs(context) }
    val scope = rememberCoroutineScope()
    val supported by com.mochyy.mochymusic.backend.CatalogBackend.queueMoodsSupported.collectAsState()
    val nativeEnabled by com.mochyy.mochymusic.backend.CatalogBackend.queueMoodsEnabled.collectAsState()
    val catalogName by com.mochyy.mochymusic.backend.CatalogBackend.activeProviderName.collectAsState()
    var fallback by remember { mutableStateOf(AdaptiveRadio.enabled(context)) }
    var enabled by remember { mutableStateOf(prefs.getBoolean("enabled", false)) }
    var presentationMode by remember {
        mutableStateOf(LyraPresentationMode.from(prefs.getString(LyraPresentationMode.Preference, null)))
    }
    var fish by remember { mutableStateOf(DjVoice.provider(context) == "fish") }
    var time by remember { mutableStateOf(prefs.getBoolean("time", false)) }
    var greeting by remember { mutableStateOf(prefs.getBoolean("fmGreeting", false)) }
    var contextual by remember { mutableStateOf(prefs.getBoolean("fmContext", false)) }
    var contextInterval by remember { mutableStateOf(prefs.getInt("fmContextInterval", 15)) }
    val contextKinds = remember { com.mochyy.mochymusic.playback.dj.FmContextKind.values().toList() }
    val contextOptions = remember { mutableStateMapOf<String, Boolean>().apply { contextKinds.forEach { put(it.prefKey, prefs.getBoolean(it.prefKey, true)) } } }
    var facts by remember { mutableStateOf(prefs.getBoolean("fmFacts", false)) }
    var factsInterval by remember { mutableStateOf(prefs.getInt("fmFactsInterval", 30)) }
    var songs by remember { mutableStateOf(prefs.getBoolean("announceSongs", true)) }
    var hourInterval by remember { mutableStateOf(DjVoice.hourInterval(context)) }
    var clockAligned by remember { mutableStateOf(prefs.getBoolean("clockAligned", true)) }
    var studio by remember { mutableStateOf(com.mochyy.mochymusic.playback.queues.StudioEditionResolver.mode(context)) }
    var gain by remember { mutableStateOf(DjVoice.gain(context).toFloat()) }
    var mastering by remember { mutableStateOf(SpeechMasteringProfile.from(prefs.getString("speechMasteringProfile", null))) }
    var attack by remember { mutableStateOf(DjVoice.attack(context).toFloat()) }
    var release by remember { mutableStateOf(DjVoice.release(context).toFloat()) }
    var smartIntro by remember { mutableStateOf(prefs.getBoolean("fmSmartIntro", true)) }
    var introMode by remember { mutableStateOf(com.mochyy.mochymusic.playback.dj.FmAdaptivePolicy.mode(prefs.getString("fmIntroMode", "adaptive"))) }
    var expressive by remember { mutableStateOf(prefs.getBoolean("fmExpressiveFish", true)) }
    var phrases by remember { mutableStateOf(prefs.getBoolean("phrasesEnabled", true)) }
    var cacheInfo by remember { mutableStateOf<Pair<Int,Long>?>(null) }
    var cacheBusy by remember { mutableStateOf(false) }
    var cacheCapacity by remember { mutableStateOf(com.mochyy.mochymusic.playback.dj.LyraCachePolicy.capacity(prefs.getInt("lyraCacheMiB", 200))) }
    var offlineAndroid by remember { mutableStateOf(prefs.getBoolean("lyraOfflineAndroid",false)) }
    var floatVisible by remember { mutableStateOf(prefs.getBoolean("lyraFloatVisible",true)) }
    var floatSize by remember { mutableIntStateOf(com.mochyy.mochymusic.ui.component.LyraFloatingPolicy.size(prefs.getInt("lyraFloatSize",56))) }
    var floatOpacity by remember { mutableFloatStateOf(com.mochyy.mochymusic.ui.component.LyraFloatingPolicy.opacity(prefs.getFloat("lyraFloatOpacity",.90f))) }
    var libraryHits by remember { mutableIntStateOf(prefs.getInt("lyraLibraryHits",0)) }
    var libraryCloud by remember { mutableIntStateOf(prefs.getInt("lyraLibraryCloud",0)) }
    var libraryFallback by remember { mutableIntStateOf(prefs.getInt("lyraLibraryFallback",0)) }
    var libraryMiss by remember { mutableIntStateOf(prefs.getInt("lyraLibraryMiss",0)) }
    var cacheMode by remember { mutableStateOf(com.mochyy.mochymusic.playback.dj.LyraCachePolicy.mode(prefs.getString("lyraCacheMode", "auto"))) }
    var clockStyle by remember { mutableStateOf(prefs.getString("lyraClockStyle", "adaptive") ?: "adaptive") }
    var voiceDiagnostic by remember { mutableStateOf(prefs.getString("fmVoiceDiagnostic", "").orEmpty()) }
    var lastVoice by remember { mutableStateOf(prefs.getString("fmVoiceSource", "Sin locuciones recientes").orEmpty()) }
    var fishBulletins by remember { mutableStateOf(prefs.getBoolean("fishBulletins", true)) }
    var voice by remember { mutableStateOf(prefs.getString("fish_voice", "").orEmpty()) }
    var model by remember { mutableStateOf(prefs.getString("fish_model", "s3-pro-free").orEmpty()) }
    var secret by remember { mutableStateOf("") }
    var status by remember { mutableStateOf(prefs.getString("automaticStatus", "Esperando reproducción").orEmpty()) }
    var schedulerStatus by remember { mutableStateOf(prefs.getString("fmSchedulerStatus", "").orEmpty()) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var music by remember { mutableStateOf(DjVoice.musicPercent(context).toFloat()) }
    var interval by remember { mutableStateOf(prefs.getInt("interval", 0).coerceIn(0,60).toFloat()) }
    var speed by remember { mutableStateOf(DjVoice.speed(context)) }
    DisposableEffect(prefs) {
        com.mochyy.mochymusic.playback.queues.PlaybackWorkBudget.setLyraSettingsOpen(true)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "enabled") enabled = prefs.getBoolean("enabled", false)
            if (key == "automaticStatus") status = prefs.getString(key, "").orEmpty()
            if (key == "fmSchedulerStatus") schedulerStatus = prefs.getString(key, "").orEmpty()
            if (key == "fmVoiceDiagnostic") voiceDiagnostic = prefs.getString(key, "").orEmpty()
            if (key == "fmVoiceSource") lastVoice = prefs.getString(key, "").orEmpty()
            if (key == "lyraLibraryHits") libraryHits = prefs.getInt(key,0)
            if (key == "lyraLibraryCloud") libraryCloud = prefs.getInt(key,0)
            if (key == "lyraLibraryFallback") libraryFallback = prefs.getInt(key,0)
            if (key == "lyraLibraryMiss") libraryMiss = prefs.getInt(key,0)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose {
            prefs.unregisterOnSharedPreferenceChangeListener(listener)
            com.mochyy.mochymusic.playback.queues.PlaybackWorkBudget.setLyraSettingsOpen(false)
        }
    }
    LaunchedEffect(fish) {
        if (fish) try { cacheInfo = DjVoice.cacheStats(context) }
        catch (cancel: CancellationException) { throw cancel }
        catch (error: Exception) { cacheInfo = null; status = "No se pudo consultar la caché de voz" }
    }
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            com.mochyy.mochymusic.ui.component.LyraEmblem(com.mochyy.mochymusic.ui.component.LyraVisualState.Idle,Modifier.size(56.dp))
            Column { Text("Lyra",style = MaterialTheme.typography.headlineSmall); Text("Asistente musical",style = MaterialTheme.typography.bodyMedium) }
        }
        Text("Apariencia y animaciones",style = MaterialTheme.typography.titleMedium)
        Text("Presentación de las sesiones")
        for ((mode, label) in listOf(
            LyraPresentationMode.CLASSIC to "Clásica · apertura manual",
            LyraPresentationMode.AUTO_OPEN to "Abrir reproductor al terminar",
            LyraPresentationMode.CINEMATIC to "Cinematográfica · voz a pantalla completa",
        )) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                RadioButton(selected = presentationMode == mode, onClick = {
                    presentationMode = mode
                    prefs.edit().putString(LyraPresentationMode.Preference, mode.name).apply()
                })
                Text(label)
            }
        }
        Text("Solo después de una presentación reproducida correctamente. Si ocultas u omites la introducción, no se abre automáticamente.", style = MaterialTheme.typography.bodySmall)
        DjSwitch("Botón flotante en el reproductor",floatVisible) {
            floatVisible = it; prefs.edit().putBoolean("lyraFloatVisible",it).apply()
        }
        if (floatVisible) {
            Text("Tamaño del botón",style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(48 to "Pequeño",56 to "Mediano",64 to "Grande").forEach { (size,label) ->
                    FilterChip(selected = floatSize == size,onClick = { floatSize = size; prefs.edit().putInt("lyraFloatSize",size).apply() },
                        label = { Text(label) })
                }
            }
            Text("Opacidad: ${(floatOpacity*100).toInt()} %")
            Slider(value = floatOpacity,onValueChange = { floatOpacity = it },onValueChangeFinished = { prefs.edit().putFloat("lyraFloatOpacity",floatOpacity).apply() },valueRange = .55f..1f)
            TextButton(onClick = { prefs.edit().remove("lyraFloatX").remove("lyraFloatY").apply() }) { Text("Restablecer ubicación") }
            Text("Arrastra para mover, toca para pedir música o mantén tres segundos para silenciar la locución. Se respeta el ajuste de animaciones del sistema.",style = MaterialTheme.typography.bodySmall)
        }
        HorizontalDivider()
        Text("Inteligencia musical",style = MaterialTheme.typography.titleMedium)
        Text("Catálogo: " + (catalogName ?: "No configurado"))
        if (supported) {
            DjSwitch("Categorías nativas de la cola", nativeEnabled) {
                com.mochyy.mochymusic.backend.CatalogBackend.setQueueMoodsEnabled(it)
            }
        } else {
            Text("Este catálogo no anuncia categorías nativas. En la cola se ofrecen filtros locales cuando hay un catálogo conectado.", style = MaterialTheme.typography.bodySmall)
        }
        Text("Mochy Music de realidkroo · https://github.com/realidkroo/mochy-music", style = MaterialTheme.typography.bodySmall)
        DjSwitch("Soundalike (respaldo experimental)", fallback) {
            fallback = it; radio.edit().putBoolean("soundalike", it).apply()
        }
        Text("Solo al agotarse las fuentes de la cola. Envía título y artista al proveedor externo; no envía tu cuenta. Los filtros nativos proceden del catálogo; los filtros locales usan radio e historial del dispositivo.", style = MaterialTheme.typography.bodySmall)
        Text("Formato de recomendaciones", style = MaterialTheme.typography.titleMedium)
        for ((mode, label, description) in listOf(
            Triple(com.mochyy.mochymusic.playback.queues.StudioEditionMode.NATIVE, "Catálogo original", "Mantiene las versiones que devuelve el catálogo."),
            Triple(com.mochyy.mochymusic.playback.queues.StudioEditionMode.PREFERRED, "Preferir versiones de estudio", "Sustituye videos cuando encuentra una equivalencia; conserva el original si no la encuentra."),
            Triple(com.mochyy.mochymusic.playback.queues.StudioEditionMode.STRICT, "Solo canciones de estudio", "Exige audio oficial identificado. Omite videos y resultados sin equivalencia verificable.")
        )) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                RadioButton(selected = studio == mode, onClick = {
                    studio = mode
                    radio.edit().putString("studioEditionMode", mode.id)
                        .putBoolean("preferStudio", mode != com.mochyy.mochymusic.playback.queues.StudioEditionMode.NATIVE).apply()
                })
                Column(Modifier.weight(1f)) {
                    Text(label)
                    Text(description, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Text("Se aplica a nuevas recomendaciones y continuaciones. Inicia una radio nueva para renovar la cola existente. No altera la canción seleccionada, las listas elegidas manualmente ni las canciones añadidas a mano. El modo estricto puede reducir la cantidad de resultados.", style = MaterialTheme.typography.bodySmall)
        HorizontalDivider()
        Text("Locución y anuncios", style = MaterialTheme.typography.titleLarge)
        DjSwitch("Activar locución de Lyra", enabled) { enabled = it; prefs.edit().putBoolean("enabled", it).apply() }
        DjSwitch("Anunciar cada canción", songs) { songs = it; prefs.edit().putBoolean("announceSongs", it).apply() }
        DjSwitch("Anunciar hora de forma independiente", time) { time = it; prefs.edit().putBoolean("time", it).apply() }
        if (time) {
            Text("Frecuencia: cada " + if (hourInterval == 60) "hora" else "$hourInterval minutos")
            for (minutes in com.mochyy.mochymusic.playback.dj.HourSchedule.intervals) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    RadioButton(selected = hourInterval == minutes, onClick = {
                        hourInterval = minutes; prefs.edit().putInt("hourInterval", minutes).apply()
                    })
                    Text(if (minutes == 60) "Cada hora" else "Cada $minutes minutos")
                }
            }
            DjSwitch("Sincronizar con el reloj real", clockAligned) {
                clockAligned = it; prefs.edit().putBoolean("clockAligned", it).apply()
            }
            Text(if (clockAligned) "Interviene a las horas exactas, incluso a mitad de canción."
                else "Cuenta solo el tiempo que la música está reproduciéndose.", style = MaterialTheme.typography.bodySmall)
        }
        DjSwitch("Saludo según la hora del día", greeting) { greeting = it; prefs.edit().putBoolean("fmGreeting", it).apply() }
        DjSwitch("Contexto musical inteligente", contextual) { contextual = it; prefs.edit().putBoolean("fmContext", it).apply() }
        Text("Datos musicales estructurados en español, fechas y géneros localizados. No inventa curiosidades ni lee descripciones completas.", style = MaterialTheme.typography.bodySmall)
        if (contextual) {
            Text("Consulta los proveedores instalados y, tras varias escuchas válidas, MusicBrainz y Wikidata para datos del artista. Conserva hechos y memoria de anuncios localmente. Las consultas usan títulos e identidad musical, no tu cuenta ni el historial completo. Fish recibe el anuncio si eliges voz en la nube.", style = MaterialTheme.typography.bodySmall)
            Text("Intervalo de contexto: $contextInterval min de reproducción")
            for (minutes in com.mochyy.mochymusic.playback.dj.HourSchedule.intervals) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    RadioButton(selected = contextInterval == minutes, onClick = {
                        contextInterval = minutes; prefs.edit().putInt("fmContextInterval", minutes).apply()
                    })
                    Text("$minutes minutos")
                }
            }
            for (kind in contextKinds) {
                DjSwitch(kind.label, contextOptions[kind.prefKey] == true) { value ->
                    contextOptions[kind.prefKey] = value; prefs.edit().putBoolean(kind.prefKey, value).apply()
                }
            }
            Text("Las categorías activadas se alternan en un intervalo común; no se inventan datos si falta información.", style = MaterialTheme.typography.bodySmall)
        }
        FmBulletinSettings()
        DjSwitch("Cultura musical general", facts) { facts = it; prefs.edit().putBoolean("fmFacts", it).apply() }
        if (facts) {
            Text("Intervalo de cultura musical: $factsInterval min de reproducción")
            for (minutes in listOf(15, 30, 60)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    RadioButton(selected = factsInterval == minutes, onClick = {
                        factsInterval = minutes; prefs.edit().putInt("fmFactsInterval", minutes).apply()
                    })
                    Text("$minutes minutos")
                }
            }
            Text("Datos musicales generales, sin conexión ni modelo generativo.", style = MaterialTheme.typography.bodySmall)
        }
        DjSwitch("Frases de DJ", phrases) { phrases = it; prefs.edit().putBoolean("phrasesEnabled", it).apply() }
        Text("Voz y personalidad de Lyra", style = MaterialTheme.typography.titleMedium)
        Text("El locutor elige entre seis estilos y 3000 expresiones según la intervención, el horario y los metadatos disponibles. Evita fragmentos recientes y mantiene la misma voz.", style = MaterialTheme.typography.bodySmall)
        DjSwitch("Interpretación emocional Fish (experimental)", expressive) { expressive = it; prefs.edit().putBoolean("fmExpressiveFish", it).apply() }
        Text("Indicaciones selectivas para modelos compatibles. Android recibe texto limpio. No se generan audios por adelantado en masa.", style = MaterialTheme.typography.bodySmall)
        DjSwitch("Intro inteligente y transiciones (experimental)", smartIntro) { smartIntro = it; prefs.edit().putBoolean("fmSmartIntro", it).apply() }
        if (smartIntro) {
            Text("Sesiones de Lyra · Elige Adaptativo o Pausa y locución y pulsa Sorpréndeme en Inicio. Puedes ver el texto y omitir la presentación. Activa Contexto musical inteligente para consultar los módulos de información y los datos del artista.", style = MaterialTheme.typography.bodySmall)
            listOf("adaptive" to "Adaptativo: intro, pausa segura o superpuesta", "intro" to "Solo introducciones", "overlay" to "Superpuesta", "pause" to "Pausa y locución").forEach { (id, label) ->
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    RadioButton(selected = introMode == id, onClick = { introMode = id; prefs.edit().putString("fmIntroMode", id).apply() })
                    Text(label)
                }
            }
            Text("Usa letras sincronizadas locales, no detección acústica. Prepara la voz cuando llega la canción nueva durante la transición; si no cabe, intenta una pausa breve y segura. Si la pausa no es segura, usa superposición en modo adaptativo. Los boletines y curiosidades pueden intervenir sobre música atenuada aunque no haya una introducción. Los controles manuales tienen prioridad.", style = MaterialTheme.typography.bodySmall)
        }
        Text("Anuncio horario", style = MaterialTheme.typography.titleMedium)
        listOf("adaptive" to "Adaptativo (sin repetir estilo)", "minimal" to "Minimalista", "radio" to "Radio FM", "expressive" to "Expresivo").forEach { (id,label) ->
            Row {
                RadioButton(selected = clockStyle == id, onClick = { clockStyle = id; prefs.edit().putString("lyraClockStyle",id).apply() })
                Text(label)
            }
        }
        DjSwitch("Fish Audio (voz por Internet)", fish) {
            fish = it; DjVoice.selectProvider(context, if (it) "fish" else "android")
        }
        Text("Estado: " + status, style = MaterialTheme.typography.bodyMedium)
        if (schedulerStatus.isNotBlank()) Text(schedulerStatus, style = MaterialTheme.typography.bodySmall)
        Text("El modo adaptativo prioriza el saludo inicial y distribuye los avisos pendientes. La hora se actualiza antes de anunciarla; el modo Solo introducciones puede seguir omitiendo avisos.", style = MaterialTheme.typography.bodySmall)
        if (fish) {
            Text("Fish recibe el texto del anuncio. Usa una voz autorizada y tu propia clave. No se guarda en texto plano.", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(value = voice, onValueChange = { voice = it }, label = { Text("ID de voz") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = model, onValueChange = { model = it }, label = { Text("Modelo Fish Audio") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = secret, onValueChange = { secret = it }, label = { Text("Clave API nueva") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
            Button(onClick = {
                if (secret.isBlank() || DjVoice.setKey(context, "fish", secret)) {
                    prefs.edit().putString("fish_voice", voice.trim()).putString("fish_model", model.trim()).apply()
                    secret = ""; message = "Configuración guardada"
                } else message = "No se pudo cifrar la clave; no se guardó"
            }) { Text("Guardar configuración") }
            TextButton(onClick = { DjVoice.setKey(context, "fish", null); secret = ""; message = "Clave eliminada" }) { Text("Eliminar clave") }
            Text("Biblioteca de voces de Lyra", style = MaterialTheme.typography.titleMedium)
            Text("Almacenamiento máximo", style = MaterialTheme.typography.bodyMedium)
            listOf(32 to "Ahorro · 32 MiB", 100 to "Equilibrado · 100 MiB", 200 to "Recomendado · 200 MiB", 500 to "Uso frecuente · 500 MiB", 1024 to "Biblioteca amplia · 1 GiB", 0 to "Expansión inteligente · hasta 1 GiB").forEach { (id,label) ->
                Row {
                    RadioButton(selected = cacheCapacity == id, onClick = {
                        cacheCapacity = id; prefs.edit().putInt("lyraCacheMiB",id).apply()
                    })
                    Text(label)
                }
            }
            Text("Uso de voces", style = MaterialTheme.typography.bodyMedium)
            listOf("auto" to "Automático · reutilizar primero", "collect" to "Descargar y guardar voces nuevas", "offline" to "Solo archivos Fish descargados").forEach { (id,label) ->
                Row {
                    RadioButton(selected = cacheMode == id, onClick = {
                        cacheMode = id; prefs.edit().putString("lyraCacheMode",id).apply()
                    })
                    Text(label)
                }
            }
            Text("Automático prioriza voces guardadas; descarga conserva frases reutilizables y detalles durante el uso. Solo archivos descargados no llama a Fish. Sin voz Fish válida no se sustituye la identidad vocal. Android TTS solo se usa si lo autorizas expresamente.", style = MaterialTheme.typography.bodySmall)
            if (cacheMode == "offline") DjSwitch("Permitir Android TTS para otras locuciones sin audio local",offlineAndroid) {
                offlineAndroid = it; prefs.edit().putBoolean("lyraOfflineAndroid",it).apply()
            }
            Text("Recuperaciones: $libraryHits · generadas: $libraryCloud · respaldo Android: $libraryFallback · sin coincidencia: $libraryMiss",
                style = MaterialTheme.typography.bodySmall)
            Text("Diagnóstico de Lyra",style = MaterialTheme.typography.titleSmall)
            Text("Última voz: " + lastVoice, style = MaterialTheme.typography.bodySmall)
            if (voiceDiagnostic.isNotBlank()) Text("Diagnóstico: " + voiceDiagnostic, style = MaterialTheme.typography.bodySmall)
            cacheInfo?.let { (count, bytes) ->
                Text("$count clips · " + String.format(java.util.Locale.US, "%.2f MiB", bytes / 1048576.0), style = MaterialTheme.typography.bodySmall)
            }
            TextButton(enabled = !enabled && !cacheBusy && !busy, onClick = {
                scope.launch {
                    cacheBusy = true
                    try { DjVoice.sampleDownloaded(context); message = "Audio descargado reproducido sin solicitar Fish" }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { message = "No se pudo reproducir una muestra local: " + e.javaClass.simpleName }
                    finally { cacheBusy = false }
                }
            }) { Text("Probar un audio descargado") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(enabled = !cacheBusy, onClick = { scope.launch { cacheBusy = true; try { cacheInfo = DjVoice.cacheStats(context) } finally { cacheBusy = false } } }) { Text("Actualizar") }
                TextButton(enabled = !cacheBusy, onClick = { scope.launch { cacheBusy = true; try { DjVoice.clearFishCache(context); cacheInfo = DjVoice.cacheStats(context) } finally { cacheBusy = false } } }) { Text("Limpiar caché") }
            }
            DjSwitch("Usar Fish también en clima y noticias", fishBulletins) { fishBulletins = it; prefs.edit().putBoolean("fishBulletins", it).apply() }
            Text("Fish recibe el texto de los boletines, incluida la ciudad del clima, si activas esta opción. No recibe las coordenadas de ubicación directamente. Los audios guardados pueden contener esa información.", style = MaterialTheme.typography.bodySmall)
        } else Text("Voz Android: necesita una voz española instalada sin conexión.", style = MaterialTheme.typography.bodySmall)
        Text("Música de fondo durante locución: ${music.toInt()} %")
        Slider(value = music, onValueChange = { music = it }, onValueChangeFinished = { prefs.edit().putInt("musicPercent", music.toInt()).apply() }, valueRange = 0f..20f)
        Text("Prioridad de voz: 0 % silencia la música; 5–10 % deja un fondo discreto. El volumen habitual se recupera al terminar.", style = MaterialTheme.typography.bodySmall)
        Text("Procesamiento de voz", style = MaterialTheme.typography.titleMedium)
        SpeechMasteringProfile.entries.forEach { profile ->
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                RadioButton(selected = mastering == profile, onClick = {
                    mastering = profile; prefs.edit().putString("speechMasteringProfile", profile.id).apply()
                })
                Text(profile.label)
            }
        }
        Text(when (mastering) {
            SpeechMasteringProfile.NATURAL -> "Ganancia manual y protección de picos, sin nivelación automática."
            SpeechMasteringProfile.ADAPTIVE -> "Nivelación de sonoridad y compresión suave para equilibrar distintas voces."
            SpeechMasteringProfile.RADIO -> "Mayor presencia vocal con compresión moderada y protección de picos."
        } + " Se aplica desde la siguiente locución. No modifica el volumen del DAC.", style = MaterialTheme.typography.bodySmall)
        Text("Última salida solicitada: " + prefs.getString("fmSpeechRoute", "Sin locuciones recientes").orEmpty(), style = MaterialTheme.typography.bodySmall)
        Text("Ganancia del locutor: " + (if (gain > 0) "+" else "") + "${gain.toInt()} dB")
        Slider(value = gain, onValueChange = { gain = it }, onValueChangeFinished = { prefs.edit().putInt("gainDb", gain.toInt()).apply() }, valueRange = -12f..12f, steps = 23)
        Text("Protección de picos de voz activa; conserva las preferencias de volumen.", style = MaterialTheme.typography.bodySmall)
        Text("Descenso de música: ${attack.toInt()} ms")
        Slider(value = attack, onValueChange = { attack = it }, onValueChangeFinished = { prefs.edit().putInt("attackMs", attack.toInt()).apply() }, valueRange = 100f..1500f, steps = 13)
        Text("Recuperación de música: ${release.toInt()} ms")
        Slider(value = release, onValueChange = { release = it }, onValueChangeFinished = { prefs.edit().putInt("releaseMs", release.toInt()).apply() }, valueRange = 100f..2000f, steps = 18)
        Text("Intervalo mínimo entre anuncios de canciones: ${interval.toInt()} min")
        Slider(value = interval, onValueChange = { interval = it }, onValueChangeFinished = { prefs.edit().putInt("interval", interval.toInt()).apply() }, valueRange = 0f..60f, steps = 59)
        Text("Velocidad de voz: " + String.format(java.util.Locale.US, "%.2f×", speed))
        Slider(value = speed, onValueChange = { speed = it }, onValueChangeFinished = { prefs.edit().putFloat("speed", speed).apply() }, valueRange = .7f..1.4f)
        Button(enabled = !busy, onClick = {
            scope.launch {
                busy = true
                val startedAt = android.os.SystemClock.elapsedRealtime()
                try {
                    if (fish && cacheMode == "offline") DjVoice.sampleDownloaded(context)
                    else DjVoice.sample(context, if (fish) "fish" else "android")
                    val elapsedMs = (android.os.SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)
                    val activeSource = prefs.getString("fmVoiceSource", "").orEmpty()
                    message = if (activeSource.isNotBlank()) "Prueba reproducida ($activeSource · ${elapsedMs} ms)"
                        else "Prueba reproducida (${elapsedMs} ms)"
                }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    val detail = (e as? DjVoice.SpeechOutputFailure)?.diagnostic ?: e.message ?: e.javaClass.simpleName
                    message = "Error de voz: $detail"
                }
                finally { busy = false }
            }
        }) { Text(if (busy) "Probando voz…" else "Probar voz") }
        if (message.isNotBlank()) Text(message)
    }
}
@Composable
private fun DjSwitch(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f).padding(end = 8.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
