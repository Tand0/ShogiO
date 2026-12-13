#!/bin/bash
#
# A004DBSearch (DB の局面を今の評価関数と探索で読み直し、探索値を保存する) を WSL で動かす。
# TensorFlow Java には Windows 用のネイティブライブラリが無いので WSL で動かす。
#
# 準備 (Windows 側で 1 回):
#   gradlew :tool:copyRuntimeLibs     (tool/build/libs に tool.jar と lib/ を作る)
#
# 実行 (WSL で):
#   ./tool/src/run_search.sh                          (app.db.total を 100000 局面、深さ 1)
#   ./tool/src/run_search.sh limit=1000 threads=8     (引数は 名前=値)
#   ./tool/src/run_search.sh db=app.db.remain limit=500000
#
# 引数: db, limit, depth, son, factory, threads, model (A004DBSearch の説明を参照)
# 結果: 元の DB と同じフォルダの「元の名前_search.db」の searchtable
#
set -e
# config.properties を app/src/main/assets から読むので、プロジェクトのルートで動かす
cd "$(dirname "$0")/../.."
#
# メモリは WSL の割り当てに合わせて変える (JAVA_OPTS で上書きできる)
JAVA_OPTS=${JAVA_OPTS:-"-Xmx4g"}
#
# --enable-native-access: TensorFlow (javacpp) がネイティブライブラリを読むときの警告を出さない
# --sun-misc-unsafe-memory-access=allow: protobuf (TensorFlow の依存) が sun.misc.Unsafe を使うときの警告を出さない (JDK 23 以降のオプション)
exec java --enable-native-access=ALL-UNNAMED --sun-misc-unsafe-memory-access=allow ${JAVA_OPTS} -cp "tool/build/libs/tool.jar:tool/build/libs/lib/*" \
    com.github.tand0.shogio.tool.A004DBSearch "$@"
