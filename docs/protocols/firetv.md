# Amazon Fire TV — API local «Fire TV Remote» (Turnstile, HTTPS 8080) — EXPERIMENTAL

Implementación: `app/src/main/kotlin/com/nciautomation/tvcontrol/integration/firetv/FireTvClient.kt`
Pruebas: `app/src/test/kotlin/com/nciautomation/tvcontrol/FireTvSimulationTest.kt` (Fire TV **simulado** sobre http, 8 pruebas).
Estado: **EXPERIMENTAL.** Amazon no documenta esta API; todo procede de ingeniería inversa de terceros. Todas las capacidades
nacen `EXPERIMENTAL` y solo pasan a «verificada» cuando el dispositivo responde 2xx en la sesión.

## Fuentes (consultadas el 2026-12-02)
1. zane-programs/reversing-with-claude-code, `fire-tv/PROTOCOL.md` (app iOS oficial) —
   https://github.com/zane-programs/reversing-with-claude-code/blob/main/fire-tv/PROTOCOL.md
2. Edx0n/firetv-remote-control-adfree, `docs/PROTOCOLO.md` — **contrastado con un Fire TV Stick real (AFTSSS)** y con la app
   Android oficial — https://github.com/Edx0n/firetv-remote-control-adfree
3. Mismo repositorio, `docs/spec-app-oficial.md`: análisis estático de la app Android oficial
   `com.amazon.storm.lightning.client.aosp` 4.9.1 (con números de línea del bundle descompilado).
4. Otros clientes con las mismas rutas (búsqueda de código `v1/FireTV/pin/display`): mase1981/uc-intg-firetv,
   hms-homelab/hms-firetv, charliehpearce/fire-tv-remote, SLC-Josh/FireTVRest.

## Coincidente en varias fuentes
- DIAL `POST http://<ip>:8009/apps/FireTVRemote` (sin `x-api-key`) reabre el servicio de 8080, que se cierra tras inactividad (2, 3).
- Cabeceras: `x-api-key: 0987654321` (valor fijo y público, igual en app oficial y terceros), `x-client-token` tras vincular,
  `x-amzn-request-id` (UUID), `Content-Type: application/json; charset=utf-8` (1, 2, 3).
- Vinculación: `POST /v1/FireTV/pin/display {"friendlyName"}` → PIN de **4 dígitos** en la TV;
  `POST /v1/FireTV/pin/verify {"pin":"1234"}` → `{"description":"<token>"}`; `description` vacío = PIN erróneo (la TV lo
  descarta y se pide otro); 429 = demasiados intentos; `{"pin":"-1"}` cancela (2, 3). Cualquier 403 posterior = token revocado (2, 3).
- Teclas: `POST /v1/FireTV?action=` `dpad_up|dpad_down|dpad_left|dpad_right|select|back|home|menu|volume_up|volume_down|mute|backspace|sleep|power|wakeup`;
  sin cuerpo = clic; `{"keyActionType":"keyDown|keyUp"}` = mantener (2, 3). Tiempo límite de la app oficial: 3 s, sin reintento (3).
- Multimedia: `POST /v1/media?action=play` (alterna; **no existe pausa/stop**), `action=scan` con
  `{"direction":"forward"|"back","durationInSeconds":"10","speed":"1"}` como **texto** (3 corrige a 1, que decía `backward`).
- Apps: `GET /v1/FireTV/appsV2` (si `status.turnstileVersion` no está vacío) o `/v1/FireTV/apps`; array con `appId`, `name`,
  `tvIconArt`/`iconArtSmallUri`, `isShortcutApp`, `appShortcutLaunchIntent`, `isInstalled` (1, 3).
  Abrir: `POST /v1/FireTV/app/<appId>`; atajos: `POST /v1/FireTV/shortcut/<encodeURIComponent(intent)>`; ajustes:
  `POST /v1/FireTV/app/settings` (3).
- Estado: `GET /v1/FireTV/status` → `osVersion, platformType, turnstileVersion`; `GET /v1/FireTV2` (o `/v1/FireTV`) →
  `isVolumeControlsSupported`, `isPropertiesApiSupported`…; `GET /v1/FireTV/properties` → `deviceType`, `osVersion`… (1, 3).
- Teclado: `GET /v1/FireTV/keyboard` → `state`; si `visible`/`text` → `POST /v1/FireTV/keyboard {"text":"<campo completo>"}`;
  si no → un carácter por `POST /v1/FireTV/text` y `action=backspace` para borrar (2, 3).

## Iconos
La API devuelve URLs del CDN de imágenes de Amazon (`https://m.media-amazon.com/images/I/….png`, ejemplo en 1). Política:
solo se aceptan URLs http(s) cuyo host sea **la IP del Fire TV**, o **https** con host exactamente `m.media-amazon.com`
(sin usuario, puerto 443). Para el CDN se pide la variante de 210 px insertando `._SX210_` antes de la extensión (3).
**Implicación de privacidad**: descargar esos iconos hace una petición a Amazon desde el teléfono (fuera de la LAN).
Si se quiere 100 % local, la UI puede omitir iconos de Fire TV.

## TLS
La app oficial confía solo en la CA «Turnstile Server» (Amazon Lab126) embebida y no comprueba el nombre del host (3).
Aquí: **TOFU** de la huella SHA-256 del certificado hoja (`ftv_pin`) + `hostnameVerifier` = IP, como en LG/Samsung.
Mejora posible: validar la cadena contra esa CA (huella DER publicada en 3:
`42e4e4644c5c58a034a8c34ecb764157f2c7704828b44a5c8750196a42b9967a`). Una de las fuentes (1) afirma que el tráfico es
HTTP sin cifrar; (2) y (3) muestran HTTPS con cadena de Amazon → se usa HTTPS.

## Supuestos / decisiones (EXPERIMENTAL)
- `connect()` queda **suspendido** en `PinRequired(4)` hasta `submitPin` correcto (máx. 120 s; al vencer, se cancela el PIN con `-1`).
  Un PIN erróneo devuelve fallo y la TV muestra uno nuevo; `submitPin` nunca reintenta.
- Teclas por clic sin cuerpo (2); la app oficial envía keyDown + keyUp 200 ms después (3). Si en hardware un clic no
  funciona, cambiar a ese par.
- `powerOff()` = `action=sleep` (suspende el Fire TV; con HDMI-CEC suele apagar la TV). `power` alterna → no se usa.
- Volumen/silencio solo se declaran si `isVolumeControlsSupported == true`; `mute` alterna (sin estado). No hay lectura de volumen.
- **No hay API de app en primer plano**: `foregroundApp()` no se implementa (queda «no disponible») y no se declara.
- `info()` → `modelName` = `properties.deviceType`, `firmware` = `osVersion`; MAC no disponible por esta API.
- `launchApp` valida el id (`[A-Za-z0-9._:-]`) para que no pueda alterar la ruta (p. ej. `/clearTokens`).
- 401/403 → token borrado, capacidad `RESTRICTED`, estado `Failed` con mensaje para volver a vincular. Respuestas ≤ 2 MB, sin redirecciones.
