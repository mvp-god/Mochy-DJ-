package com.mochyy.mochymusic.ui.screens.settings
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.mochyy.mochymusic.playback.dj.DjVoice
import com.mochyy.mochymusic.playback.dj.FmBulletinRules
import com.mochyy.mochymusic.playback.dj.NewsCategory

@Composable internal fun FmBulletinSettings() {
    val context = LocalContext.current
    val prefs = remember(context) { DjVoice.prefs(context) }
    var weather by remember { mutableStateOf(prefs.getBoolean("fmWeather",false)) }
    var news by remember { mutableStateOf(prefs.getBoolean("fmNews",false)) }
    var city by remember { mutableStateOf(prefs.getString("fmWeatherCity",FmBulletinRules.Region).orEmpty()) }
    var region by remember { mutableStateOf(prefs.getString("fmNewsRegion",FmBulletinRules.Region).orEmpty()) }
    var auto by remember { mutableStateOf(prefs.getBoolean("fmWeatherAuto",false)) }
    var wi by remember { mutableStateOf(prefs.getInt("fmWeatherInterval",30)) }
    var ni by remember { mutableStateOf(prefs.getInt("fmNewsInterval",30)) }
    var status by remember { mutableStateOf("") }
    var last by remember { mutableStateOf(prefs.getString("fmLastNewsLink",null)) }
    val choices = remember { mutableStateMapOf<String,Boolean>().apply {
        put("fmWeatherTemp",prefs.getBoolean("fmWeatherTemp",true)); put("fmWeatherRain",prefs.getBoolean("fmWeatherRain",true))
        put("fmWeatherHumidity",prefs.getBoolean("fmWeatherHumidity",false)); put("fmWeatherWind",prefs.getBoolean("fmWeatherWind",false))
        NewsCategory.values().forEach { put("fmNews_"+it.name,prefs.getBoolean("fmNews_"+it.name,true)) }
    } }
    DisposableEffect(prefs) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "fmLastNewsLink") last = prefs.getString(key,null)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    fun clear() {
        auto = false
        prefs.edit().putBoolean("fmWeatherAuto",false).remove("fmWeatherLat").remove("fmWeatherLon").remove("fmWeatherLocationAt").apply()
    }
    fun capture() {
        if (context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) { clear(); status = "Permiso no concedido."; return }
        val loc = runCatching { (context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager)?.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) }.getOrNull()
        val age = loc?.let { (SystemClock.elapsedRealtimeNanos()-it.elapsedRealtimeNanos)/1_000_000L }
        if (loc == null || age == null || age !in 0L..3_600_000L) { clear(); status = "Sin ubicación reciente; se usará la ciudad manual."; return }
        prefs.edit().putBoolean("fmWeatherAuto",true).putFloat("fmWeatherLat",FmBulletinRules.roundCoord(loc.latitude).toFloat())
            .putFloat("fmWeatherLon",FmBulletinRules.roundCoord(loc.longitude).toFloat()).putLong("fmWeatherLocationAt",System.currentTimeMillis()-age).apply()
        auto = true; status = "Ubicación aproximada guardada; caduca a las 24 horas."
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) capture() else { clear(); status = "Permiso rechazado; ciudad manual." }
    }
    fun open(url: String) { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url))) } }
    HorizontalDivider()
    Text("Weather Intelligence 1.5",style=MaterialTheme.typography.titleLarge)
    BulletinToggle("Activar información meteorológica",weather) { weather=it; prefs.edit().putBoolean("fmWeather",it).apply(); if (!it) clear() }
    if (weather) {
        OutlinedTextField(value=city,onValueChange={city=it},label={Text("Ciudad y región (Perú)")},singleLine=true,modifier=Modifier.fillMaxWidth())
        TextButton(onClick={ FmBulletinRules.safe(city,100)?.let { prefs.edit().putString("fmWeatherCity",it).apply(); clear(); status="Ciudad manual guardada." } }) { Text("Guardar ciudad manual") }
        TextButton(onClick={
            if (context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)==PackageManager.PERMISSION_GRANTED) capture()
            else permission.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
        }) { Text(if(auto) "Actualizar ubicación aproximada" else "Usar ubicación aproximada") }
        if(auto) TextButton(onClick={ clear(); status="Ciudad manual." }) { Text("Eliminar ubicación guardada") }
        Text(status.ifBlank { if(auto) "Ubicación aproximada: máximo 24 horas." else "Ciudad manual." },style=MaterialTheme.typography.bodySmall)
        BulletinInterval(wi) { wi=it; prefs.edit().putInt("fmWeatherInterval",it).apply() }
        listOf("fmWeatherTemp" to "Temperatura y sensación térmica","fmWeatherRain" to "Estado del cielo y probabilidad de precipitación","fmWeatherHumidity" to "Humedad","fmWeatherWind" to "Viento").forEach { (key,label) ->
            BulletinToggle(label,choices[key]==true) { choices[key]=it; prefs.edit().putBoolean(key,it).apply() }
        }
        Text("Ciudad o coordenadas redondeadas enviadas a Open-Meteo. Sin GPS activo ni permiso de fondo. Boletines con la voz seleccionada; Fish puede recibir la ciudad en el texto si se habilita en el locutor.",style=MaterialTheme.typography.bodySmall)
        TextButton(onClick={open("https://open-meteo.com/")}) { Text("Open-Meteo · datos CC BY 4.0 · uso no comercial") }
    }
    HorizontalDivider()
    Text("News Intelligence 1.6",style=MaterialTheme.typography.titleLarge)
    Text("Lector personal RSS experimental. Solo titulares con fecha y fuente; no artículos ni redistribución. El Comercio y Xataka; permisos de locución para distribución pendientes.",style=MaterialTheme.typography.bodySmall)
    BulletinToggle("Activar boletines RSS personales",news) {
        news=it; prefs.edit().putBoolean("fmNews",it).apply()
        if(!it) prefs.edit().remove("fmLastNewsLink").remove("fmLastNewsSource").apply()
    }
    if(news) {
        OutlinedTextField(value=region,onValueChange={region=it},label={Text("Región de noticias")},singleLine=true,modifier=Modifier.fillMaxWidth())
        TextButton(onClick={FmBulletinRules.safe(region,100)?.let{prefs.edit().putString("fmNewsRegion",it).apply()}}) { Text("Guardar región") }
        NewsCategory.values().forEach { category ->
            val key="fmNews_"+category.name
            BulletinToggle(category.label,choices[key]==true) { choices[key]=it; prefs.edit().putBoolean(key,it).apply() }
        }
        BulletinInterval(ni) { ni=it; prefs.edit().putInt("fmNewsInterval",it).apply() }
        Text("Un titular por intervención. Filtro básico de política y contenido sensible; no garantiza clasificación perfecta. Si no hay noticia local, se omite esa categoría.",style=MaterialTheme.typography.bodySmall)
        TextButton(onClick={open("https://elcomercio.pe/rss/")}) { Text("RSS El Comercio") }
        TextButton(onClick={open("https://elcomercio.pe/terminos-y-condiciones/")}) { Text("Condiciones El Comercio") }
        TextButton(onClick={open("https://www.xataka.com/xataka/suscribete-a-xataka")}) { Text("RSS Xataka") }
        if(last!=null) TextButton(onClick={last?.let(::open)}) { Text("Abrir última noticia") }
    }
}
@Composable private fun BulletinToggle(label:String,checked:Boolean,onChange:(Boolean)->Unit) {
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
        Text(label,Modifier.weight(1f).padding(end=8.dp)); Switch(checked=checked,onCheckedChange=onChange)
    }
}
@Composable private fun BulletinInterval(value:Int,onChange:(Int)->Unit) {
    Text("Intervalo: $value minutos de reproducción")
    for(m in listOf(5,10,15,20,30,60)) Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
        RadioButton(selected=value==m,onClick={onChange(m)}); Text("$m minutos")
    }
}
