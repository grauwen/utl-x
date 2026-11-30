@echo off
set SCRIPT_DIR=%~dp0
set LIB_DIR=%SCRIPT_DIR%..\build\libs

REM CB15: newest jar, not a pinned version - see the shell script above.
set "JAR="
for /f "delims=" %%F in ('dir /b /o-d "%LIB_DIR%\utlxe-*.jar" 2^^>nul') do (
    if not defined JAR set "JAR=%LIB_DIR%\%%F"
)

if not defined JAR (
    echo Error: no utlxe JAR found in %LIB_DIR%
    echo Run 'gradlew :modules:engine:jar' first
    exit /b 1
)

REM EB25: same two variables as Dockerfile.engine. NOT UseContainerSupport --
REM Linux-only; Windows JVMs reject it outright.
if not defined UTLXE_HEAP_SIZE set "UTLXE_HEAP_SIZE=3072m"
if not defined JAVA_OPTS set "JAVA_OPTS=-XX:+UseZGC -XX:+ZGenerational -XX:+AlwaysPreTouch"

java -Xmx%UTLXE_HEAP_SIZE% %JAVA_OPTS% -jar "%JAR%" %*