#!/bin/bash
# com.github.tand0.shogio.linux.CsaMyAppBridge (エミュレータの代わりに将棋を指すプログラム) を WSL で動かす。
# TensorFlow Java の Windows 用ネイティブが無いので、WSL で動かす。
# 事前に gradlew :tool:jar :tool:copyRuntimeLibs で jar を作っておくこと。
# 接続先は CsaMyAppBridge.java に書いてある localhost:4081 (WSL の networkingMode=mirrored が前提)。
set -e
cd "$(dirname "$0")/../.."
JAVA_OPTS=${JAVA_OPTS:-"-Xmx4g"}
# Python の版が変わっても見つかるように、python3.* で探す
NV_DIR=$(ls -d "$PWD"/.venv/lib/python3.*/site-packages/nvidia 2>/dev/null | sort -V | tail -n 1 || true)
if [ "${GPU:-1}" != "0" ] && nvidia-smi -L >/dev/null 2>&1 && [ -d "$NV_DIR/cuda_nvcc" ]; then
    NV_LIBS=$(ls -d "$NV_DIR"/*/lib | paste -sd:)
    export LD_LIBRARY_PATH="/usr/lib/wsl/lib:$NV_LIBS${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
    export XLA_FLAGS="--xla_gpu_cuda_data_dir=$NV_DIR/cuda_nvcc${XLA_FLAGS:+ $XLA_FLAGS}"
    JAVA_OPTS="$JAVA_OPTS -Dorg.bytedeco.javacpp.platform.extension=-gpu"
    echo "GPU 版の TensorFlow で推論します (CPU 版にするときは GPU=0)"
else
    echo "CPU 版の TensorFlow で推論します"
fi
exec java --enable-native-access=ALL-UNNAMED --sun-misc-unsafe-memory-access=allow ${JAVA_OPTS} -cp "tool/build/libs/tool.jar:tool/build/libs/lib/*" \
    com.github.tand0.shogio.linux.CsaMyAppBridge "$@"
