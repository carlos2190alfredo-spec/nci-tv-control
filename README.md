# NCI TV Control — *Every TV. One Control.*
Desarrollado por [NCI Automation](https://nciautomation.com). © NCI Automation. All rights reserved.

App Android nativa (Kotlin + Jetpack Compose) para controlar Smart TV por Wi-Fi, sin cuentas, sin anuncios,
sin servidores. **Estado: v0.1.0 — Fases 0–3 parciales.** Ver [PROJECT_STATUS.md](PROJECT_STATUS.md).

## Qué funciona hoy (y con qué nivel de evidencia)
| Función | Estado |
|---|---|
| Compila, APK debug y release (R8) | ✅ verificado |
| Descubrimiento SSDP/UPnP de TV | ✅ implementado · ⏳ sin probar en tu red real |
| LG webOS: vinculación, volumen, canales, apps, entradas, teclado, touchpad, botones | 🧪 verificado **solo por simulación**; pendiente de hardware real |
| Multi-TV, renombrar, persistencia, IP cambiada, olvidar vinculación | ✅ implementado · ⏳ sin probar en hardware |
| Samsung, Android TV, Sony, Roku, Fire TV, VIDAA | ❌ no implementado (se detectan, se marcan «Integración pendiente») |
| Asistente de voz, automatizaciones, casting, duplicación, widgets, air mouse, Room/Hilt | ❌ no implementado |

## Compilar
```bash
. scripts/env.sh        # usa el JDK 17 local de .tools/
./gradlew :app:assembleDebug :app:testDebugUnitTest
```
APKs en `dist/`. El de release **no está firmado** (no se creó clave de distribución sin tu autorización).
Requisitos: Android 7.0+ (API 24). SDK de compilación 37.2, target 36.

## Documentación
[ARCHITECTURE.md](ARCHITECTURE.md) · [LG_INTEGRATION.md](LG_INTEGRATION.md) · [DEVICE_COMPATIBILITY.md](DEVICE_COMPATIBILITY.md) ·
[SECURITY.md](SECURITY.md) · [TEST_REPORT.md](TEST_REPORT.md) · [PROTOCOL_RESEARCH.md](PROTOCOL_RESEARCH.md) · [LICENSES.md](LICENSES.md)
