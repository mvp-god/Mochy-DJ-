# Mochi DJ Agent System 1.0
Infraestructura de desarrollo, no componente de la APK.
El agente principal de Codex coordina seis perfiles de .codex/agents/. Cada TOML define nombre, descripción e instrucciones. En clientes locales compatibles, Codex puede cargar estos perfiles; otros entornos pueden usar sus instrucciones como roles explícitos. No equivale a seis procesos permanentes ni configura por sí solo Codex Cloud.
## Invocación
Abrir una tarea Codex nueva en esta rama o una descendiente. Pedir: "Lee AGENTS.md y docs/agent-system/PROJECT_STATE.md. Delega investigación, diagnóstico y QA a subagentes en paralelo cuando sea útil. Espera sus resultados y coordina la implementación en archivos no solapados. Verifica y registra el estado. No publiques un release sin autorización."
Si el cliente no admite perfiles personalizados, delegar a subagentes disponibles con las instrucciones de los TOML; si no permite delegación, ejecutar las fases secuencialmente e informarlo.
## Flujo
1. Coordinador verifica rama, objetivo y alcance.
2. Research consulta fuentes; debugger explora el código; audio_fm interviene cuando aplica.
3. Coordinador revisa evidencia; developer implementa cambios acotados con pruebas.
4. QA revisa y ejecuta pruebas; release comprueba resultados y artefactos. El coordinador integra y comunica.
5. Documentar estado. Solicitar aprobación para cambios de CI, firma, versiones, push o publicación según AGENTS.md.
## Entorno
El workflow base usa JDK 21, SDK Android 37 y NDK 27.0.12077973, submódulos y Gradle wrapper. Comprobar versiones reales en la rama elegida. Compilación: ./gradlew :app:compileArm64FossDebugKotlin. Pruebas: ./gradlew :app:testArm64FossDebugUnitTest. Si faltan SDK, red o dependencias, registrar el bloqueo. No cambiar CI para ocultarlo.
## Seguridad y automatización
Los agentes heredan permisos de la sesión; sus instrucciones no son un sandbox. No usar claves de firma ni secretos en sesiones de agentes. No activar automatización API, auto-fix con escritura ni publicación automática sin configuración separada y revisión de permisos/costes. Mantener workflows existentes intactos.
Referencias oficiales: https://learn.chatgpt.com/docs/agent-configuration/subagents y https://learn.chatgpt.com/docs/agent-configuration/agents-md
