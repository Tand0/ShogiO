#!/bin/bash
#
# A004DBSearch (DB の局面を今の評価関数と探索で読み直し、探索値を保存する) を WSL で動かす。
# TensorFlow Java には Windows 用のネイティブライブラリが無いので WSL で動かす。
#
# 準備 (Windows 側で 1 回):
#   gradlew :tool:copyRuntimeLibs     (tool/build/libs に tool.jar と lib/ を作る)
#
# 実行 (WSL で):
#   ./tool/src/run_search.sh                          (app.db.total と app.db.middle を 100 万局面ずつ、深さ 1)
#   ./tool/src/run_search.sh limit=1000 threads=8     (引数は 名前=値)
#   ./tool/src/run_search.sh db=app.db.remain limit=500000
#
# 引数: db, limit, depth, son, factory, threads, model (A004DBSearch の説明を参照)
# GPU: NVIDIA の GPU が使える場合は、GPU 版の TensorFlow で推論する (GPU=0 で CPU 版にする)。
#      CUDA と cuDNN は .venv の nvidia パッケージ (pip の tensorflow[and-cuda]) のものを使う
# 環境変数 SEARCH_CLASS: 動かすクラス (標準: A004DBSearch。A005DBOverlook が、自分を WSL で動かすときに使う)
# 結果: 元の DB と同じフォルダの「元の名前_search.db」の searchtable
#
set -e
# config.properties を app/src/main/assets から読むので、プロジェクトのルートで動かす
cd "$(dirname "$0")/../.."
#
# メモリは WSL の割り当てに合わせて変える (JAVA_OPTS で上書きできる)
JAVA_OPTS=${JAVA_OPTS:-"-Xmx4g"}
#
# GPU を使うか決める (nvidia-smi で GPU が見えて、.venv に CUDA のライブラリがある場合)
# Python の版が変わっても見つかるように、python3.* で探す
NV_DIR=$(ls -d "$PWD"/.venv/lib/python3.*/site-packages/nvidia 2>/dev/null | sort -V | tail -n 1 || true)
if [ "${GPU:-1}" != "0" ] && nvidia-smi -L >/dev/null 2>&1 && [ -d "$NV_DIR/cuda_nvcc" ]; then
    # WSL の GPU ドライバ (libcuda) を先に見る (/lib/x86_64-linux-gnu の libcuda では GPU が見つからない)
    NV_LIBS=$(ls -d "$NV_DIR"/*/lib | paste -sd:)
    export LD_LIBRARY_PATH="/usr/lib/wsl/lib:$NV_LIBS${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
    # GPU 用のコードを作るときに使う libdevice の場所
    export XLA_FLAGS="--xla_gpu_cuda_data_dir=$NV_DIR/cuda_nvcc${XLA_FLAGS:+ $XLA_FLAGS}"
    # javacpp に GPU 版のネイティブライブラリ (tensorflow-core-native-*-linux-x86_64-gpu.jar) を読ませる
    JAVA_OPTS="$JAVA_OPTS -Dorg.bytedeco.javacpp.platform.extension=-gpu"
    echo "GPU 版の TensorFlow で推論します (CPU 版にするときは GPU=0)"
else
    echo "CPU 版の TensorFlow で推論します"
fi
#
# --enable-native-access: TensorFlow (javacpp) がネイティブライブラリを読むときの警告を出さない
# --sun-misc-unsafe-memory-access=allow: protobuf (TensorFlow の依存) が sun.misc.Unsafe を使うときの警告を出さない (JDK 23 以降のオプション)
exec java --enable-native-access=ALL-UNNAMED --sun-misc-unsafe-memory-access=allow ${JAVA_OPTS} -cp "tool/build/libs/tool.jar:tool/build/libs/lib/*" \
    "${SEARCH_CLASS:-com.github.tand0.shogio.tool.A004DBSearch}" "$@"
