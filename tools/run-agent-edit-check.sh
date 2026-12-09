#!/usr/bin/env bash
# Launch the Python hook on Unix or from Git Bash on Windows.
set -euo pipefail
script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
if command -v py >/dev/null 2>&1 && [[ "${OS:-}" == Windows_NT ]]; then
	exec py -3 "${script_dir}/agent_edit_check.py"
fi
exec python3 "${script_dir}/agent_edit_check.py"
