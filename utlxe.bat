@echo off
REM UTL-X Engine (UTLXE) wrapper script for Windows

setlocal

REM Get the directory where this script is located
set "SCRIPT_DIR=%~dp0"
set "LIB_DIR=%SCRIPT_DIR%modules\engine\build\libs"

REM CB15: resolve the most recently built utlxe-*.jar instead of pinning a version -- a
REM pinned version silently keeps running the previous release's jar after a bump.
set "JAR_PATH="
for /f "delims=" %%F in ('dir /b /o-d "%LIB_DIR%\utlxe-*.jar" 2^>nul') do (
    if not defined JAR_PATH set "JAR_PATH=%LIB_DIR%\%%F"
)

if not defined JAR_PATH (
    echo Error: no engine JAR found in %LIB_DIR%
    echo Please run 'gradlew.bat :modules:engine:jar' first
    exit /b 1
)

REM EB25: the same two variables as deploy/docker/Dockerfile.engine, with one deliberate
REM difference noted below.
if not defined UTLXE_HEAP_SIZE set "UTLXE_HEAP_SIZE=3072m"
REM NOT UseContainerSupport: Linux-only, and Windows JVMs reject it outright.
if not defined JAVA_OPTS set "JAVA_OPTS=-XX:+UseZGC -XX:+ZGenerational -XX:+AlwaysPreTouch"

java -Xmx%UTLXE_HEAP_SIZE% %JAVA_OPTS% -jar "%JAR_PATH%" %*
