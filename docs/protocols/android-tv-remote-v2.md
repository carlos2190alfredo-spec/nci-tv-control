# Android TV Remote Service v2 — notas de protocolo

Implementación: `app/src/main/kotlin/com/nciautomation/tvcontrol/integration/androidtv/`
(`AndroidTvRemoteClient.kt`, `Proto.kt`, `SelfSignedCert.kt`, `PinnedTls.kt`, `AndroidTvCapabilities.kt`).

Es el protocolo que usa la app oficial Google TV para hacer de mando: Google TV, Android TV,
Chromecast con Google TV, televisores Sony/TCL/Hisense/Philips con Google TV y Nvidia Shield
(requiere el servicio «Android TV Remote Service», preinstalado en la mayoría).

## Estado de validación (leer primero)

| Qué | Estado |
|---|---|
| Números de campo de los `.proto` | **Verificado** contra el código fuente de referencia (fuentes abajo) |
| Orden de vinculación, fórmula del secreto, enmarcado varint | **Verificado** contra el código fuente de referencia |
| Comportamiento del cliente (saludo, ping, teclas, volumen, IME, lanzar apps) | **Solo simulación**: `AndroidTvRemoteSimulationTest` (12 pruebas) contra un televisor simulado escrito por nosotros a partir de las mismas fuentes |
| Hardware real | **Sin probar.** Ninguna capacidad está «verificada»: todas nacen `COMPATIBLE_PENDING_TEST` |

Un simulador escrito por el mismo equipo que el cliente solo demuestra coherencia con nuestra
lectura de la especificación, no con un televisor real.

## Fuentes consultadas (2026-12-02)

Biblioteca de referencia: **androidtvremote2** de tronikos (Apache-2.0), usada por Home Assistant.
No se copió código; se reimplementó en Kotlin a partir de la lectura de:

- https://github.com/tronikos/androidtvremote2 (README; licencia Apache-2.0)
- `src/androidtvremote2/polo.proto` — mensajes de vinculación
- `src/androidtvremote2/remotemessage.proto` — mensajes del canal de control
- `src/androidtvremote2/pairing.py` — orden de mensajes y cálculo del secreto
- `src/androidtvremote2/remote.py` — respuestas a configure/set_active/ping, máscara de funciones, IME
- `src/androidtvremote2/base.py` — enmarcado (varint)
- `src/androidtvremote2/androidtv_remote.py` — puertos y `send_launch_app_command`
- `src/androidtvremote2/certificate_generator.py` — forma del certificado de cliente

(todas en `https://raw.githubusercontent.com/tronikos/androidtvremote2/main/...`, rama `main`, leídas el 2026-12-02)

## Transporte

- Dos puertos TLS: **6467** vinculación, **6466** control (`androidtv_remote.py`: `pair_port`, `api_port`).
- El cliente presenta **certificado TLS propio** en ambos; la TV identifica al mando por esa clave.
- El certificado de la TV es autofirmado → fijamos su huella SHA-256 en el primer contacto
  (`atv_pin`, TOFU, igual que el cliente LG). Una huella distinta **no** provoca re-vinculación.
- Enmarcado: cada mensaje protobuf va precedido de su longitud en **varint** (`base.py`:
  `_EncodeVarint(len)` + `SerializeToString()`).

## Identidad del cliente

