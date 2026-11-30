#!/bin/bash
# ============================================================================
# Run script for order-enrichment example (multi-input via envelope)
#
# This example enriches an order by joining with customer data (credit/tier)
# and inventory data (stock levels), then applies tiered discounts.
#
# The transformation declares 3 named inputs (order, customers, inventory).
# The engine receives a single JSON envelope on stdin and splits it into
# the named inputs automatically.
#
# Usage:
#   ./run-test.sh                 Run once with test data, then exit
#   ./run-test.sh --interactive   Start engine, send test data, keep running
#                                 (paste JSON envelope lines to process more,
#                                  Ctrl+D to stop)
# ============================================================================
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../../.." && pwd)"
# CB15: resolve the newest jar; a pinned name dies at every bump.
ENGINE_JAR="$(ls -t "$PROJECT_ROOT"/modules/engine/build/libs/utlxe-*.jar 2>/dev/null | head -n 1)"
[ -n "$ENGINE_JAR" ] || { echo "no utlxe-*.jar — run ./gradlew :modules:engine:jar" >&2; exit 1; }
BUNDLE="$SCRIPT_DIR"
TEST_INPUT="$SCRIPT_DIR/transformations/enrich-order/test-input-envelope.json"

PORT=18091

if [ ! -f "$ENGINE_JAR" ]; then
    echo "Engine jar not found at $ENGINE_JAR"
    echo "Build it with: ./gradlew :modules:engine:jar"
    exit 1
fi

if [ "${1:-}" = "--interactive" ]; then
    echo "Starting engine in interactive mode on port $PORT..."
    echo "Send a JSON envelope with keys: order, customers, inventory"
    echo "Ctrl+D to stop."
    echo ""
    (jq -c . "$TEST_INPUT"; cat) | java -jar "$ENGINE_JAR" --bundle "$BUNDLE" --admin-port $PORT
else
    echo "Running order-enrichment example (3 inputs via envelope)..."
    echo ""
    OUTPUT=$(jq -c . "$TEST_INPUT" | java -jar "$ENGINE_JAR" --bundle "$BUNDLE" --admin-port $PORT 2>/dev/null)
    echo "$OUTPUT" | jq .
    echo ""
    echo "Done. To run interactively: $0 --interactive"
fi
