#!/bin/bash
# com.github.tand0.shogio.fight.TuneMatch (探索の設定を変えた版どうしの対局) を WSL で動かす。tool\run_tune.bat から呼ぶ。
# 事前に gradlew :tool:jar :tool:copyRuntimeLibs で jar を作っておくこと。
# jar は最初に記録のフォルダへ写して使うので、対局中にビルドしても影響しない。
# 新しい jar で始めからやり直すときは、記録のフォルダ (tool/build/fight/tune) を別の名前に変える。
set -e
cd "$(dirname "$0")/../.."
OUT=tool/build/fight/tune
mkdir -p "$OUT"
rm -f "$OUT/stop"
if [ ! -d "$OUT/jar" ]; then
    rm -rf "$OUT/jar.tmp"
    cp -r tool/build/libs "$OUT/jar.tmp"
    mv "$OUT/jar.tmp" "$OUT/jar"
fi
exec java -Xmx512m -cp "$OUT/jar/tool.jar:$OUT/jar/lib/*" com.github.tand0.shogio.fight.TuneMatch "$@" >> "$OUT/run.log" 2>&1
