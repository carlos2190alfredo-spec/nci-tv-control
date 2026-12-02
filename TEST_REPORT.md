# Informe de pruebas — 2026-12-02
`./gradlew :app:testDebugUnitTest` → **14/14 correctas** (7 de protocolo/parsers + 7 contra un LG **simulado** con MockWebServer: emparejamiento, reconexión con client-key, rechazo, errores 401/returnValue=false → capacidades, socket de puntero, IP no local, sin conexión).
`assembleDebug`, `assembleRelease` (R8 + shrink) y `lintDebug`: correctos.
**No ejecutado:** pruebas instrumentadas, UI, hardware LG real, Android antiguo/moderno en dispositivo (instalación en el teléfono bloqueada por MIUI), rendimiento, batería, pérdida de paquetes, router/IP/red cambiantes, TV idénticas, casos múltiples. NOT_RUN ≠ PASS.
