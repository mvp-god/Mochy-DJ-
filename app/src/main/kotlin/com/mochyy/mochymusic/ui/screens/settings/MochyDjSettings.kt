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
import com.mochyy.mochymusic.playback.queues.AdaptiveRadio
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

const val MochyDjSettingsRoute = "mochy_dj_settings"

@Composable
fun MochyDjSettingsScreen(navController: androidx.navigation.NavController) {
    com.mochyy.mochymusic.ui.component.SubSettingsScaffold(
        title = "Locutor FM y Radio",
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
    var fish by remember { mutableStateOf(DjVoice.provider(context) == "fish") }
    var time by remember { mutableStateOf(prefs.getBoolean("time", false)) }
    var phrases by remember { mutableStateOf(prefs.getBoolean("phrasesEnabled", true)) }
    var cache by remember { mutableStateOf(prefs.getBoolean("fishCache", false)) }
    var voice by remember { mutableStateOf(prefs.getString("fish_voice", "").orEmpty()) }
    var model by remember { mutableStateOf(prefs.getString("fish_model", "s3-pro-free").orEmpty()) }
    var secret by remember { mutableStateOf("") }
    var status by remember { mutableStateOf(prefs.getString("automaticStatus", "Esperando reproducción").orEmpty()) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var music by remember { mutableStateOf(DjVoice.musicPercent(context).toFloat()) }
    var interval by remember { mutableStateOf(prefs.getInt("interval", 0).coerceIn(0,60).toFloat()) }
    var speed by remember { mutableStateOf(DjVoice.speed(context)) }
    DisposableEffect(prefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "automaticStatus") status = prefs.getString(key, "").orEmpty()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Mochy DJ · Adaptive Radio 1.1", style = MaterialTheme.typography.titleLarge)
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
        HorizontalDivider()
        Text("Locutor FM", style = MaterialTheme.typography.titleLarge)
        DjSwitch("Activar locutor", enabled) { enabled = it; prefs.edit().putBoolean("enabled", it).apply() }
        DjSwitch("Anunciar hora", time) { time = it; prefs.edit().putBoolean("time", it).apply() }
        DjSwitch("Frases de DJ", phrases) { phrases = it; prefs.edit().putBoolean("phrasesEnabled", it).apply() }
        DjSwitch("Fish Audio (voz por Internet)", fish) {
            fish = it; prefs.edit().putString("provider", if (it) "fish" else "android").apply()
        }
        Text("Estado: " + status, style = MaterialTheme.typography.bodyMedium)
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
            DjSwitch("Guardar frases de Fish (máx. 32 MiB)", cache) { cache = it; prefs.edit().putBoolean("fishCache", it).apply() }
        } else Text("Voz Android: necesita una voz española instalada sin conexión.", style = MaterialTheme.typography.bodySmall)
        Text("Música durante locución: ${music.toInt()} %")
        Slider(value = music, onValueChange = { music = it }, onValueChangeFinished = { prefs.edit().putInt("musicPercent", music.toInt()).apply() }, valueRange = 0f..100f)
        Text("Intervalo mínimo: ${interval.toInt()} min")
        Slider(value = interval, onValueChange = { interval = it }, onValueChangeFinished = { prefs.edit().putInt("interval", interval.toInt()).apply() }, valueRange = 0f..60f, steps = 59)
        Text("Velocidad de voz: " + String.format(java.util.Locale.US, "%.2f×", speed))
        Slider(value = speed, onValueChange = { speed = it }, onValueChangeFinished = { prefs.edit().putFloat("speed", speed).apply() }, valueRange = .7f..1.4f)
        Button(enabled = !enabled && !busy, onClick = {
            scope.launch {
                busy = true
                try { DjVoice.sample(context, if (fish) "fish" else "android"); message = "Prueba reproducida" }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { message = "Error de voz: " + e.javaClass.simpleName }
                finally { busy = false }
            }
        }) { Text("Probar voz (locutor desactivado)") }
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
