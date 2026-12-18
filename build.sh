#!/usr/bin/env bash
# ============================================
#  AtlasCraft - build script (Linux / macOS)
#  Needs only a JDK 17+ (no Maven required).
#  Produces AtlasCraft.jar with all libraries and
#  native libraries bundled (Windows / Linux / macOS).
# ============================================
set -e
cd "$(dirname "$0")"

if [ -n "$JAVA_HOME" ] && [ -x "$JAVA_HOME/bin/javac" ]; then
    JAVAC="$JAVA_HOME/bin/javac"
    JARCMD="$JAVA_HOME/bin/jar"
else
    command -v javac >/dev/null 2>&1 || {
        echo "[ERROR] javac not found. Install JDK 17+ from https://adoptium.net"
        exit 1
    }
    JAVAC="javac"
    JARCMD="jar"
fi

rm -rf out buildtmp
mkdir -p out buildtmp

find src/main/java -name '*.java' > sources.txt
"$JAVAC" -encoding UTF-8 --release 17 -cp "libs/*" -d out @sources.txt
rm sources.txt

(
    cd buildtmp
    for f in ../libs/*.jar; do "$JARCMD" xf "$f"; done
    find . -name module-info.class -delete || true
    rm -f META-INF/MANIFEST.MF
)
cp -r out/* buildtmp/
# game resources (sounds, textures, data rules, skins, assets) live at the
# jar root - without this the built jar boots silent and untextured
cp -r src/main/resources/* buildtmp/

"$JARCMD" cfe AtlasCraft.jar com.mineclone.Main -C buildtmp .
rm -rf buildtmp out
echo "BUILD OK -> AtlasCraft.jar"
