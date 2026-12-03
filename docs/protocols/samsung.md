# Samsung Tizen — Smart View remote (WebSocket) + REST + UPnP

Implementación: `app/src/main/kotlin/com/nciautomation/tvcontrol/integration/samsung/SamsungTizenClient.kt`
Pruebas: `app/src/test/kotlin/com/nciautomation/tvcontrol/SamsungSimulationTest.kt` (TV **simulada** sobre ws/http, 9 pruebas).
Estado: **implementado, verificado solo por simulación; sin hardware real.** Samsung no publica documentación oficial de este canal.

## Fuentes (consultadas el 2026-12-02)
1. `samsungtvws` (xchwarze/samsung-tv-ws-api, LGPL-3.0; la usa Home Assistant `samsungtv`) —
   https://github.com/xchwarze/samsung-tv-ws-api (`samsungtvws/connection.py`, `remote.py`, `rest.py`, `event.py`, `helper.py`).
2. couch-remote, `docs/PROTOCOL.md` — https://github.com/HelgeSverre/couch-remote — **probado contra QE55Q65AAUXXC (2021, Tizen 6.0)**.
3. Toxblh/samsung-tv-control, `src/helpers.ts` (formato de `ed.apps.icon` y `action_type` según `app_type`).
4. dckiller51/astrion-custom-dashboard, `SamsungProtocol.kt` (UPnP, `imageBase64`, ids de apps conocidos).
5. Referencias de `ProcessMouseDevice` (`LeftClick`): roberodin/ha-samsungtv-custom (samsungctl), balmli/com.samsung.smart.
6. Foro de desarrolladores Samsung (sin documentación oficial del canal): https://forum.developer.samsung.com/t/remote-control-launch-tv-apps-via-websocket-interface/36812

## Coincidente en varias fuentes (alta confianza)
- URL: `wss://<ip>:8002/api/v2/channels/samsung.remote.control?name=<base64(nombre)>&token=<token>`; TVs sin token:
  `ws://<ip>:8001/...` (1, 2). TLS autofirmado → aquí: **TOFU** de la huella SHA-256 (`ss_pin`) + `hostnameVerifier` = IP.
- Primera conexión: aviso Permitir/Denegar; tras aceptar, `ms.channel.connect` con `data.token` (guardado en `ss_token`);
  denegar → `ms.channel.unauthorized` (1, 2). Eventos ignorados al inicio: `ed.edenTV.update`, `ms.voiceApp.hide`,
  `ms.remote.touchEnable/Disable` (1). `ms.channel.timeOut` lo citan otras implementaciones (4); se trata como plazo vencido.
- Teclas: `{"method":"ms.remote.control","params":{"Cmd":"Click","DataOfCmd":"KEY_…","Option":"false","TypeOfRemote":"SendRemoteKey"}}` (1, 2).
  Probadas en (2): `KEY_UP/DOWN/LEFT/RIGHT/ENTER/RETURN/HOME/VOLUP/VOLDOWN/SOURCE/1-5`.
- Texto: `SendInputString` (`Cmd` = base64, `DataOfCmd` = "base64") y `SendInputEnd` (1, 2). Según (2) **reemplaza** el
  contenido del campo → mantenemos un búfer y enviamos el texto completo en cada cambio (también para borrar).
  Antes del primer envío se emite `custom.remote.textReceived` a `broadcast` como hace (1) («algunos TV lo exigen»).
- Puntero: `ProcessMouseDevice` con `Cmd:"Move"`, `Position:{x,y,Time:"0"}` (relativo) y `Cmd:"LeftClick"` (1, 2, 5).
- REST `GET http://<ip>:8001/api/v2/` → `device.{name, modelName, model, OS, TokenAuthSupport, wifiMac, PowerState}` (2);
  `GET /api/v2/applications/<id>` → `{id,name,running,visible}` o 404; `POST` lanza la app (1, 2).
- UPnP RenderingControl en 9197, `controlURL` `/upnp/control/RenderingControl1` en el TV probado de (2):
  `GetVolume/SetVolume/GetMute/SetMute`, `InstanceID 0`, `Channel Master`.

## Con reservas
- `ed.installedApp.get` (lista de apps: `appId`, `name`, `app_type`, `icon`) y `ed.apps.icon` (`data.iconPath` →
  `data.imageBase64`): formato coincidente en (1, 3, 4), pero **(2) y otros proyectos informan que los modelos ~2020+ no
  responden**. Por eso: espera de 4 s; si no hay respuesta, sondeo REST de ~9 ids de tienda conocidos (4) y la capacidad queda
  como «Navegación asistida». Sin respuesta tampoco hay iconos (`appIcon` → null).
- `ed.apps.launch`: `action_type` DEEP_LINK si `app_type == 2`, si no NATIVE_LAUNCH (3). (2) indica que su TV lo **ignora**;
  por eso **abrimos primero por REST** (`POST /api/v2/applications/<id>`, respuesta comprobable) y solo si falla usamos el WS.
  Esto invierte el orden pedido inicialmente (WS → REST) a propósito.
- Azul = `KEY_CYAN` (4, mandos Samsung clásicos); `samsungtvws` usa `KEY_BLUE`. **Verificar en hardware.**
- `firmwareVersion` en `/api/v2/`: no aparece en el ejemplo de (2); si falta se muestra `OS + versión de API`.
- La ruta UPnP `/upnp/control/RenderingControl1` es la del TV de (2); lo correcto sería leerla del descriptor
  `http://<ip>:9197/dmr`. Se sondea al conectar (2 s): si no responde, no se declaran `VOLUME_SET/VOLUME_READ`.

## App activa
No existe una API de «app en primer plano». `foregroundApp()` consulta por REST la **última app abierta desde NCI** y la
devuelve solo si `visible == true`; en otro caso `null`. Por eso **no** se declara `Feature.FOREGROUND_APP`.

## Otras decisiones
- `setMute` usa UPnP `SetMute` (absoluto) si existe; si no, `KEY_MUTE` (alterna). `KEY_POWER` también alterna. Las órdenes WS
  no tienen acuse y **nunca** se reintentan.
- `ping()` = socket vivo + `GET /api/v2/` con 2 s. Iconos: caché LRU en memoria (48) y máx. 1 MB por icono.
- Respuestas REST limitadas a 1 MB; sin redirecciones; todas las conexiones pasan por `LanGuard`.
- Denegado: mensaje con la ruta *Configuración > General > Administrador de dispositivos externos > Administrador de conexión de
  dispositivos* (ruta habitual en Tizen; el texto exacto varía por año → **verificar**).
