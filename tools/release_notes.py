#!/usr/bin/env python3
"""Deterministic helpers of the release notes pipeline (`.claude/skills/release-notes`, `ci-release.yml`).

The model writes only short prose, keyed by the issue or pull request number of a bullet (or, for a bullet without a
number, by its exact title); everything that reads GitHub or touches the body of the release is done here, so that the
model needs no network access and a partial or failed model run still yields a well-formed body:

- `upgrade-notes SKELETON` prints the `> [!IMPORTANT]` upgrade notes of every breaking-change bullet, the only source
  the prose of a breaking change may be written from, and marks the bullets that have none.
- `feature-sources SKELETON` prints the body of the issue or pull request behind every feature bullet, or the commit
  message of a bullet without a number.
- `apply SKELETON [--prose FILE ...] [--notes NOTES] [--max-chars N]` prints the skeleton with the prose spliced in:
  the title of an enriched bullet is bolded and followed by `<br/>` and an indented prose line, its reference is kept
  byte for byte, and the body is cut to GitHub's limit for a release body by dropping bug-fix bullets from the end.
  With `--notes`, a breaking change gets prose only when its upgrade note was collected.
"""

import argparse
import json
from pathlib import Path
import re
import subprocess
import sys
import time


REPO = 'FgForrest/evitaDB'
# GitHub refuses a release body longer than this many characters.
GITHUB_RELEASE_BODY_LIMIT = 125_000
# The part of an issue body handed to the model as the source of a feature's prose.
FEATURE_SOURCE_CHARS = 6_000
BREAKING = '☢️ Breaking changes'
FEATURES = '🚀 Features'
BUG_FIXES = '🐛 Bug Fixes'
ENRICHED_SECTIONS = (BREAKING, FEATURES)
# `* <title> (#123)` or `* <title> (#123, [upgrade note](URL))`, optionally already enriched as
# `* **<title>** (#123)<br/>`; a commit-derived bullet may carry no reference at all.
BULLET = re.compile(
    r'^\* (?:\*\*(?P<bold>.+?)\*\*|(?P<plain>.+?))'
    r'(?P<ref> \(#(?P<number>\d+)(?:, \[upgrade note\]\((?P<note>[^)]*)\))?\))?(?P<br><br/>)?\s*$'
)
NOTE_URL = re.compile(r'^https://github\.com/(?P<repo>[^/]+/[^/#?]+)/(?:issues|pull)/(?P<number>\d+)(?:[#?].*)?$',
                      re.IGNORECASE)
ALERT = re.compile(r'^\s*>\s*\[!(?P<kind>[A-Z]+)\]', re.IGNORECASE)
NOTES_MARKER = re.compile(r'^<!-- breaking changes with an upgrade note: (?P<numbers>[\d ]*) -->$', re.MULTILINE)


class Bullet:
    """One bullet of the skeleton: its line span, parsed parts and the line span of its prose, if any."""

    def __init__(self, index, match, section, prose_end):
        self.index = index
        self.section = section
        self.title = match.group('bold') if match.group('bold') is not None else match.group('plain')
        self.ref = match.group('ref') or ''
        self.number = match.group('number')
        self.note_url = match.group('note')
        # the bullet's continuation lines are index + 1 .. prose_end - 1
        self.prose_end = prose_end

    def key(self):
        """The key prose is stored under: the number, or the exact title of a bullet without one."""
        return self.number if self.number else self.title


def parse(lines):
    """Returns the bullets of `lines`, each with the `### ` section it belongs to."""
    bullets = []
    section = None
    for index, line in enumerate(lines):
        if line.startswith('### '):
            section = line[4:].strip()
            continue
        if not line.startswith('* '):
            continue
        match = BULLET.match(line)
        if match is None:
            continue
        end = index + 1
        if match.group('br') is not None:
            while end < len(lines) and lines[end].startswith('  '):
                end += 1
        bullets.append(Bullet(index, match, section, end))
    return bullets


def section_of(name, wanted):
    """Tells whether the section heading `name` is the section `wanted`, ignoring emoji variation selectors."""
    return name is not None and name.replace('️', '') == wanted.replace('️', '')


