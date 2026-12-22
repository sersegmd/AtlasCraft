@echo off
setlocal
REM ============================================
REM  AtlasCraft - run script (Windows)
REM  Requires Java 17 or newer: https://adoptium.net
REM ============================================
where java >nul 2>nul
if errorlevel 1 (
    echo [ERROR] Java was not found. Install JDK/JRE 17+ from https://adoptium.net
    pause
    exit /b 1
)
java -XX:+IgnoreUnrecognizedVMOptions --enable-native-access=ALL-UNNAMED -Xms512M -Xmx2G -jar "%~dp0AtlasCraft.jar" %*
if errorlevel 1 pause
endlocal
