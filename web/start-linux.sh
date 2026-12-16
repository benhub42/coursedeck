#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")"

if command -v python3 >/dev/null 2>&1; then
    PYTHON_BIN="python3"
elif command -v python >/dev/null 2>&1; then
    PYTHON_BIN="python"
else
    echo "Error: Python 3 is required to run CourseDeck."
    echo "Install it via your package manager (e.g., sudo apt install python3)."
    exit 1
fi

exec "$PYTHON_BIN" server.py --open "$@"
