#!/usr/bin/env pwsh
# UTL-X Engine (UTLXE) wrapper script for Windows PowerShell

$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$LibDir = Join-Path $ScriptDir "modules\engine\build\libs"

# CB15: resolve the most recently built utlxe-*.jar instead of pinning a version -- a pinned
# version silently keeps running the previous release's jar after a bump.
$JarPath = Get-ChildItem -Path (Join-Path $LibDir "utlxe-*.jar") -ErrorAction SilentlyContinue |
    Sort-Object LastWriteTime -Descending | Select-Object -First 1 -ExpandProperty FullName

if (-not $JarPath) {
    Write-Error "Error: no engine JAR found in $LibDir"
    Write-Host "Please run '.\gradlew.bat :modules:engine:jar' first" -ForegroundColor Yellow
    exit 1
}

# EB25: the same two variables as deploy/docker/Dockerfile.engine, with one deliberate
# difference noted below. See books/engine-azure appendix B, and ch10 ("Why ZGC").
if (-not $env:UTLXE_HEAP_SIZE) { $env:UTLXE_HEAP_SIZE = "3072m" }
if (-not $env:JAVA_OPTS) {
    # NOT UseContainerSupport: Linux-only, and Windows JVMs reject it outright.
    $env:JAVA_OPTS = "-XX:+UseZGC -XX:+ZGenerational -XX:+AlwaysPreTouch"
}

# -split on whitespace: JAVA_OPTS is a list of flags, each its own argument to java.
$JvmArgs = @("-Xmx$($env:UTLXE_HEAP_SIZE)") + ($env:JAVA_OPTS -split '\s+' | Where-Object { $_ })

& java @JvmArgs -jar $JarPath $args