def splice(skeleton, prose, noted=None):
    """
    Returns the skeleton with `prose` (key -> one or two sentences) spliced into the breaking-change and feature
    bullets, and the list of warnings. A key is a bullet's number or, for a bullet without one, its exact title.
    When `noted` is given, a breaking change whose number is not in it gets no prose. Bullets without prose stay
    byte for byte as they are.
    """
    lines = skeleton.split('\n')
    warnings = []
    eligible = [b for b in parse(lines) if any(section_of(b.section, s) for s in ENRICHED_SECTIONS)]
    by_key = {}
    for bullet in eligible:
        by_key.setdefault(bullet.key(), []).append(bullet)
    for key in prose:
        if key not in by_key:
            warnings.append(f'prose for {key!r} ignored: no breaking-change or feature bullet has that key')
        elif len(by_key[key]) > 1:
            warnings.append(f'prose for {key!r} applied to {len(by_key[key])} bullets that share it')
    replacements = {}
    for bullet in eligible:
        text = prose.get(bullet.key())
        if text is None:
            continue
        text = ' '.join(str(text).split())
        if not text:
            warnings.append(f'empty prose for {bullet.key()!r} ignored')
            continue
        if noted is not None and section_of(bullet.section, BREAKING) and bullet.number not in noted:
            warnings.append(f'prose for breaking change {bullet.key()!r} ignored: its upgrade note was not collected')
            continue
        replacements[bullet.index] = (f'* **{bullet.title}**{bullet.ref}<br/>', bullet.prose_end, f'  {text}')
    out = []
    index = 0
    while index < len(lines):
        if index in replacements:
            head, prose_end, prose_line = replacements[index]
            out.extend([head, prose_line])
            index = prose_end
            continue
        out.append(lines[index])
        index += 1
    return '\n'.join(out), warnings


def trim(body, max_chars):
    """
    Returns `body` cut to at most `max_chars` characters by dropping bug-fix bullets from the end of their section,
    replaced by one line that says how many were left out, and the number of bullets dropped. Fails when dropping every
    bug fix is not enough.
    """
    if len(body) <= max_chars:
        return body, 0
    lines = body.split('\n')
    start = next((i for i, line in enumerate(lines)
                  if line.startswith('### ') and section_of(line[4:].strip(), BUG_FIXES)), None)
    if start is None:
        raise ValueError(f'the body has {len(body)} characters and no bug-fix section to shorten')
    end = next((i for i in range(start + 1, len(lines))
                if lines[i].startswith('### ') or lines[i].startswith('**Full')), len(lines))
    items = []  # (first line, last line) of each bullet with its continuation lines
    for i in range(start + 1, end):
        if lines[i].startswith('* '):
            items.append([i, i])
        elif items and lines[i].startswith('  '):
            items[-1][1] = i
    for keep in range(len(items) - 1, -1, -1):
        dropped = len(items) - keep
        summary = f'* … and {dropped} more bug fixes, left out to keep within the length limit of a release body'
        candidate = lines[:items[keep][0]] + [summary] + lines[items[-1][1] + 1:]
        text = '\n'.join(candidate)
        if len(text) <= max_chars:
            return text, dropped
    raise ValueError(f'the body stays over {max_chars} characters even without its bug fixes')


def gh_body(number, attempts=3, timeout=60):
    """Returns the body of issue or pull request `number` (the issues endpoint serves both), retrying a failed call."""
    last = None
    for attempt in range(attempts):
        try:
            result = subprocess.run(['gh', 'api', f'repos/{REPO}/issues/{number}', '--jq', '.body // ""'],
                                    capture_output=True, text=True, encoding='utf-8', timeout=timeout)
            if result.returncode == 0:
                return result.stdout
            last = result.stderr.strip() or f'exit code {result.returncode}'
        except subprocess.TimeoutExpired:
            last = f'no answer within {timeout} s'
        if attempt + 1 < attempts:
            time.sleep(2 * (attempt + 1))
    raise RuntimeError(f'reading #{number} failed: {last}')


def commit_message(title):
    """Returns the message of the latest commit whose message contains `title`, or an empty string."""
    result = subprocess.run(['git', 'log', '-1', '--format=%B', '--fixed-strings', f'--grep={title}'],
                            capture_output=True, text=True, encoding='utf-8')
    return result.stdout.strip() if result.returncode == 0 else ''


def important_blocks(body):
    """
    Returns every top-level `> [!IMPORTANT]` block of a body, each as the text of its quoted lines up to the first
    line that is not quoted or starts another alert. Examples inside fenced code are not blocks.
    """
    lines = body.replace('\r\n', '\n').split('\n')
    blocks = []
    fenced = False
    i = 0
    while i < len(lines):
        line = lines[i]
        if line.lstrip().startswith('```'):
            fenced = not fenced
            i += 1
            continue
        alert = ALERT.match(line)
        if fenced or alert is None or alert.group('kind').upper() != 'IMPORTANT':
            i += 1
            continue
        j = i + 1
        while j < len(lines) and lines[j].lstrip().startswith('>') and ALERT.match(lines[j]) is None:
            j += 1
        blocks.append('\n'.join(lines[i:j]))
        i = j
    return blocks


def note_source(bullet):
    """Returns the number whose body holds the upgrade note of a breaking bullet, or None when it lives elsewhere."""
    if not bullet.note_url:
        return bullet.number
    match = NOTE_URL.match(bullet.note_url.strip())
    if match and match.group('repo').lower() == REPO.lower():
        return match.group('number')
    return None


