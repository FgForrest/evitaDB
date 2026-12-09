#!/usr/bin/env python3
"""Run the repository checks for Claude Edit/Write or Codex apply_patch events."""

import json
from pathlib import Path
import re
import shutil
import subprocess
import sys

from check_editorconfig import ROOT, check, relative_path


PATCH_PATH = re.compile(r'^\*\*\* (Add File|Update File|Delete File|Move to): (.+)$')


def edited_paths(event):
    if not isinstance(event, dict) or not isinstance(event.get('tool_input'), dict):
        raise ValueError('expected a JSON object with a tool_input object')
    tool_input = event['tool_input']
    cwd = tool_input.get('workdir') or event.get('cwd')
    if cwd is not None and not isinstance(cwd, str):
        raise ValueError('expected a string for the working directory')
    cwd = Path(cwd) if cwd else Path.cwd()
    if 'file_path' in tool_input:
        path = tool_input['file_path']
        if not isinstance(path, str) or not path:
            raise ValueError('expected a non-empty tool_input.file_path string')
        paths = [path]
    else:
        command = tool_input.get('command')
        if not isinstance(command, str) or not command:
            raise ValueError('expected a non-empty tool_input.command string')
        patch = command.strip().splitlines()
        if not patch or patch[0] != '*** Begin Patch' or patch[-1] != '*** End Patch':
            raise ValueError('tool_input.command is missing apply_patch delimiters')
        edits = [match for line in patch[1:-1] if (match := PATCH_PATH.match(line))]
        if not edits:
            raise ValueError('tool_input.command has no recognized apply_patch edit')
        paths = [match[2] for match in edits if match[1] != 'Delete File']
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
    except Exception as error:
        # Both hook runners surface exit 2 as feedback. Internal errors must reach the agent too.
        print(f'Agent edit check could not run: {error}', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
