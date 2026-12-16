"""Exercise the deterministic release-notes helpers on bodies shaped like the published release notes."""

import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest import mock
import io


TOOLS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(TOOLS))
import release_notes


NOTE = 'https://github.com/FgForrest/evitaDB/issues/1601'
SKELETON = '\n'.join([
    "## What's Changed",
    '',
    '### ☢️ Breaking changes',
    '',
    '* Refuse a reflected reference chain (#2206, [upgrade note](https://github.com/FgForrest/evitaDB/issues/2206))',
    f'* refuse a reference indexed in a scope without REFERENCED_ENTITY (#1657, [upgrade note]({NOTE}))',
    '* pick-first ordering (#1643, [upgrade note](https://github.com/FgForrest/evitaDB/pull/1643))',
    '* A breaking change without a note (#1700)',
    '',
    '### 🚀 Features',
    '',
    '* **Already enriched (#12) feature** (#1800)<br/>',
    '  Old prose.',
    '* Plain feature (#1801)',
    '* A commit-derived feature without a reference',
    '',
    '### 🐛 Bug Fixes',
    '',
    '* Fix one: a fixed query no longer returns a duplicate entity when two references match (#1900)',
    '* Fix two: a fixed query no longer returns a duplicate entity when two references match (#1901)',
    '* Fix three: a fixed query no longer returns a duplicate entity when two references match (#1902)',
    '',
    '**Full Changelog**: https://github.com/FgForrest/evitaDB/compare/v2026.2.22...v2026.3.0',
    '',
])


class SpliceTest(unittest.TestCase):
    def test_enriches_breaking_and_feature_bullets_and_keeps_references(self):
        body, warnings = release_notes.splice(SKELETON, {'2206': 'Now refused.', '1801': 'Can do  more.\n'})
        self.assertEqual([], warnings)
        lines = body.split('\n')
        breaking = ('* **Refuse a reflected reference chain** (#2206, [upgrade note]'
                    '(https://github.com/FgForrest/evitaDB/issues/2206))<br/>')
        self.assertIn(breaking, lines)
        self.assertEqual('  Now refused.', lines[lines.index(breaking) + 1])
        self.assertEqual('  Can do more.', lines[lines.index('* **Plain feature** (#1801)<br/>') + 1])

    def test_leaves_bullets_without_prose_byte_for_byte(self):
        body, _ = release_notes.splice(SKELETON, {'2206': 'Now refused.'})
        for line in SKELETON.split('\n'):
            if '#2206' not in line:
                self.assertIn(line, body.split('\n'))

    def test_replaces_the_prose_of_an_already_enriched_bullet(self):
        body, _ = release_notes.splice(SKELETON, {'1800': 'New prose.'})
        lines = body.split('\n')
        index = lines.index('* **Already enriched (#12) feature** (#1800)<br/>')
        self.assertEqual('  New prose.', lines[index + 1])
        self.assertNotIn('  Old prose.', lines)
        self.assertEqual(len(SKELETON.split('\n')), len(lines))

    def test_ignores_prose_for_bug_fixes_and_unknown_numbers(self):
        body, warnings = release_notes.splice(SKELETON, {'1900': 'Not here.', '42': 'Nowhere.'})
        self.assertEqual(SKELETON, body)
        self.assertEqual(2, len(warnings))

    def test_without_prose_the_skeleton_stays_unchanged(self):
        self.assertEqual((SKELETON, []), release_notes.splice(SKELETON, {}))

    def test_breaking_prose_needs_a_collected_note(self):
        body, warnings = release_notes.splice(SKELETON, {'2206': 'Kept.', '1700': 'Dropped.'}, noted={'2206'})
        self.assertIn('  Kept.', body)
        self.assertNotIn('Dropped.', body)
        self.assertEqual(1, len(warnings))

    def test_keys_an_unnumbered_feature_by_its_title(self):
        body, warnings = release_notes.splice(SKELETON, {'A commit-derived feature without a reference': 'Prose.'})
        self.assertEqual([], warnings)
        self.assertIn('* **A commit-derived feature without a reference**<br/>\n  Prose.', body)

    def test_replaces_every_continuation_line_of_an_enriched_bullet(self):
        skeleton = SKELETON.replace('  Old prose.', '  Old prose.\n  Second old line.')
        body, _ = release_notes.splice(skeleton, {'1800': 'New prose.'})
        self.assertNotIn('Second old line.', body)
        self.assertEqual(len(SKELETON.split('\n')), len(body.split('\n')))

    def test_keeps_the_reference_of_a_bullet_with_trailing_spaces(self):
        skeleton = SKELETON.replace('* Plain feature (#1801)', '* Plain feature (#1801)  ')
        body, _ = release_notes.splice(skeleton, {'1801': 'Prose.'})
        self.assertIn('* **Plain feature** (#1801)<br/>', body)