def upgrade_notes(skeleton, fetch=gh_body):
    """
    Returns a markdown document with the upgrade notes of every breaking-change bullet of the skeleton, and the list of
    warnings. Its first line lists the numbers whose note was collected, for `apply --notes`.
    """
    parts = []
    warnings = []
    noted = []
    for bullet in parse(skeleton.split('\n')):
        if not section_of(bullet.section, BREAKING):
            continue
        parts.append(f'## {"#" + bullet.number if bullet.number else "(no number)"} {bullet.title}')
        parts.append('')
        source = note_source(bullet) if bullet.number else None
        blocks = []
        if source is not None:
            try:
                blocks = important_blocks(fetch(source))
            except RuntimeError as error:
                warnings.append(str(error))
        if blocks:
            noted.append(bullet.number)
            parts.append(f'Upgrade note from #{source}:')
            parts.append('')
            parts.append('\n\n'.join(blocks))
        else:
            parts.append('NO UPGRADE NOTE AVAILABLE. Write no prose for this bullet.')
            warnings.append(f'no upgrade note collected for breaking change {bullet.key()!r}')
        parts.append('')
    header = [f'<!-- breaking changes with an upgrade note: {" ".join(noted)} -->', '',
              '# Upgrade notes of the breaking changes', '']
    return '\n'.join(header + parts), warnings


def feature_sources(skeleton, fetch=gh_body, commit=commit_message, limit=FEATURE_SOURCE_CHARS):
    """Returns a markdown document with the source text of every feature bullet of the skeleton, and the warnings."""
    parts = ['# Sources of the features', '']
    warnings = []
    for bullet in parse(skeleton.split('\n')):
        if not section_of(bullet.section, FEATURES):
            continue
        if bullet.number:
            parts.append(f'## #{bullet.number} {bullet.title}')
            try:
                text = fetch(bullet.number)
            except RuntimeError as error:
                warnings.append(str(error))
                text = ''
        else:
            parts.append(f'## {json.dumps(bullet.title, ensure_ascii=False)} (no number: key the prose by this title)')
            text = commit(bullet.title)
        parts.append('')
        text = text.replace('\r\n', '\n').strip()
        if len(text) > limit:
            text = text[:limit] + '\n\n[… cut]'
        parts.append(text if text else 'NO SOURCE AVAILABLE. Write no prose for this bullet.')
        parts.append('')
    return '\n'.join(parts), warnings


def load_prose(paths):
    """Merges the prose files in order; a file that cannot be read or entries that are not text are skipped."""
    prose = {}
    warnings = []
    for path in paths:
        try:
            data = json.loads(path.read_text(encoding='utf-8'))
        except (OSError, ValueError) as error:
            warnings.append(f'{path} skipped: {error}')
            continue
        if not isinstance(data, dict):
            warnings.append(f'{path} skipped: it does not hold a JSON object')
            continue
        for key, value in data.items():
            key = str(key).strip()
            key = key[1:] if re.fullmatch(r'#\d+', key) else key
            if not isinstance(value, str) or not value.strip():
                warnings.append(f'{path}: entry {key!r} skipped, its value is not a non-empty string')
                continue
            prose[key] = ' '.join(value.split())
    return prose, warnings


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest='command', required=True)
    notes = commands.add_parser('upgrade-notes', help='print the upgrade notes of the breaking-change bullets')
    notes.add_argument('skeleton', type=Path)
    features = commands.add_parser('feature-sources', help='print the source text of the feature bullets')
    features.add_argument('skeleton', type=Path)
    apply = commands.add_parser('apply', help='print the skeleton with the prose spliced in')
    apply.add_argument('skeleton', type=Path)
    apply.add_argument('--prose', type=Path, action='append', default=[],
                       help='JSON object mapping numbers (or exact titles) to prose; repeatable, later files win')
    apply.add_argument('--notes', type=Path,
                       help='output of upgrade-notes; restricts breaking prose to collected notes')
    apply.add_argument('--max-chars', type=int, default=GITHUB_RELEASE_BODY_LIMIT)
    args = parser.parse_args(argv)

    skeleton = args.skeleton.read_text(encoding='utf-8')
    if args.command in ('upgrade-notes', 'feature-sources'):
        text, warnings = (upgrade_notes if args.command == 'upgrade-notes' else feature_sources)(skeleton)
        for warning in warnings:
            print(f'warning: {warning}', file=sys.stderr)
        sys.stdout.write(text)
        return 0

    prose, warnings = load_prose(args.prose)
    noted = None
    if args.notes is not None:
        marker = NOTES_MARKER.search(args.notes.read_text(encoding='utf-8')) if args.notes.exists() else None
        noted = set(marker.group('numbers').split()) if marker else set()
    body, splice_warnings = splice(skeleton, prose, noted)
    for warning in warnings + splice_warnings:
        print(f'warning: {warning}', file=sys.stderr)
    try:
        body, dropped = trim(body, args.max_chars)
    except ValueError as error:
        print(f'error: {error}', file=sys.stderr)
        return 1
    if dropped:
        print(f'warning: dropped {dropped} bug-fix bullets to stay within {args.max_chars} characters', file=sys.stderr)
    sys.stdout.write(body)
    return 0


if __name__ == '__main__':
    sys.exit(main())
