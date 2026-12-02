# Estado del proyecto — 2026-12-02
Perfil APEX: PROFESSIONAL. Registro persistente: este archivo + `docs/adr/`.

## Fases
| Fase | Resultado |
|---|---|
| 0 Investigación | **GO CONDICIONAL** — protocolo LG escrito desde conocimiento previo, **no contrastado hoy** con la documentación de LG/Home Assistant (ver PROTOCOL_RESEARCH.md) |
| 1 Infraestructura | **GO** — proyecto, toolchain local, Keystore, repositorio, tema |
| 2 Descubrimiento | **GO CONDICIONAL** — SSDP implementado y revisado; sin prueba contra TV real; mDNS/Cast/DIAL-completo pendientes |
| 3 Integración LG | **GO CONDICIONAL** — 14 pruebas pasan contra un LG *simulado*; **cero pruebas en hardware real** |
| 4–13 | No iniciadas (ver backlog) |

## Prueba en el teléfono (bloqueada, requiere acción tuya)
Teléfono por ADB: Xiaomi M2006C3MG, Android 10. `adb install` falló con `INSTALL_FAILED_USER_RESTRICTED`:
en *Opciones de desarrollador* activa **«Instalar vía USB»** (y «Depuración USB (ajustes de seguridad)») y acepta el aviso en pantalla. Después: `adb install -r dist/nci-tv-control-0.1.0-debug.apk`.

## Riesgos abiertos
1. **Manifiesto SSAP sin firma**: la TV podría conceder menos permisos de los pedidos. Se mostrará en «Más → Capacidades» qué responde de verdad.
2. **Wake-on-LAN**: depende de MAC (se lee de la TV con `getinfo`, no verificado) y de la opción «Encender por Wi-Fi» de cada webOS.
3. **Conexión manual**: el id es `ip:<ip>` (no persistente ante cambio de IP). Mejorar usando MAC tras conectar.
4. Sin firma de release, sin Baseline Profiles, sin mediciones de rendimiento: **ningún objetivo de latencia está demostrado**.

## Backlog priorizado
1. Probar LG real (tú + yo con logcat) → ajustar manifiesto/permisos/MAC. 2. mDNS + auto-reconexión al abrir. 3. Persistencia con Room + migraciones.
4. Samsung (Tizen WS), Android TV Remote v2, Roku ECP (la más simple). 5. Automatizaciones/escenas. 6. Identidad visual completa (3 direcciones) y splash.
7. Benchmarks/Baseline Profile. 8. Firma y AAB.

## Rediseño visual (2026-12-02)
Logo v2 (N de un trazo + nodo luminoso) y UI «consola de cristal ambiental» (docs/brand/BRAND.md). Revisada en **emulador contra una TV LG simulada** (`scripts/fake_lg_tv.py`, capturas en docs/screenshots/): descubrimiento manual, vinculación, control, apps, touchpad. No probada aún en el teléfono real ni con una LG real.
