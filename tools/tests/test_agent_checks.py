"""Exercise the shared checks with real Git diffs and both hook event formats."""

from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch


TOOLS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(TOOLS))
import agent_edit_check
import check_editorconfig


class ChangeChecksTest(unittest.TestCase):
    def setUp(self):
        scratch = tempfile.TemporaryDirectory(prefix='evita style ')
        self.addCleanup(scratch.cleanup)
        self.root = Path(scratch.name).resolve()
        for module in (check_editorconfig, agent_edit_check):
            mock = patch.object(module, 'ROOT', self.root)
            mock.start()
            self.addCleanup(mock.stop)
        self.git('init', '-q')
        self.git('config', 'user.name', 'Fixture')
        self.git('config', 'user.email', 'fixture@example.invalid')
        self.git('config', 'core.autocrlf', 'false')
        self.write('.editorconfig', (TOOLS.parent / '.editorconfig').read_bytes())
        self.write('module/With [space].java', b'//' + b'x' * 170 + b'\nclass Example {}\n')
        self.git('add', '.')
        self.git('commit', '-qm', 'Fixture')

    def git(self, *args):
        return subprocess.check_output(['git', *args], cwd=self.root)

    def write(self, name, data):
        path = self.root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
        return path

    def test_limit_with_tabs_unicode_and_existing_violations(self):
        path = 'module/With [space].java'
        initial = (self.root / path).read_bytes()
        self.write(path, initial + ('\t//' + 'é' * 114 + '\n').encode())
        self.assertFalse(check_editorconfig.check({path}))
        self.write(path, initial + ('\t//' + 'é' * 115 + '\n').encode())
        with patch('sys.stderr') as error:
            self.assertTrue(check_editorconfig.check({path}))
            error.write.assert_any_call(f'{path}:3: line is 121 columns, over the 120 limit '
                                        '(.editorconfig max_line_length)')

    def test_smart_tabs_exclusions_and_untracked_files(self):
        self.write('Ok.java', b'\t   String text;\n * comment\n')
        self.write('module/generated/Ignore.java', b'    long line  \r\n')
        self.write('evita_roaring_bitmap/Ignore.java', b'    long line  \r\n')
        self.write('documentation/Ignore.java', b'    long line  \r\n')
        self.write('.claude/skills/sample/references/guide.md', b'x' * 130 + b'\n')
        self.assertFalse(check_editorconfig.check())
        self.write('Bad.java', b'    String text; \n\tString b;\r\n')
        with patch('sys.stderr') as error:
            self.assertTrue(check_editorconfig.check())
            self.assertEqual(error.write.call_count, 6)

    def test_rename_checks_only_changed_lines(self):
        self.git('mv', 'module/With [space].java', 'module/Moved.java')
        self.assertFalse(check_editorconfig.check())
        path = self.root / 'module/Moved.java'
        path.write_bytes(path.read_bytes() + b'    int value;\n')
        with patch('sys.stderr') as error:
            self.assertTrue(check_editorconfig.check())
            error.write.assert_any_call('module/Moved.java:3: space indentation (.editorconfig indent_style = tab)')

    def test_pr_base_checks_changes_already_committed(self):
        self.write('Bad.md', b'x' * 121 + b'\n')
        self.git('add', '.')
        self.git('commit', '-qm', 'Add overlong line')
        self.assertFalse(check_editorconfig.check())
        with patch('sys.stderr'):
            self.assertTrue(check_editorconfig.check(base='HEAD^1'))

    def test_client_payloads_scope_paths_and_include_moves(self):
        file = self.root / 'module/With [space].java'
        other = self.root.parent / 'External.java'
        claude = {'tool_input': {'file_path': str(file)}}
        codex = {'cwd': str(file.parent), 'tool_input': {'command': '\n'.join([
            '*** Begin Patch', '*** Update File: With [space].java', '*** Move to: Renamed.java',
            '*** Add File: New.proto', '*** Delete File: Deleted.java', f'*** Add File: {other}', '*** End Patch',
        ])}}
        self.assertEqual(agent_edit_check.edited_paths(claude), {'module/With [space].java'})
        self.assertEqual(agent_edit_check.edited_paths(codex), {
            'module/With [space].java', 'module/Renamed.java', 'module/New.proto',
        })

    def test_protobuf_check_distinguishes_unavailable_linter_and_violation(self):
        with patch.object(agent_edit_check.shutil, 'which', return_value='bash'), \
             patch.object(agent_edit_check.subprocess, 'run') as run, patch('sys.stderr'):
            self.assertFalse(agent_edit_check.lint_protos({'example.java'}))
            run.assert_not_called()
            run.return_value.returncode = 3
            run.return_value.stdout = 'Buf unavailable'
            self.assertFalse(agent_edit_check.lint_protos({'example.proto'}))
            run.return_value.returncode = 1
            self.assertTrue(agent_edit_check.lint_protos({'example.proto'}))
            self.assertEqual(run.call_args.args[0], ['bash', 'tools/lint-proto.sh'])


if __name__ == '__main__':
    unittest.main()
