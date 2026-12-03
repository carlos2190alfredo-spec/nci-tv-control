#!/bin/sh
# Codifica la entrega para Android (gama baja) desde el master de Remotion: 720x1280 @ 60 fps, 6.000 s.
# H.264 Main@4.0, yuv420p, BT.709, sin audio, GOP de 1 s, faststart.
cd "$(dirname "$0")/.." && mkdir -p out/delivery && ffmpeg -loglevel error -y -i out/master/nci_intro_master.mp4 -an \
  -vf "scale=720:1280:flags=lanczos,fps=60" -c:v libx264 -preset slow -crf 20 -tune animation \
  -profile:v main -level 4.0 -pix_fmt yuv420p -maxrate 3M -bufsize 6M \
  -g 60 -keyint_min 60 -sc_threshold 0 -bf 2 -r 60 \
  -colorspace bt709 -color_primaries bt709 -color_trc bt709 -color_range tv \
  -movflags +faststart out/delivery/nci_intro.mp4 && cp out/delivery/nci_intro.mp4 ../../app/src/main/res/raw/nci_intro.mp4
