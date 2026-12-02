# Seguridad y privacidad
- Sin cuentas, anuncios, rastreadores ni servidores; permisos: INTERNET, ACCESS_NETWORK_STATE, ACCESS_WIFI_STATE, CHANGE_WIFI_MULTICAST_STATE.
- Credenciales: AES-256-GCM con clave no exportable en Android Keystore; `allowBackup=false`.
- TLS: **no** se desactiva la validación. Certificado autofirmado de la TV → fijación de huella SHA-256 en el primer contacto (TOFU, iniciado por el usuario); si cambia, la conexión se rechaza.
- Cleartext `ws://` solo hacia IPs privadas/locales (`LanGuard`, probado). Riesgo documentado: en webOS antiguo el canal 3000 no está cifrado.
- SSDP: el LOCATION solo se consulta si su host coincide con quien respondió; no hay escaneo de puertos masivo (solo 1 IP manual indicada por el usuario).
- Comandos tipo «toggle» nunca se reintentan automáticamente.
- Pendiente: revisión independiente (G8), pruebas de fuzzing de parsers, ofuscación verificada del release.
