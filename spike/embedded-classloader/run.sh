#!/usr/bin/env bash
# Run ONLY on a disposable VM: Mindustry hosts on 0.0.0.0:6567.
set -euo pipefail
cd "$(dirname "$0")"
: "${JAVA_HOME:?Set JAVA_HOME to a Java 25 JDK}"
mode="${1:-present}"
mkdir -p "build/run-$mode/config/mods" build/runtime/native-tmp
cp build/spike-plugin.jar "build/run-$mode/config/mods/"
if [[ "$mode" != absent ]]; then cp build/tools/sql4md-sqlite.jar "build/run-$mode/config/mods/"; fi
if [[ "$mode" == slf4md ]]; then
    curl -fLsS https://github.com/xpdustry/slf4md/releases/download/v1.3.0/slf4md.jar -o "build/run-$mode/config/mods/slf4md.jar"
fi
if [[ "$mode" == collision || "$mode" == isolated ]]; then
    mkdir -p build/foreign/spike/foreign
    cat > build/foreign/spike/foreign/ForeignPlugin.java <<'JAVA'
package spike.foreign;
public class ForeignPlugin extends mindustry.mod.Plugin {}
JAVA
    "$JAVA_HOME/bin/javac" --release 17 -cp build/tools/mindustry.jar -d build/foreign build/foreign/spike/foreign/ForeignPlugin.java
    curl -fLsS https://repo.maven.apache.org/maven2/com/github/vladimir-bukhtoyarov/bucket4j-core/7.6.0/bucket4j-core-7.6.0.jar -o build/foreign-bucket.jar
    python3 - "$mode" <<'PY'
from pathlib import Path
import json, sys, zipfile
with zipfile.ZipFile(f'build/run-{sys.argv[1]}/config/mods/foreign-plugin.jar', 'w') as output:
    output.write('build/foreign/spike/foreign/ForeignPlugin.class', 'spike/foreign/ForeignPlugin.class')
    output.writestr('plugin.json', json.dumps(dict(name='foreign-plugin', main='spike.foreign.ForeignPlugin', version='1', minGameVersion='159', java=True)))
    with zipfile.ZipFile('build/foreign-bucket.jar') as source:
        for entry in source.infolist():
            if entry.filename.endswith('.class'):
                output.writestr(entry.filename, source.read(entry))
PY
fi
cp build/child.jar build/runtime/
if [[ ! -f build/runtime/model_fp16.onnx ]]; then
    curl -fLsS https://huggingface.co/onnx-community/nsfw_image_detection-ONNX/resolve/1ceb3c7fe1e9f3f2507e6df577437f23a9149fd5/onnx/model_fp16.onnx -o build/runtime/model_fp16.onnx
fi
# There is no JPEG or test resources directory at the starting commit. Use a
# reproducible orange JPEG, matching ViTClassifierTest's orange image instead.
if [[ ! -f build/runtime/test.jpg ]]; then
    cat > build/MakeImage.java <<'JAVA'
import java.awt.*;
import java.awt.image.*;
import javax.imageio.*;
import java.io.*;
class MakeImage { public static void main(String[] args) throws Exception {
    var image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB);
    var graphics = image.createGraphics();
    graphics.setColor(Color.ORANGE); graphics.fillRect(0, 0, 64, 64); graphics.dispose();
    ImageIO.write(image, "jpeg", new File(args[0]));
}}
JAVA
    "$JAVA_HOME/bin/java" -Djava.awt.headless=true build/MakeImage.java build/runtime/test.jpg
fi
work="$(pwd)/build/runtime"
server="$(pwd)/build/tools/mindustry.jar"
child_first=false
if [[ "$mode" == isolated ]]; then child_first=true; fi
cd "build/run-$mode"
# Keep the console open; an EOF input makes Mindustry spin printing prompts.
[[ -p console.fifo ]] || mkfifo console.fifo
exec 3<>console.fifo
"$JAVA_HOME/bin/java" -Xms128m -Xmx512m --enable-native-access=ALL-UNNAMED -Djava.awt.headless=true \
    "-Djava.io.tmpdir=$work/native-tmp" "-Dspike.work=$work" "-Dspike.childFirst=$child_first" \
    -jar "$server" 'host Shattered sandbox' <&3
