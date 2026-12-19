# Guía de integración Android

## Contratos y decisiones
- Mantener base 3.0 `51b70446aecdf882f16a6a9c889d98751bfa4b25`, package `com.mvpgod.mochydj`, firma y schema; nuevo código visual, nombres visibles y recursos. No tocar radio, audio, módulo API, CrossMix, Fish, caché, locución, MusicBrainz ni servicios. No karaoke.
- Inicio: aprovechar LaunchGate, LaunchIntroOverlay, launchMarkTarget y el destino medido de Home. Ensamble con capas y AVD estático de respaldo, una sola animación de apertura, sin espera artificial; animar en CPU/GPU mediante transformación de capa. Si la aplicación ya está lista, acortar el ensamble y entregar el control. Respetar duración de Android y accesibilidad.
- Logo adaptativo: 108dp con símbolos dentro de zona central 66dp. PNG para exportación; vector nativo preferente. Revisar máscara circular y squircle; notificación monocroma requiere prueba de legibilidad a 24dp.
- Ambient: elegir defaults Original, Dynamic, AMOLED, Cinema. Reutilizar la extracción de color ya disponible; cachear por identidad del artwork, descartar respuestas antiguas. Fondo en capas de rutas/gradientes y oscurecimiento, no decodificar video adicional. Los PNG de respaldo son alternativos, no requieren cargar todos juntos. El GIF original sólo referencia.
- Liquid Glass: degradado, tinte, borde fino, brillos y estados sobre un fondo de contraste. Reutilizar GlassKit/BlurEffectCache y perfiles existentes si se habilita blur. No introducir captura de cada tarjeta, refracción real ni sombreado per-frame ilimitado. Refracción simulada = reflejo direccional y borde luminoso; sin filtro costoso. Baja calidad usa tinte sólido.
- Qore Motion: motion.json centraliza curvas y tiempos; usar MochyMotion/AppMotion y shared transitions existentes. No animar fuera de primer plano. 60 / 90 / 120 Hz son objetivos de dispositivo (16.67/11.11/8.33 ms por frame), no garantías.
- Lyra: estado real del host, speech RMS/mic RMS disponibles, nunca simular amplitud. Activación y silencio vía preferencia existente, gesto 3 s con confirmación y arrastre independiente. Animación de proceso diferenciada, sin progreso ficticio. LyraWaveView.kt es un ejemplo Android View aislado; usar Compose existente al integrar.
- Player: reutilizar flagship, hoja compartida, cola/letras, video/canvas y flujo de carátula. Mantener fallback y controles existentes hasta comprobar una sustitución. No duplicar audio o video; no introducir decodificadores.
- Local: UI original inspirada en navegación funcional de la referencia; conservar data source y motor. Indexar por orden real, paginar, metadatos FLAC reales y escaneo determinista. Sin servicios duplicados.
- Home: HeroCarousel, Gacha, Lyra, lista de más escuchadas real, recomendación e historial sin cambiar lógica.
- Settings: módulo existente, no sustitución de URLs/contratos ni monetización. Mantener atribuciones visibles, API, credenciales, llaves, IDs y esquemas. Tema claro requiere auditoría de todos los colores hardcodeados antes de activarlo.

## Pruebas pendientes de Android
Compilación ARM64 FOSS Debug, mínimo 963 regresiones de 3.0, nuevos casos; APK ARM64 Release con certificado de proyecto. Capturas en Infinix X6873 (Android 16), 360/390/600 dp, escala de texto 1.3x/2x, TalkBack, RTL si se habilita, contraste por track, apertura en frío/cálida, vídeo/Canvas con FF fallback, saltos rápidos, Lyra escuchando y locutando, crossmix/no audio-drop, Bluetooth/DAC, suspensión de animaciones, energía y temperatura. Comprobar P50/P95 tiempos de cuadro en 60/90/120 Hz, APK y memoria (no hay datos físicos en esta fase).

## Referencias oficiales consultadas
- SplashScreen: https://developer.android.com/develop/ui/views/launch/splash-screen
- Adaptive icons: https://developer.android.com/develop/ui/compose/system/icon_design_adaptive
- Compose animation: https://developer.android.com/develop/ui/compose/animation/quick-guide
- Shared transitions: https://developer.android.com/develop/ui/compose/animation/shared-elements
- Material3: https://developer.android.com/develop/ui/compose/designsystems/material3
- Palette: https://developer.android.com/develop/ui/views/graphics/palette-colors
- Blur API31: https://developer.android.com/develop/ui/views/layout/custom-views/custom-drawing
