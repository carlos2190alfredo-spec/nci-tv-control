# Arquitectura
Monolito modular en un único módulo `:app` con paquetes por capa (proporcionalidad: ADR-001).

```
core/          modelos, contrato TvAdapter, LanGuard         (JVM puro)
discovery/     SsdpScanner, parsers, PortProbe                (JVM puro)
integration/lg SsapCodec, LgWebOsClient, capacidades, WoL     (JVM puro → probado con servidor simulado)
security/      SecretStore (Keystore AES-GCM), credenciales
data/          TvRepository (JSON), LocalNetwork (bind a Wi-Fi, MulticastLock)
ui/            MainViewModel (flujo unidireccional, StateFlow) + Compose
```
Regla: `core`, `discovery` e `integration` no importan Android (salvo `LocalNetwork`/`security`), de modo que cada adaptador nuevo se prueba en JVM.

## ADR
- **ADR-001** Un módulo, no 30: la lista de módulos de la directiva se adoptará cuando exista un segundo adaptador real que justifique dividir (`integration-*`).
- **ADR-002** `minSdk 24` (no 23): Compose Material3 1.5 declara minSdk 24 (manifest merger lo exige). Android 7.0 estaba permitido por la directiva. `compileSdk 37.2` lo exige AndroidX actual; `targetSdk 36` se mantiene hasta implementar `ACCESS_LOCAL_NETWORK` (Android 17) con prueba en dispositivo.
- **ADR-003** Sin Hilt ni Room todavía: una entidad y un ViewModel no justifican KSP/Hilt (riesgo de compatibilidad con AGP 9). Migrar a Room cuando existan escenas/grupos/historial. Credenciales siempre fuera de la BD (Keystore).
- **ADR-004** Toolchain local en `.tools/` (JDK 17 Temurin + Gradle 9.9.3, checksum SHA-256 verificado) porque Homebrew en Intel compilaría desde fuente y actualizaría 30 paquetes ajenos.
- **ADR-005** Capacidades dinámicas: todas nacen «compatible, pendiente de prueba»; solo pasan a «verificado» cuando la TV responde a esa llamada.
- **ADR-006** Cleartext permitido a nivel de app (webOS antiguo usa ws:// 3000) pero restringido por código a IPs locales (`LanGuard`).
