# QA — nci_intro.mp4 (v2, 6 s / 60 fps, 2026-12-02)
Archivo: `app/src/main/res/raw/nci_intro.mp4` (copia de `media/intro/out/delivery/nci_intro.mp4`; master en `out/master/`, no versionado).
Motivo del cambio: en un Xiaomi M2006C3MG (Helio G35) la v1 (1080×1920 @ 30 fps, 4 s, blur/filter) se veía lenta/entrecortada; se pidió más fluidez y +2 s.

## Medido (probe_video, ffprobe)
- 6,000 s · 360 frames · 60 fps · 720×1280 · H.264 **Main** nivel 4.0 · yuv420p · BT.709 (tv) · sin audio · 777 819 bytes (~760 KB, ~1 Mb/s) · faststart · keyframe cada 1,000 s (0,1,2,3,4,5 s) → **OK**
- qa_scan: decodificación completa sin errores, sin audio; avisos de "tramo negro" 0–0,93 s y 5,73–5,98 s = **intencionales** (entrada desde OLED y salida a #04060A).
- Luminancia: frame 0 y los últimos 10 frames Y=21,0 (= #04060A). Mayor salto de luminancia entre frames 2,4 (en el fundido final), segunda derivada máx. 0,74 → sin destellos ni parpadeo.
- Inspección visual: contact sheet 6×4 (`out/qa60/contact.png`), frames 0 y 359, y frames consecutivos 100–103 (trazo del marco) y 170–173 (N con cabeza de luz): avance uniforme, sin saltos. Seguro en recorte centrado 1:1 (contenido entre y≈600 y y≈1300 de 1920).

## Qué cambió
- Render 720×1280 (lienzo lógico 1080×1920 escalado; vectorial), 60 fps, 360 frames. Toda la animación en segundos (`T` en `src/brand/tokens.ts`, t = frame/fps).
- Se eliminaron `feGaussianBlur`, `filter: blur()` del texto y el blur de salida; los halos son trazos anchos translúcidos y radial-gradients.
- Easing suave (bezier / seno / spring amortiguado) en todo; empuje de cámara continuo 1,00→1,07 durante todo el plano.
- Línea de tiempo: 0–0,3 s OLED · 0,3–2,0 marco se dibuja · 1,6–3,2 N con cabeza de luz · 3,1–5,4 nodo con spring + 3 ondas (3,15/3,6/4,05) + bloom que respira · 3,2–4,3 wordmark · 3,4–4,4 filete · 3,7–4,8 lema · 3,5–4,8 barrido de brillo · 4,8–5,45 reposo del logo completo · 5,45–5,83 fundido a #04060A · 5,83–6,0 OLED puro.
- `scripts/encode.sh`: scale 720×1280, 60 fps, crf 20, Main@4.0, maxrate 3M/bufsize 6M, `-g 60 -keyint_min 60 -sc_threshold 0`.
Re-render: `cd media/intro && npx remotion render NciIntro out/master/nci_intro_master.mp4 --codec=h264 --muted --crf=14 && sh scripts/encode.sh` (Inter vía Google Fonts: requiere red).
- Estado: **APPROVED** en revisión automática + visual; no verificado en hardware real.
