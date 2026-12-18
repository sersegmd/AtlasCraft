@echo off
setlocal
REM ============================================
REM  AtlasCraft - build script (Windows)
REM  Needs only a JDK 17+ in PATH (no Maven required).
REM  Produces AtlasCraft.jar with all libraries and
REM  native libraries bundled (Windows / Linux / macOS).
REM ============================================
where javac >nul 2>nul
if errorlevel 1 (
    echo [ERROR] javac was not found. Install JDK 17+ from https://adoptium.net
    pause
    exit /b 1
)
set JAVAC=javac
set JAR=jar
if defined JAVA_HOME (
    set "JAVAC=%JAVA_HOME%\bin\javac.exe"
    set "JAR=%JAVA_HOME%\bin\jar.exe"
)

rmdir /s /q out 2>nul
rmdir /s /q buildtmp 2>nul
mkdir out buildtmp

dir /s /b src\main\java\*.java > sources.txt
%JAVAC% -encoding UTF-8 --release 17 -cp "libs/*" -d out @sources.txt
if errorlevel 1 ( del sources.txt & exit /b 1 )
del sources.txt

pushd buildtmp
for %%f in (..\libs\*.jar) do "%JAR%" xf %%f
del /s /q module-info.class >nul 2>nul
if exist META-INF\MANIFEST.MF del /q META-INF\MANIFEST.MF
xcopy /e /y /q ..\out\* . >nul
popd

%JAR% cfe AtlasCraft.jar com.mineclone.Main -C buildtmp .
if errorlevel 1 ( popd & exit /b 1 )
rmdir /s /q buildtmp
rmdir /s /q out
echo BUILD OK -^> AtlasCraft.jar
endlocal
