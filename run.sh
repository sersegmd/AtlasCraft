#!/usr/bin/env bash
# ============================================
#  AtlasCraft - run script (Linux / macOS)
#  Requires Java 17 or newer: https://adoptium.net
# ============================================
cd "$(dirname "$0")" || exit 1
if ! command -v java >/dev/null 2>&1; then
    if [ -n "$JAVA_HOME" ] && [ -x "$JAVA_HOME/bin/java" ]; then
        JAVA="$JAVA_HOME/bin/java"
    else
        echo "[ERROR] Java was not found. Install JDK/JRE 17+ from https://adoptium.net"
        exit 1
    fi
else
    JAVA="java"
fi
exec "$JAVA" -XX:+IgnoreUnrecognizedVMOptions --enable-native-access=ALL-UNNAMED -Xms512M -Xmx2G -jar AtlasCraft.jar "$@"
