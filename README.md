# ProAudioRack Ultra — Android (Kotlin + Compose + Media3)

Rack de audio DSP de 5 módulos para Infinix HOT 40 Pro (Helio G99, arm64-v8a, Android 13/14).
Paquete: `com.proaudiorack.dsp` · minSdk 29 · target/compile 34.

## Versiones
JDK 17 · AGP 8.5.2 · Kotlin 2.0.21 (plugin Compose) · Compose BOM 2024.10.00 · Media3 1.4.1 · Shizuku 13.1.5 · Gradle 8.7.

## Cómo compilar
- **Android Studio**: abre esta carpeta, deja que sincronice Gradle y pulsa Run (ABI arm64-v8a).
- **GitHub Actions**: sube el contenido a un repositorio; `.github/workflows/build-apk.yml` genera el APK debug (`ProAudioRack-Ultra-apk`).
- La firma usa `app/debug.keystore` (alias `androiddebugkey`, contraseña `android`) con firmas V1/V2/V3, así cada APK se instala encima del anterior.

## Estructura
- `engine/` motor DSP en coma flotante (cero asignaciones en el hilo de audio), modelos y exportador offline AAC 320 kbps.
- `player/` reproductor Media3 con el DSP insertado, servicio en primer plano y generador de calibración.
- `capture/` captura global por Shizuku (REMOTE_SUBMIX) o MediaProjection.
- `ui/` 15 skins, perilla profesional, telemetría a 90/120 FPS sin recomposición, módulo de fase/time-alignment, LADO 1 • DSP y LADO 2 • CONTROLES.

## Captura global
1. Instala y activa Shizuku, concede el permiso desde LADO 2 e inicia la captura.
2. Alternativa sin Shizuku: «INICIAR (MEDIAPROJECTION)» (captura el audio de apps que lo permitan).

## Notas
- Los archivos de música se abren en solo lectura; la exportación va a `Music/ProAudioRack_Processed`.
- No hay `gradlew`/`gradle-wrapper.jar`: usa Android Studio o `gradle` 8.7 instalado.