`certificate_generator.py`: RSA-2048, exponente 65537, CN = nombre del cliente, emisor = sujeto,
~10 años, SHA-256, BasicConstraints cA=true. Nosotros generamos lo mismo sin BouncyCastle: DER
escrito a mano (`Der` en `SelfSignedCert.kt`) y firma `SHA256withRSA` del JDK; número de serie
aleatorio de 63 bits (la referencia usa 1000 fijo). Se guarda en `DeviceSecrets`:
`atv_key` (PKCS#8 base64), `atv_cert` (DER base64). No es una clave de firma de la app.

## Vinculación (puerto 6467) — `polo.proto`

`OuterMessage`: `protocol_version`=1 (enviamos **2**, como `pairing.py`), `status`=2 (`STATUS_OK`=200,
`STATUS_ERROR`=400, `STATUS_BAD_CONFIGURATION`=401, `STATUS_BAD_SECRET`=402), `pairing_request`=10,
`pairing_request_ack`=11, `options`=20, `configuration`=30, `configuration_ack`=31, `secret`=40, `secret_ack`=41.

| Paso | Cliente → TV | TV → cliente |
|---|---|---|
| 1 | `pairing_request{service_name(1)="atvremote", client_name(2)}` | `pairing_request_ack{server_name(1)}` |
| 2 | `options{input_encodings(1)=[{type(1)=HEXADECIMAL(3), symbol_length(2)=6}], preferred_role(3)=INPUT(1)}` | `options` |
| 3 | `configuration{encoding(1)={3,6}, client_role(2)=INPUT(1)}` | `configuration_ack{}` → la TV muestra el código |
| 4 | `secret{secret(1)=hash}` | `secret_ack` (o `status`≠200) |

Secreto (`pairing.py`): `SHA-256(mod_cliente ‖ exp_cliente ‖ mod_TV ‖ exp_TV ‖ bytes.fromhex(código[2:]))`,
enteros en big-endian **de longitud mínima** (sin el byte 0x00 de signo de `BigInteger`). Antes de
enviar se comprueba `hash[0] == int(código[0:2], 16)`; si no coincide el código es incorrecto y no se
gasta el intento en la TV. En la app: estado `PinRequired(6, hexadecimal = true)` → `submitPin()`.
Si la TV responde ≠200 al secreto, se reinicia la vinculación (la TV muestra otro código) y se
devuelve `WrongPinException` con mensaje en español. Éxito → `atv_paired = "1"` y se abre el canal 6466.

Si una sesión ya vinculada falla con un error TLS (no de huella), se asume que la TV olvidó el
mando y se vuelve a vincular (la referencia trata `ssl.SSLError` como «requiere vinculación»;
**comportamiento real sin comprobar**).

## Canal de control (puerto 6466) — `remotemessage.proto`

`RemoteMessage`: `remote_configure`=1, `remote_set_active`=2, `remote_error`=3, `remote_ping_request`=8,
`remote_ping_response`=9, `remote_key_inject`=10, `remote_ime_key_inject`=20, `remote_ime_batch_edit`=21,
`remote_ime_show_request`=22, `remote_voice_*`=30–32, `remote_start`=40, `remote_set_volume_level`=50,
`remote_adjust_volume_level`=51, `remote_app_link_launch_request`=90.

| TV envía | Cliente hace |
|---|---|
| `remote_configure{code1(1)=funciones, device_info(2){model 1, vendor 2, app_version 6}}` | responde `remote_configure{code1 = nuestras_funciones & funciones_TV, device_info{unknown1(3)=1, unknown2(4)="1", package_name(5)="atvremote", app_version(6)="1.0.0"}}` (valores de `remote.py`) |
| `remote_set_active` | responde `remote_set_active{active(1) = funciones}` |
| `remote_ping_request{val1(1)}` (≈ cada 5 s) | responde `remote_ping_response{val1(1) = val1}` |
| `remote_start{started(1)}` | estado encendido; **marca el fin del saludo** (la referencia espera este mensaje en `async_connect`) |
| `remote_set_volume_level{volume_max(6), volume_level(7), volume_muted(8)}` | `liveVolume = (level·100/max, muted)` |
| `remote_ime_key_inject{app_info(1){counter(1), app_package(12)}, text_field_status(2){counter_field(1)}}` | `liveForegroundApp = app_package`; guarda contadores IME |
| `remote_ime_show_request{remote_text_field_status(2){counter_field(1), value(2)}}` | marca campo de texto activo |

**Máscara de funciones** (`remote.py`, `Feature`): PING 1, KEY 2, IME 4, VOICE 8, UNKNOWN_1 16, POWER 32,
VOLUME 64, APP_LINK 512. La referencia envía 623 con IME y voz activados; **nosotros enviamos 615**
(todo menos VOICE, porque no implementamos voz), equivalente a `enable_voice=False` en la referencia.
Nota: el encargo mencionaba 622 (= 623 sin PING); se descartó porque sin el bit PING la TV podría no
enviar pings, y `ping()` depende de ellos.

### Envío

- Teclas: `remote_key_inject{key_code(1), direction(2)=SHORT(3)}` (`RemoteDirection`: UNKNOWN 0,
  START_LONG 1, END_LONG 2, SHORT 3). Códigos = `KeyEvent` de Android: DPAD 19–23, BACK 4, HOME 3,
  MENU 82, INFO 165, SETTINGS 176, SEARCH 84, 0–9 = 7–16, PROG_RED/GREEN/YELLOW/BLUE 183–186,
  VOL± 24/25, MUTE 164, CH± 166/167, PLAY 126, PAUSE 127, STOP 86, REW 89, FF 90, PLAY_PAUSE 85,
  POWER 26, TV_INPUT 178, DEL 67. EXIT → BACK.
- Silencio: solo existe alternar (164). `setMute()` lo envía únicamente si el estado conocido difiere;
  con estado desconocido falla (nunca alterna a ciegas).
- Apagar: POWER es alternancia; solo se envía si `remote_start` dijo encendida.
- Apps: `remote_app_link_launch_request{app_link(1)}`. `androidtv_remote.py` envía la cadena tal cual
  si tiene esquema (`https://…`, `market://…`) y si no antepone **`market://launch?id=`** — es la forma
  recomendada por la referencia para lanzar por nombre de paquete. Hacemos lo mismo.
- Texto: `remote_ime_batch_edit{ime_counter(1), field_counter(2), edit_info(3)=[{insert(1)=1,
  text_field_status(2)={start(1)=len, end(2)=len, value(3)=texto}}]}` (forma de `send_text` en
  `remote.py`). Solo si la TV abrió un campo de texto; si no, error claro. El valor enviado
  **sustituye** el contenido del campo según la referencia (sin probar en hardware).
- Lista de apps instaladas: **no existe** en el protocolo → `listApps()` falla; la app usa un catálogo.

### Vida de la conexión

`ping()` = socket abierto y algún mensaje de la TV en los últimos 15 s (la TV hace ping ≈ 5 s; la
referencia cierra por inactividad a los 16 s). Pérdida de conexión → `Failed(motivo)`.
Escrituras: un único `synchronized` por socket, en `Dispatchers.IO`; `TCP_NODELAY` activo.
Latencia medida en simulación (loopback): mediana ≈ 0,4–0,9 ms por tecla.
