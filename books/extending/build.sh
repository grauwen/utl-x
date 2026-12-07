#!/bin/bash
# Build "UTL-X — Adding Formats and Functions" (PDF) from the Typst sources.
#
# Usage: ./build.sh
# Output: UTL-X Adding Formats and Functions.pdf, at the book root and committed to git --
#         the same convention the other books in this series follow. books/README.md records
#         an intention to move compiled output under dist/ (gitignored) and commit only the
#         released PDF; when that migration happens, this script moves with the others.

set -e
cd "$(dirname "$0")"

OUTPUT="UTL-X Adding Formats and Functions.pdf"

echo "=== Building \"$OUTPUT\" ==="
typst compile main.typ "$OUTPUT"

if command -v pdfinfo >/dev/null 2>&1; then
    PAGES=$(pdfinfo "$OUTPUT" 2>/dev/null | awk '/^Pages:/{print $2}')
else
    PAGES=$(mdls -name kMDItemNumberOfPages "$OUTPUT" 2>/dev/null | sed 's/.*= //')
fi

SIZE=$(ls -l "$OUTPUT" | awk '{printf "%.1f MB", $5/1048576}')

echo "  $OUTPUT — ${PAGES:-?} pages, $SIZE"
echo ""
echo "Done."
