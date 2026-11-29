#!/bin/bash

# Test script to verify stdlib integration
echo "Testing UTL-X Standard Library Integration"
echo "=========================================="

# Build the project
echo "1. Building project..."
./gradlew build -x test || {
    echo "❌ Build failed"
    exit 1
}

echo "✅ Build successful"

# Run stdlib integration tests
echo "2. Running stdlib integration tests..."
./gradlew :modules:core:test --tests "*StandardLibraryIntegrationTest*" || {
    echo "❌ Integration tests failed"
    exit 1
}

echo "✅ Integration tests passed"

# Try to build CLI with stdlib functions
echo "3. Building CLI..."
./gradlew :modules:cli:jar || {
    echo "❌ CLI build failed"
    exit 1
}

echo "✅ CLI build successful"

# Test the functions command
echo "4. Testing functions command..."
# CB15: resolve the newest jar rather than naming a version — a pinned name dies at every
# bump and silently runs the previous build until it does. The manifest carries the version.
CLI_JAR="$(ls -t modules/cli/build/libs/cli-*.jar 2>/dev/null | head -n 1)"
[ -n "$CLI_JAR" ] || { echo "no cli-*.jar — run ./gradlew :modules:cli:jar" >&2; exit 1; }
java -jar "$CLI_JAR" functions --help || {
    echo "❌ Functions command failed"
    exit 1
}

echo "✅ Functions command working"

echo ""
echo "🎉 All tests passed! Standard library successfully integrated into UTL-X CLI and interpreter."
echo ""
echo "Try these commands:"
echo "  ./utlx functions"
echo "  ./utlx functions --module string"
echo "  ./utlx functions --search date"