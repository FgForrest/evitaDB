#!/usr/bin/env python3
"""Run the repository checks for Claude Edit/Write or Codex apply_patch events."""

import json
from pathlib import Path
import re
import shutil
import subprocess
import sys

from check_editorconfig import ROOT, check, relative_path


PATCH_PATH = re.compile(r'^\*\*\* (?:Add File|Update File|Move to): (.+)$', re.MULTILINE)


def edited_paths(event):
    tool_input = event['tool_input']
    cwd = Path(tool_input.get('workdir') or event.get('cwd') or Path.cwd())
    if 'file_path' in tool_input:
        paths = [tool_input['file_path']]
    else:
        paths = PATCH_PATH.findall(tool_input['command'])
    return {path for candidate in paths if (path := relative_path(candidate, cwd)) is not None}


def lint_protos(paths):
    if not any(path.endswith('.proto') for path in paths):
        return False
    # Use the same CLI as CI, with Git Bash on Windows. The lint script reserves 3 for missing Buf/Docker.
    bash = shutil.which('bash')
    if not bash:
        print('Protobuf lint skipped locally: Bash is unavailable. CI runs tools/lint-proto.sh.', file=sys.stderr)
        return False
    result = subprocess.run([bash, 'tools/lint-proto.sh'], cwd=ROOT, stdout=subprocess.PIPE,
                            stderr=subprocess.STDOUT, text=True, errors='replace')
    if result.returncode:
        print(result.stdout, file=sys.stderr)
    return result.returncode not in (0, 3)


def main():
    try:
        paths = edited_paths(json.load(sys.stdin))
        if not paths:
            return 0
        style_failed = check(paths)
        proto_failed = lint_protos(paths)
        return 2 if style_failed or proto_failed else 0
    except (KeyError, ValueError, OSError, subprocess.CalledProcessError) as error:
        print(f'Agent edit check could not run: {error}', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
