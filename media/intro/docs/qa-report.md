# QA — nci_intro.mp4 (2026-12-02)
Archivo: `app/src/main/res/raw/nci_intro.mp4` (copia de `media/intro/out/delivery/nci_intro.mp4`; master en `out/master/`, no versionado).
- probe_video: 4,000 s · 120 frames · 30 fps · 1080×1920 · H.264 High 4.1 yuv420p · BT.709 · sin audio · 696 KB · faststart → **OK**
- qa_scan: decodificación completa, sin audio; avisos de "tramo negro" 0–0,20 s y 3,73–3,97 s = **intencionales** (entrada desde OLED y salida para fundir con la app).
- Luminancia: frame 0 y frames 114–119 en Y≈21–22 (= #04060A); sin destellos (un único encendido del nodo y un barrido suave).
- Inspección visual: contact sheet 6×2 (`out/qa/contact.png`), primer y último frame revisados. Defecto corregido: punto residual del extremo redondeado del trazo en el frame 0.
- Estado: **APPROVED** (rúbrica interna 92/100; no es certificación externa).
Re-render: `cd media/intro && npm i && npx remotion render NciIntro out/master/nci_intro_master.mp4 --codec=h264 --muted --crf=18` y luego el ffmpeg de `scripts/encode.sh`.
