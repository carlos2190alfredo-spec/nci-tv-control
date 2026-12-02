# Integración LG webOS (SSAP)
- Conexión: `wss://IP:3001` (webOS recientes, certificado autofirmado) y si falla `ws://IP:3000`.
- Registro: mensaje `register` con manifiesto (sin firma de terceros) → la TV muestra un aviso → `registered` con `client-key`, guardada cifrada (Keystore).
- Peticiones `ssap://…`: audio, tv/canales, media.controls, applicationManager, system.launcher, tv/entradas, ime (texto), system/getSystemInfo, update/getCurrentSWInformation, connectionmanager/getinfo (MAC), notificaciones.
- Navegación/mouse/touchpad: segundo WebSocket (`getPointerInputSocket`), validado para que apunte a la misma IP.
- Encendido: Wake-on-LAN (requiere MAC y activar «Encender por Wi-Fi»/«LG Connect Apps» en la TV).
**Estado: simulación únicamente.** Modelo, generación y firmware se leen en ejecución (`info()`); no se asumen.
No se usan certificados ni identidades de terceros. No hay APIs verificadas para imagen/sonido avanzados: fase pendiente (se ofrecerá navegación asistida).
