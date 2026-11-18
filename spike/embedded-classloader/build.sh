#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
: "${JAVA_HOME:?Set JAVA_HOME to a Java 25 JDK}"
export PATH="$JAVA_HOME/bin:$PATH"
mkdir -p build/plugin build/child build/tools
curl -fLsS https://github.com/Anuken/Mindustry/releases/download/v159/server-release.jar -o build/tools/mindustry.jar
curl -fLsS https://github.com/xpdustry/sql4md/releases/download/v2.1.1/sql4md-sqlite.jar -o build/tools/sql4md-sqlite.jar
mvn -B -q dependency:build-classpath -Dmdep.outputFile=build/classpath.txt
python3 - <<'PY'
from pathlib import Path
entries = Path('build/classpath.txt').read_text().strip().split(':')
with Path('build/plugin/artifacts.txt').open('w') as manifest:
    for entry in entries:
        path = Path(entry)
        relative = entry.split('/.m2/repository/', 1)[1]
        base = 'https://maven.xpdustry.com/releases/' if relative.startswith('com/xpdustry/') else 'https://repo.maven.apache.org/maven2/'
        manifest.write(f'{path.name}\t{base}{relative}\n')
PY
javac --release 25 -Xlint:all -cp build/tools/mindustry.jar -d build/plugin $(find src/plugin -name '*.java')
javac --release 25 -Xlint:all -cp "build/plugin:build/tools/mindustry.jar:build/tools/sql4md-sqlite.jar:$(cat build/classpath.txt)" -d build/child $(find src/child -name '*.java')
cp resources/plugin/plugin.json build/plugin/
jar --create --file build/spike-plugin.jar -C build/plugin .
jar --create --file build/child.jar -C build/child .