class LoadProseTest(unittest.TestCase):
    def test_skips_invalid_entries_and_unreadable_files(self):
        with tempfile.TemporaryDirectory() as scratch:
            good = Path(scratch) / 'breaking.json'
            good.write_text(json.dumps({'#2206': 'Fine.', 'extra': {'a': 1}, '1801': '  '}), encoding='utf-8')
            broken = Path(scratch) / 'features.json'
            broken.write_text('{"1801": "trunc', encoding='utf-8')
            prose, warnings = release_notes.load_prose([good, broken, Path(scratch) / 'missing.json'])
        self.assertEqual({'2206': 'Fine.'}, prose)
        self.assertEqual(4, len(warnings))


class TrimTest(unittest.TestCase):
    def test_keeps_a_body_within_the_limit(self):
        self.assertEqual((SKELETON, 0), release_notes.trim(SKELETON, len(SKELETON)))

    def test_drops_bug_fixes_from_the_end_and_says_how_many(self):
        body, dropped = release_notes.trim(SKELETON, len(SKELETON) - 10)
        self.assertLessEqual(len(body), len(SKELETON) - 10)
        self.assertGreater(dropped, 0)
        self.assertIn(f'* … and {dropped} more bug fixes, left out to keep within the length limit of a release body',
                      body)
        self.assertIn('* Fix one: a fixed query no longer returns a duplicate entity when two references match '
                      '(#1900)', body)
        self.assertTrue(body.rstrip().endswith('v2026.2.22...v2026.3.0'))

    def test_fails_when_even_no_bug_fixes_would_not_fit(self):
        with self.assertRaises(ValueError):
            release_notes.trim(SKELETON, 400)


class UpgradeNotesTest(unittest.TestCase):
    BODIES = {
        '2206': 'Intro\r\n\r\n> [!IMPORTANT]\r\n> First note.\r\n> Continued.\r\n\r\nRest',
        '1601': 'x\n> [!IMPORTANT]\n> From the issue.\n\n> [!IMPORTANT]\n> Second block.\nTail',
        '1643': '> [!IMPORTANT]\n> From the pull request.',
    }

    def test_collects_every_block_from_the_linked_body(self):
        text, _ = release_notes.upgrade_notes(SKELETON, lambda n: self.BODIES.get(n, ''))
        self.assertIn('## #2206 Refuse a reflected reference chain', text)
        self.assertIn('> [!IMPORTANT]\n> First note.\n> Continued.', text)
        self.assertIn('Upgrade note from #1601:', text)
        self.assertIn('> From the issue.\n\n> [!IMPORTANT]\n> Second block.', text)
        self.assertIn('Upgrade note from #1643:', text)

    def test_reads_the_own_body_of_a_bullet_without_a_link_and_marks_missing_notes(self):
        bodies = dict(self.BODIES, **{'1700': 'No alert here.'})
        text, warnings = release_notes.upgrade_notes(SKELETON, bodies.__getitem__)
        self.assertIn('NO UPGRADE NOTE AVAILABLE', text.split('## #1700')[1])
        self.assertEqual(1, len(warnings))
        self.assertTrue(text.startswith('<!-- breaking changes with an upgrade note: 2206 1657 1643 -->'))

    def test_reads_breaking_changes_only(self):
        fetched = []
        release_notes.upgrade_notes(SKELETON, lambda n: fetched.append(n) or self.BODIES.get(n, ''))
        self.assertEqual(['2206', '1601', '1643', '1700'], fetched)

    def test_a_failed_read_loses_only_its_own_note(self):
        def fetch(number):
            if number == '1601':
                raise RuntimeError('reading #1601 failed: HTTP 503')
            return self.BODIES.get(number, '')
        text, warnings = release_notes.upgrade_notes(SKELETON, fetch)
        self.assertIn('> First note.', text)
        self.assertIn('> From the pull request.', text)
        self.assertIn('NO UPGRADE NOTE AVAILABLE', text.split('## #1657')[1].split('## #')[0])
        self.assertTrue(any('503' in w for w in warnings))
        self.assertTrue(text.startswith('<!-- breaking changes with an upgrade note: 2206 1643 -->'))

    def test_skips_fenced_examples_and_stops_at_a_sibling_alert(self):
        body = '```\n> [!IMPORTANT]\n> An example.\n```\n> [!IMPORTANT]\n> Real.\n> [!NOTE]\n> Other.'
        self.assertEqual(['> [!IMPORTANT]\n> Real.'], release_notes.important_blocks(body))

    def test_normalizes_the_link_of_a_note(self):
        skeleton = SKELETON.replace(NOTE, 'https://github.com/fgforrest/evitadb/issues/1601#issuecomment-1')
        text, _ = release_notes.upgrade_notes(skeleton, lambda n: self.BODIES.get(n, ''))
        self.assertIn('Upgrade note from #1601:', text)


