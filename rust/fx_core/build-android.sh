#!/usr/bin/env bash
set -euo pipefail

# Compila libfx_core.so para arm64-v8a y x86_64 usando cargo-ndk
# Requisitos previos:
#   rustup target add aarch64-linux-android x86_64-linux-android
#   cargo install cargo-ndk

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
JNI_LIBS_OUT="${SCRIPT_DIR}/../../app/src/main/jniLibs"

cd "${SCRIPT_DIR}"
cargo ndk \
  -t arm64-v8a \
  -t x86_64 \
  -o "${JNI_LIBS_OUT}" \
  build --release

echo "Bibliotecas nativas generadas en ${JNI_LIBS_OUT}"
