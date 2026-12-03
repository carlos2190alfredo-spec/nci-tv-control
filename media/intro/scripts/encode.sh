#!/bin/sh
# Codifica la entrega para Android desde el master de Remotion.
cd "$(dirname "$0")/.." && mkdir -p out/delivery && ffmpeg -loglevel error -y -i out/master/nci_intro_master.mp4 -an -c:v libx264 -preset slow -crf 19 -tune animation \
  -pix_fmt yuv420p -profile:v high -level 4.1 -r 30 -colorspace bt709 -color_primaries bt709 -color_trc bt709 -color_range tv \
  -movflags +faststart out/delivery/nci_intro.mp4 && cp out/delivery/nci_intro.mp4 ../../app/src/main/res/raw/nci_intro.mp4
