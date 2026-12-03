# Changelog
## 0.4.3 — 2026-12-03
- **Corrige la descarga desde la app**: la verificación de firma del APK descargado rechazaba por error la actualización («no coincide con la app instalada») en algunos teléfonos. Ahora lee las firmas por los dos métodos de Android; la actualización descarga, verifica y abre el instalador. Probado de punta a punta en emulador.
## 0.4.2 — 2026-12-03
- La ventana de actualización muestra las novedades en texto limpio (sin símbolos de Markdown) y mantiene los botones «Descargar e instalar» y «Cerrar» siempre visibles, también con el teléfono en horizontal.
## 0.4.1 — 2026-12-03
- **Ventana de actualización**: al abrir la app, si hay una versión nueva en GitHub aparece una ventana con el número de versión, las novedades y dos botones: «Descargar e instalar» (descarga con progreso, verifica el archivo y abre el instalador) y «Cerrar». Si la cierras, vuelve a avisar la próxima vez que abras la app mientras no actualices. También disponible en Más › Actualizaciones.
## 0.4.0 — 2026-12-03
- **Intro más fluida y 2 s más larga (6 s)**: renderizada a 60 fps / 720×1280 sin desenfoques costosos y reproducida con preparación asíncrona (sin congelar la interfaz al abrir).
- **Teclado en vivo**: al enfocar un campo de texto en la TV (LG lo detecta solo) aparece un cuadro en la app; cada letra llega a la TV al instante; «Enter/Buscar» envía y cierra el teclado. En las demás marcas, botón «Escribir en vivo» (Más › Teclado).
- **«En pantalla» veraz**: ya no muestra un ecualizador «reproduciendo» de adorno. Muestra Reproduciendo / En pausa / Cargando y el título SOLO si el propio dispositivo lo informa (Cast, Roku); en LG, Samsung, Android TV y Fire TV muestra «Abierta en la TV». TV en reposo → «Pantalla apagada» (LG).
- **Idioma**: Auto (el del teléfono) / Español / English (Más › Idioma).
- **Pantalla del teléfono**: atenuar tras 5/10/15 min sin tocar y dejar que el teléfono se bloquee a los 20 min de inactividad (con la app abierta).
- **Apagado automático de la TV**: por inactividad del control o por temporizador (15 min – 2 h); funciona con la app cerrada (alarma del sistema).
- **Búsqueda profunda** de TVs que no se anuncian solas (solo la /24 de tu red, solo a petición, reglas estrictas para evitar falsos positivos).
- **Seguridad**: APK publicado ya no es depurable y va minimizado (R8); verificación de paquete, versión y firma del APK descargado antes de instalar; sin copias de seguridad/transferencia de datos; sin trazas de depuración en la versión publicada. Ver `docs/security/AUDIT-0.4.0.md`.
## 0.3.1 — 2026-12-02
- Aviso de nueva versión en segundo plano: comprobación cada ~6 h (solo con internet, también tras reiniciar) y notificación que abre la hoja de actualización.
## 0.3.0 — 2026-12-02
- Video de bienvenida animado de 4 s con el logo NCI (Remotion, `media/intro/`); se puede saltar y desactivar.
- Touchpad en tiempo real: sin pérdida de movimientos lentos, aceleración tipo portátil, TCP_NODELAY en todas las conexiones a la TV, envío cada 10 ms.
- Ajustes de sensibilidad (Más › Sensibilidad): velocidad del cursor, aceleración, desplazamiento y joystick.
- Logos oficiales de las apps (ficha de Google Play) para Netflix, Prime Video, Disney+, YouTube, Spotify…; arreglo de iconos LG con host `lgsmarttv.lan`.
- Actualizaciones dentro de la app desde GitHub Releases: aviso al abrir, descarga verificada por SHA-256 e instalador del sistema.
- Interfaz: deslizadores propios, transición de profundidad entre pantallas, fondo que «respira» al abrir.
## 0.2.1 — 2026-12-02
Conexión estable (sin caídas cada 20 s), app en pantalla en vivo, adaptadores Android TV y Cast conectados.
## 0.1.0 — 2026-12-02
Primera versión: descubrimiento SSDP, cliente LG webOS (simulado), multi-TV con nombres persistentes, UI Compose, Keystore, 14 pruebas.
