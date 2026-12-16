#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")"

# Ensure Homebrew / framework Python paths are available when double-clicked from Finder
export PATH="/opt/homebrew/bin:/usr/local/bin:/Library/Frameworks/Python.framework/Versions/Current/bin:$PATH"

if command -v python3 >/dev/null 2>&1; then
    PYTHON_BIN="python3"
elif command -v python >/dev/null 2>&1; then
    PYTHON_BIN="python"
else
    echo "Error: Python 3 is required to run CourseDeck."
    echo "Install it from https://www.python.org/downloads/ or via Homebrew: brew install python"
    read -r -p "Press Return to close..."
    exit 1
fi

exec "$PYTHON_BIN" server.py --open "$@"
