# Roku — External Control Protocol (ECP)

Implementación: `app/src/main/kotlin/com/nciautomation/tvcontrol/integration/roku/RokuEcpClient.kt`
Pruebas: `app/src/test/kotlin/com/nciautomation/tvcontrol/RokuSimulationTest.kt` (Roku **simulado**, 7 pruebas).
Estado: **implementado, verificado solo por simulación; sin hardware real.**

## Fuentes (consultadas el 2026-12-02)
1. **Oficial**: Roku Developer, *External Control Protocol* —
   https://developer.roku.com/docs/developer-program/dev-tools/external-control-api.md
2. **Comunidad**: `python-rokuecp` (librería que usa la integración Roku de Home Assistant) —
   https://github.com/ctalkington/python-rokuecp (`src/rokuecp/rokuecp.py`, `models.py`, `tests/fixtures/*.xml`).

## Verificado en la documentación oficial (1)
- HTTP en el puerto **8060**. `keypress/<KEY>` por **POST sin cuerpo**; `query/device-info` y `query/icon/<APP_ID>` por GET; `launch/<appId>` por POST.
- Nombres de tecla: `Home, Rev, Fwd, Play, Select, Left, Right, Down, Up, Back, InstantReplay, Info, Backspace, Search, Enter`;
  «algunos dispositivos, como Roku TV»: `VolumeDown, VolumeMute, VolumeUp, PowerOff`; Roku TV: `ChannelUp, ChannelDown`,
  `InputTuner, InputHDMI1-4, InputAV1`.
- Texto: `Lit_<carácter>`; UTF-8 codificado para URL (ejemplo oficial `Lit_%E2%82%AC` para «€»).
- Campos de device-info del ejemplo: `model-name`, `model-number`, `wifi-mac`, `ethernet-mac`, `network-type`,
  `user-device-name`, `software-version`, `software-build`, `power-mode`, `supports-find-remote`.
  Desde Roku OS 15.0: `supports-tv-power-control`, `supports-audio-volume-control`.
- **Roku OS 14.1+**: *Settings > System > Advanced system settings > Control by mobile apps* debe estar en «Enabled» para
  `keypress`, `keydown`, `keyup`, `query/icon` (y otros). Si no, el dispositivo **rechaza con un error HTTP**; la doc. no fija el
  código («puede variar por dispositivo»). Tratamos 401/403 como restricción con mensaje en español (Configuración > Sistema >
  Configuración avanzada del sistema > Control por aplicaciones móviles); otros códigos quedan como error genérico.
- La doc. actual indica que ECP **no debe enviarse desde plataformas de terceros (p. ej. apps móviles)** en el contexto de
  publicación de apps en la Roku Streaming Store. Es una política de Roku; técnicamente el canal sigue disponible si el usuario
  activa el control por apps móviles. **Riesgo de producto a revisar.**

## Tomado de la comunidad (2) — no aparece en la página oficial actual
- `GET /query/apps` → `<apps><app id=".." type="appl|tvin" version="..">Nombre</app>…</apps>` (fixtures de python-rokuecp).
- `GET /query/active-app` → `<active-app><app id="12" …>Netflix</app></active-app>`; en el inicio, `<app>Roku</app>` sin `id`
  (lo devolvemos como `null`).
- Campos `is-tv`, `friendly-device-name` en device-info (usados por python-rokuecp).
- Entradas de TV como apps `type="tvin"` (`tvinput.hdmi1`, `tvinput.dtv`…). Cambio de entrada: usamos la tecla oficial
  `InputHDMIn`/`InputTuner`/`InputAV1` cuando el id lo permite; si no, `POST /launch/<id>` (como python-rokuecp).

## Supuestos / decisiones
- Espacio en `Lit_`: se envía `%20` (python-rokuecp usa `+`, que en una ruta podría llegar literal).
- `RemoteKey.MENU/INFO/SETTINGS` → `Info` (tecla «*» de opciones). `EXIT` → `Back`. Dígitos → `Lit_n` (solo útiles en teclados).
- `setMute(m)` envía `VolumeMute` (alterna; ECP no permite fijar el estado). Play/pausa y PowerOff tampoco se reintentan.
- Iconos: `http://<ip>:8060/query/icon/<id>` (servido por el propio Roku). Requiere «Control por apps móviles».
- `ping()` = `GET /query/active-app` con 2 s de límite total y sin reintento.
- XML leído con expresiones regulares (sin DOM/DTD → sin riesgo XXE); respuestas limitadas a 1 MB; sin redirecciones.

## Pendiente con hardware
Código HTTP exacto con «Control por apps móviles» desactivado; `is-tv` en firmwares actuales; comportamiento de `query/icon`.
