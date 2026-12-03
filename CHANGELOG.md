# Changelog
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
