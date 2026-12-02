#!/bin/sh
# Uso: . scripts/env.sh && ./gradlew :app:assembleDebug
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
export JAVA_HOME="$(ls -d "$ROOT"/.tools/jdk/*/Contents/Home | head -1)"
export PATH="$JAVA_HOME/bin:$PATH"
