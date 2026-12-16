# Estado persistente de Mochi DJ
Actualizado: 2026-12-16. Base de esta infraestructura: mochi-dj-2.6.5-smart-radio, commit 0bf096f1cebb2ee2d264094a28d3d9efba2fc62b.
CI & Debug Build 49778809133 y Release ARM64 49778809252: exitosos según GitHub. El workflow exige al menos 714 pruebas sin fallos ni omitidos; comprobar los informes para afirmar la cifra real. La validación de escucha y latencia en dispositivo no se deduce de CI.
## Acuerdos vigentes
- Conservar créditos originales Mochy y GPL-3.0; mantener identidad original en la interfaz.
- Radio nativa única anclada a canción inicial, Studio Edition, listas fluidas, rechazo persistente, sin fuentes de relleno arbitrario. Véase docs/mochi-dj-2.6.5-smart-radio.md.
- Mantener FM, restauración de volumen, ducking, crossmix, caché de voz, Fish Audio y fallback Android TTS; no degradar rendimiento ni rutas DAC.
- Investigar documentación y casos similares antes de implementar; no duplicar módulos. Registrar evidencia y limitaciones.
## Siguiente objetivo: 2.6.6
Solicitud recuperada de la conversación del 16/12: añadir al menú contextual de tres puntos en la pantalla principal/Mis canciones las acciones de no recomendar pista y canal/artista, reutilizando la política de rechazo que ya existe en las listas. Mejorar recomendaciones solo si se conserva estructura y fluidez. Verificar código y comportamiento real antes de definir cambios adicionales. No se da por implementado ni compilado.
## Registro de cada tarea
Actualizar este archivo al finalizar: fecha, rama, commit base y final, objetivo, cambios, decisiones, fuentes, comandos, resultados reales, fallos pendientes, enlaces CI y pruebas manuales. No guardar secretos, datos personales ni información de cuentas. Consultar también la documentación específica de cada versión.