class FeatureSourcesTest(unittest.TestCase):
    def test_collects_bodies_and_commit_messages(self):
        text, warnings = release_notes.feature_sources(
            SKELETON, lambda n: f'Body of {n}.' + 'x' * 10, lambda title: f'feat: {title}\n\nRef: #1501', limit=12)
        self.assertEqual([], warnings)
        self.assertIn('## #1800 Already enriched (#12) feature\n\nBody of 1800\n\n[… cut]', text)
        self.assertIn('## "A commit-derived feature without a reference" (no number', text)
        self.assertIn('feat: A comm\n\n[… cut]', text)


class CommandLineTest(unittest.TestCase):
    def test_apply_writes_the_spliced_body(self):
        with tempfile.TemporaryDirectory() as scratch:
            skeleton = Path(scratch) / 'skeleton.md'
            skeleton.write_text(SKELETON, encoding='utf-8')
            prose = Path(scratch) / 'prose.json'
            prose.write_text(json.dumps({'#1657': 'Refused when the session closes.'}), encoding='utf-8')
            out = io.StringIO()
            with mock.patch('sys.stdout', out):
                code = release_notes.main(['apply', str(skeleton), '--prose', str(prose)])
            self.assertEqual(0, code)
            self.assertIn('  Refused when the session closes.', out.getvalue())

    def test_apply_keeps_the_skeleton_when_a_prose_file_is_not_an_object(self):
        with tempfile.TemporaryDirectory() as scratch:
            skeleton = Path(scratch) / 'skeleton.md'
            skeleton.write_text(SKELETON, encoding='utf-8')
            prose = Path(scratch) / 'prose.json'
            prose.write_text('[]', encoding='utf-8')
            out = io.StringIO()
            with mock.patch('sys.stderr', io.StringIO()), mock.patch('sys.stdout', out):
                self.assertEqual(0, release_notes.main(['apply', str(skeleton), '--prose', str(prose)]))
            self.assertEqual(SKELETON, out.getvalue())

    def test_apply_restricts_breaking_prose_to_collected_notes(self):
        with tempfile.TemporaryDirectory() as scratch:
            skeleton = Path(scratch) / 'skeleton.md'
            skeleton.write_text(SKELETON, encoding='utf-8')
            prose = Path(scratch) / 'prose.json'
            prose.write_text(json.dumps({'2206': 'Kept.', '1657': 'Dropped.'}), encoding='utf-8')
            notes = Path(scratch) / 'notes.md'
            notes.write_text('<!-- breaking changes with an upgrade note: 2206 -->\n', encoding='utf-8')
            out = io.StringIO()
            with mock.patch('sys.stderr', io.StringIO()), mock.patch('sys.stdout', out):
                release_notes.main(['apply', str(skeleton), '--prose', str(prose), '--notes', str(notes)])
            self.assertIn('Kept.', out.getvalue())
            self.assertNotIn('Dropped.', out.getvalue())


if __name__ == '__main__':
    unittest.main()
