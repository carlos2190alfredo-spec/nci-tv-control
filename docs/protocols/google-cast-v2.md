# Google Cast v2 — notas de protocolo

Implementación: `app/src/main/kotlin/com/nciautomation/tvcontrol/integration/cast/CastClient.kt`
(reutiliza `Proto.kt` y `PinnedTls.kt` de `integration/androidtv/`).

Para Chromecast clásicos y dispositivos solo-Cast (altavoces, TV con «Chromecast built-in» sin
Android TV). **No hay cruceta ni teclas**: Cast controla apps receptoras, no el sistema.

## Estado de validación

| Qué | Estado |
|---|---|
| `CastMessage` (números de campo, enums) | **Verificado** contra `cast_channel.proto` de Chromium/Open Screen |
| Espacios de nombres, `sender-0`/`receiver-0`, tipos y cargas JSON | **Verificado** contra pychromecast |
| Comportamiento del cliente | **Solo simulación**: `CastSimulationTest` (8 pruebas) contra un receptor simulado propio |
| Hardware real | **Sin probar.** Capacidades nacen `COMPATIBLE_PENDING_TEST` |

## Fuentes consultadas (2026-12-02)

- https://chromium.googlesource.com/openscreen/+/refs/heads/main/cast/common/channel/proto/cast_channel.proto
- pychromecast (https://github.com/home-assistant-libs/pychromecast, rama `master`):
  `pychromecast/socket_client.py`, `pychromecast/const.py`, `pychromecast/controllers/receiver.py`,
  `pychromecast/controllers/media.py`, `pychromecast/controllers/heartbeat.py`, `pychromecast/config.py`

## Transporte

- TLS al puerto **8009**, certificado autofirmado del dispositivo → huella SHA-256 fijada en el primer
  contacto (`cast_pin`, TOFU). Sin certificado de cliente.
- Cada mensaje: **longitud de 4 bytes big-endian** (`struct.pack(">I", …)` en `socket_client.py`) +
  `CastMessage` protobuf.
- `CastMessage`: `protocol_version`=1 (`CASTV2_1_0`=0), `source_id`=2, `destination_id`=3, `namespace`=4,
  `payload_type`=5 (`STRING`=0, `BINARY`=1), `payload_utf8`=6, `payload_binary`=7, `continued`=8,
  `remaining_length`=9. Usamos solo STRING + `payload_utf8` (JSON).
- Origen `sender-0`, plataforma `receiver-0` (`const.py: PLATFORM_DESTINATION_ID`).

## Espacios de nombres y mensajes

| Namespace | Uso |
|---|---|
| `urn:x-cast:com.google.cast.tp.connection` | `{"type":"CONNECT"}` / `{"type":"CLOSE"}` (a `receiver-0` y al `transportId` de la app) |
| `urn:x-cast:com.google.cast.tp.heartbeat` | `PING` ↔ `PONG`. pychromecast hace ping cada 10 s y da por muerta la conexión a los 20 s; nosotros cada 5 s y ventana de 15 s |
| `urn:x-cast:com.google.cast.receiver` | `GET_STATUS` → `RECEIVER_STATUS`; `LAUNCH {appId}` (error: `LAUNCH_ERROR`); `STOP {sessionId}`; `SET_VOLUME {volume:{level 0..1}}` o `{volume:{muted}}` |
| `urn:x-cast:com.google.cast.media` | al `transportId`: `GET_STATUS` → `MEDIA_STATUS` (`status[0].mediaSessionId`, `playerState`, `currentTime`); `PLAY`/`PAUSE`/`STOP`/`SEEK` con `mediaSessionId` |

Las peticiones llevan `requestId`; la respuesta lo repite. `RECEIVER_STATUS`: `status.volume.{level,muted}`
→ `liveVolume` (0..1 → 0..100); `status.applications[0].{appId, displayName, sessionId, transportId}` →
`liveForegroundApp` = appId (null si no hay app o `isIdleScreen`), `foregroundAppName` = displayName.

## Decisiones

- `powerOff()`: **Cast no tiene apagado.** Se envía `STOP` con el `sessionId` de la app en ejecución
  (el dispositivo vuelve al fondo de pantalla; el televisor puede entrar en reposo por CEC/inactividad).
  Sin app abierta → error explicativo (no se finge un apagado).
- `key()`: solo `PLAY_PAUSE` (→ PAUSE/PLAY según `playerState`). Cruceta, BACK, HOME, etc. → error honesto.
- `media()`: REWIND/FAST_FORWARD = `SEEK` ±10 s desde `currentTime` (sin probar en hardware).
- `volumeUp/Down`: ±5 sobre el último nivel conocido (`SET_VOLUME`).
- `listApps()`: el protocolo no lista apps → error; el catálogo vive en la capa de app.

## Identificadores de app Cast (verificados en `pychromecast/config.py`, 2026-12-02)

| App | appId |
|---|---|
| YouTube | `233637DE` |
| Default Media Receiver (reproductor genérico de Google) | `CC1AD845` |
| Backdrop (fondo de pantalla en espera) | `E8C28D3C` |
| Plex | `06ee44ee-e7e3-4249-83b6-f5d0b6f07f34_1` |
| DashCast | `84912283` |
| BubbleUPnP | `3927FA74` |
| Audible | `25456794` |
| BBC iPlayer | `5E81F6DB` |
| BBC Sounds | `D350F6A9` |
| Home Assistant Lovelace | `A078F6B0` |
| Shaka Player | `07AEE832` |

Otros:
- Spotify `CC32E753`: citado en un hilo de la comunidad de Home Assistant (Spotcast) y en constantes de
  bibliotecas Go de Cast; **no** está en pychromecast. Confianza media.
- Netflix: el identificador que circula (`CA5E8412`) **no se pudo confirmar** en ninguna fuente hoy;
  no lo incluyas en el catálogo sin probarlo en un dispositivo.
