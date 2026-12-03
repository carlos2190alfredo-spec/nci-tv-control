# Auditoría defensiva — NCI TV Control 0.4.0
Alcance: código de la app en este repositorio (revisión estática + pruebas unitarias + ejecución en emulador contra una TV simulada). Criticidad: MEDIA (controla dispositivos de la red doméstica; guarda claves de vinculación; se actualiza sola desde GitHub). **No es un pentest independiente ni una certificación; ningún software es «imposible de hackear».**

Etiquetas: COMPROBADO (ejecutado/leído y citado) · INFERIDO · NO EVALUADO.

## Controles existentes (verificados en el código)
| Control | Estado | Evidencia |
|---|---|---|
| Solo IPs privadas (LAN) para hablar con TVs | COMPROBADO | `core/LanGuard.kt`, usado por adaptadores y `PortProbe` |
| Claves de vinculación cifradas con Android Keystore (AES-GCM) | COMPROBADO | `security/SecretStore.kt` |
| TLS con fijación de huella en primer uso (TOFU) para Android TV/Fire TV/Cast | COMPROBADO (simulación) | `integration/androidtv/PinnedTls.kt`, pruebas `*SimulationTest` |
| Descarga de actualizaciones solo de hosts de GitHub, sin redirecciones a otros hosts, límite de tamaño, SHA-256 | COMPROBADO | `update/UpdateChecker.kt`, `UpdateCheckerTest` |
| Sin secretos en logs | COMPROBADO | búsqueda de `log(`/`Log.` con key/token/pin: sin resultados |

## Cambios de esta versión
| ID | Hallazgo previo | Severidad | Cambio | Verificación |
|---|---|---|---|---|
| S-1 | El APK publicado era **depurable** (`android:debuggable=true`): permite adjuntar depurador / `run-as` con USB-debug | MEDIUM | Se publica la variante release (`debuggable=false`, R8, recursos reducidos). Se firma con la clave de depuración estándar ya existente (la misma de las versiones instaladas) para que las actualizaciones sigan funcionando; **no se creó ninguna clave nueva** | `aapt2 dump badging`: sin `application-debuggable`; `apksigner`: mismo certificado SHA-256 que 0.3.1; emulador: app release funciona (conexión, teclado, ajustes) |
| S-2 | Un APK descargado se confiaba solo por el SHA-256 de la API (si la API no lo traía, no había comprobación) | MEDIUM | `ApkVerifier`: paquete = propio, `versionCode` mayor, mismo certificado de firma que la app instalada, antes de ofrecer «Instalar» | `ApkVerifierTest` (4 casos) |
| S-3 | Sin reglas explícitas de copia de seguridad/transferencia (Android 12+) | LOW | `data_extraction_rules.xml` excluye todo + `fullBackupContent=false` | manifiesto compilado |
| S-4 | Trazas `Log.d/v` en la versión publicada | LOW | Eliminadas por R8 (`proguard-rules.pro`) | revisión de reglas |
| S-5 | La búsqueda profunda podría marcar routers/NAS como TVs (puertos 3000/8080 genéricos) | LOW | Reglas estrictas (varias señales o confirmación HTTP) y solo la /24 propia a petición | `SubnetSweepTest` |
| S-6 | Alarma del apagado automático: receptor no exportado, sin datos de entrada, ejecuta solo si el estado guardado lo ordena | INFO | `SleepReceiver` (`exported=false`) | prueba en emulador: la orden `turnOff` llegó a la TV simulada con la app cerrada |

## Riesgos residuales (honestos)
1. **Firma**: la clave de firma es la de depuración estándar (no es secreta: cualquiera con ese archivo estándar podría firmar un APK que Android aceptaría como actualización *si el usuario lo instala manualmente*). Mitigación real = clave de publicación propia guardada fuera del repositorio + migración de firma; requiere decisión y permiso del dueño. **Pendiente.**
2. **Tráfico sin cifrar en la LAN** con Roku (HTTP), LG puerto 3000 y Samsung 8001 cuando la TV no ofrece TLS: lo impone el protocolo del fabricante; un atacante dentro de tu Wi-Fi podría observarlo/alterarlo. Mitigación: red Wi-Fi de confianza.
3. **Cero pruebas con hardware real** de Android TV, Cast, Fire TV, Samsung y Roku (solo simulación). NO EVALUADO en equipos reales.
4. El apagado programado depende de que el sistema respete la alarma (ahorro de energía agresivo de algunos fabricantes puede retrasarla).
5. Dependencias no auditadas con herramienta SCA (OSV/Dependabot) en esta sesión: NO EVALUADO.

Recomendación (criticidad MEDIA): antes de distribuir ampliamente, revisión independiente y firma de publicación propia.
