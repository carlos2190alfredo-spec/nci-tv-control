# Integración LG webOS (SSAP)
- Conexión: `wss://IP:3001` (webOS recientes, certificado autofirmado) y si falla `ws://IP:3000`.
- Registro: mensaje `register` con manifiesto (sin firma de terceros) → la TV muestra un aviso → `registered` con `client-key`, guardada cifrada (Keystore).
- Peticiones `ssap://…`: audio, tv/canales, media.controls, applicationManager, system.launcher, tv/entradas, ime (texto), system/getSystemInfo, update/getCurrentSWInformation, connectionmanager/getinfo (MAC), notificaciones.
- Navegación/mouse/touchpad: segundo WebSocket (`getPointerInputSocket`), validado para que apunte a la misma IP.
- Encendido: Wake-on-LAN (requiere MAC y activar «Encender por Wi-Fi»/«LG Connect Apps» en la TV).
**Estado: simulación únicamente.** Modelo, generación y firmware se leen en ejecución (`info()`); no se asumen.
No se usan certificados ni identidades de terceros. No hay APIs verificadas para imagen/sonido avanzados: fase pendiente (se ofrecerá navegación asistida).

## Apps, logos y accesos directos
- `listLaunchPoints` → apps visibles de la TV (se excluyen `visible:false` y duplicados). `getForegroundAppInfo` → app activa (se refresca al abrir la pestaña y cada 5 s mientras está visible).
- **Logos:** se usan los iconos que la propia TV sirve por HTTP en la red local (`largeIcon`/`icon`). No se empaqueta ningún logo de marcas en el APK (marcas registradas). Solo se aceptan URLs cuyo host sea la IP de la TV; máx. 1 MB y 1024 px; caché en memoria y disco (7 días). Sin icono → letra sobre degradado.
- **Favoritas:** pulsación larga en una app; se guardan por TV y aparecen como accesos directos en la pantalla de Control (máx. 5).
- **Estado:** verificado con la TV simulada (iconos de prueba). **Pendiente:** confirmar en una LG real el formato/URL real de `icon`/`largeIcon` (puede variar por versión de webOS).
