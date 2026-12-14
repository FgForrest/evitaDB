#!/usr/bin/env python3
"""Check the project's mechanical EditorConfig rules on added lines."""

import argparse
import os
from pathlib import Path, PurePosixPath
import re
import subprocess
import sys


ROOT = Path(__file__).resolve().parents[1]
TEXT_SUFFIXES = {'.java', '.graphql', '.graphqls', '.proto', '.json', '.xml', '.yml', '.yaml',
                 '.md', '.py', '.sh', '.sql', '.evitaql', '.cs'}
EXCLUDED_DIRS = {'target', 'generated'}
HUNK = re.compile(rb'^@@ -\d+(?:,\d+)? \+(\d+)(?:,\d+)? @@')
GLOB_TOKENS = re.compile(r'\*\*|\*|\?|\{|\}|,|.')
GLOB_REGEX = {'**': '.*', '*': '[^/]*', '?': '[^/]', '{': '(?:', '}': ')', ',': '|'}


def git(*args):
    return subprocess.check_output(['git', '--literal-pathspecs', *args], cwd=ROOT)


def relative_path(path, cwd):
    """Resolve an edit target inside the checkout, keeping paths with spaces intact."""
    path = cwd / path
    try:
        if not path.is_symlink():
            return path.resolve().relative_to(ROOT).as_posix()
    except ValueError:
        pass
    return None


def editorconfig_sections():
    """Read the root file's glob forms and preserve last-matching-section precedence."""
    sections = []
    for line in (ROOT / '.editorconfig').read_text(encoding='utf-8').splitlines():
        line = line.strip()
        if line.startswith('[') and line.endswith(']'):
            glob = line[1:-1].lstrip('/')
            prefix = '' if '/' in glob else '(?:.*/)?'
            regex = ''.join(GLOB_REGEX.get(token, re.escape(token)) for token in GLOB_TOKENS.findall(glob))
            sections.append((re.compile(prefix + regex), {}))
        elif sections and line and line[0] not in '#;' and '=' in line:
            key, value = line.lower().split('=', 1)
            sections[-1][1][key.strip()] = value.strip()
    return sections


def properties_for(path, sections):
    properties = {}
    for pattern, values in sections:
        if pattern.fullmatch(path):
            properties.update(values)
    return properties


def changed_files(base):
    """Yield the current path and optional old path for Git's detected renames."""
    result = git('diff', '--name-status', '-z', '--find-renames', '--diff-filter=AMRT', base, '--')
    fields = iter(result.removesuffix(b'\0').split(b'\0')) if result else iter(())
    for status in fields:
        path = os.fsdecode(next(fields))
        if status.startswith(b'R'):
            yield os.fsdecode(next(fields)), path
        else:
            yield path, None
    for path in git('ls-files', '--others', '--exclude-standard', '-z').split(b'\0'):
        if path:
            yield os.fsdecode(path), None


def scope_contains(path):
    parts = PurePosixPath(path).parts
    return (PurePosixPath(path).suffix in TEXT_SUFFIXES
            and parts[0] not in {'evita_roaring_bitmap', 'documentation'}
            and not EXCLUDED_DIRS.intersection(parts[:-1]))


def added_lines(path, old_path, base):
    diff_paths = (old_path, path) if old_path else (path,)
    diff = git('diff', '--no-ext-diff', '--no-textconv', '--no-color', '--text', '--find-renames',
               '--output-indicator-new=+', '--output-indicator-old=-', '--output-indicator-context= ',
               '-U0', base, '--', *diff_paths)
    if not diff and git('ls-files', '-z', '--', path) == b'':
        # Untracked files have no old version. Remove only the final record separator.
        data = (ROOT / path).read_bytes()
        if data:
            yield from enumerate(data.removesuffix(b'\n').split(b'\n'), 1)
        return
    number = None
    for line in diff.split(b'\n'):
        if match := HUNK.match(line):
            number = int(match[1])
        elif number is not None and line.startswith(b'+'):
            yield number, line[1:]
            number += 1


def violations(path, content, properties):
    if path.endswith('.java'):
        style = properties.get('indent_style')
        # SMART_TABS permits a tab followed by alignment spaces and JavaDoc continuation lines.
        if style == 'tab' and re.match(r'^ [^*]', content):
            yield 'space indentation (.editorconfig indent_style = tab)'
        elif style == 'space' and content.startswith('\t'):
            yield 'tab indentation (.editorconfig indent_style = space)'
    if properties.get('trim_trailing_whitespace') == 'true' and content.endswith((' ', '\t')):
        yield 'trailing whitespace (.editorconfig trim_trailing_whitespace = true)'
    if properties.get('end_of_line') == 'lf' and '\r' in content:
        yield 'carriage return (.editorconfig end_of_line = lf)'
    limit = properties.get('max_line_length', '')
    tab_width = properties.get('tab_width') or properties.get('indent_size', '')
    if limit.isdecimal():
        width = len(content.expandtabs(int(tab_width) if tab_width.isdecimal() and int(tab_width) else 4))
        if width > int(limit):
            yield f'line is {width} columns, over the {limit} limit (.editorconfig max_line_length)'


def check(paths=None, base='HEAD'):
    revision = git('rev-parse', '--verify', '--end-of-options', f'{base}^{{commit}}').decode().strip()
    files = changed_files(revision)
    sections = editorconfig_sections()
    failed = False
    for path, old_path in files:
        if paths is not None and path not in paths:
            continue
        file = ROOT / path
        if not scope_contains(path) or file.is_symlink() or not file.is_file():
            continue
        properties = properties_for(path, sections)
        for number, content in added_lines(path, old_path, revision):
            for problem in violations(path, content.decode('utf-8', errors='replace'), properties):
                print(f'{path}:{number}: {problem}', file=sys.stderr)
                failed = True
    return failed


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--base', default='HEAD', help='Compare the working tree against this Git revision.')
    parser.add_argument('paths', nargs='*', help='Optional files to check, relative to the current directory.')
    args = parser.parse_args()
    paths = {relative_path(path, Path.cwd()) for path in args.paths} if args.paths else None
    try:
        return int(check(paths, args.base))
    except (OSError, subprocess.CalledProcessError) as error:
        print(f'EditorConfig check failed to run: {error}', file=sys.stderr)
        return 2


if __name__ == '__main__':
    sys.exit(main())
