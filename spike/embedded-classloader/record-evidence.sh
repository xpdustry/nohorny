#!/usr/bin/env bash
# Auxiliary capture commands, consolidated after the original VM was deleted.
# Run on the disposable VM after all run.sh modes. Does not launch Mindustry.
set -euo pipefail
cd "$(dirname "$0")"
: "${JAVA_HOME:?Set JAVA_HOME to a Java 25 JDK}"
capture_dir="${1:-build/captured-evidence}"
mkdir -p "$capture_dir"
capture_dir="$(cd "$capture_dir" && pwd)"
cat > build/VersionProbe.java <<'JAVA'
class VersionProbe {
    public static void main(String[] args) throws Exception {
        Class.forName("com.xpdustry.nohorny.natives.NativeClassifier", false,
                new java.net.URLClassLoader(new java.net.URL[]{java.nio.file.Path.of(args[0]).toUri().toURL()}));
    }
}
JAVA
"$JAVA_HOME/bin/javac" --release 17 -d build build/VersionProbe.java
set +e
docker run --rm -v "$PWD/build:/spike:ro" --entrypoint java eclipse-temurin:21-jre \
    -cp /spike VersionProbe /spike/runtime/cache/nohorny-natives-0.1.0.jar > "$capture_dir/java21.log" 2>&1
probe_exit=$?
set -e
printf 'java21-exit=%s\n' "$probe_exit" > "$capture_dir/java21-exit.txt"
{
    uname -a
    lscpu
    free -b
    "$JAVA_HOME/bin/java" -version
    sha256sum build/tools/mindustry.jar build/tools/sql4md-sqlite.jar build/runtime/cache/*.jar \
        build/runtime/model_fp16.onnx build/runtime/test.jpg
    unzip -p build/tools/sql4md-sqlite.jar META-INF/maven/org.xerial/sqlite-jdbc/pom.properties
} > "$capture_dir/environment.txt" 2>&1
# These optional-artifact hashes were not captured in the original experiment.
sha256sum build/run-slf4md/config/mods/slf4md.jar build/foreign-bucket.jar \
    build/run-collision/config/mods/foreign-plugin.jar > "$capture_dir/optional-artifact-hashes.txt"
unzip -p build/run-slf4md/config/mods/slf4md.jar META-INF/maven/org.slf4j/slf4j-api/pom.properties \
    > "$capture_dir/slf4j-version.txt"
python3 - "$capture_dir" <<'PY'
from pathlib import Path
import sys
import zipfile

prefixes = ["tools/jackson/", "com/fasterxml/jackson/", "org/flywaydb/", "org/bouncycastle/",
            "io/github/bucket4j/", "com/github/benmanes/caffeine/", "com/zaxxer/hikari/", "org/slf4j/"]
with (Path(sys.argv[1]) / "jar-inventory.txt").open("w") as output:
    for path in [Path("build/tools/mindustry.jar"), Path("build/tools/sql4md-sqlite.jar"),
                 Path("build/run-slf4md/config/mods/slf4md.jar")]:
        with zipfile.ZipFile(path) as archive:
            for prefix in prefixes:
                matches = [name for name in archive.namelist()
                           if name.startswith(prefix) and name.endswith(".class")]
                output.write(f"{path.name} {prefix} {len(matches)} classes\n")
PY
