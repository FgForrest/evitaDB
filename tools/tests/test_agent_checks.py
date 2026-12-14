"""Exercise the shared checks with real Git diffs and both hook event formats."""

import io
import json
import os
from pathlib import Path
import shutil
import signal
import subprocess
import sys
import tempfile
import time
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

    def test_captured_codex_patch_event_reports_formatting_violation(self):
        # Codex 0.175.0 emits this command shape for direct and code-mode apply_patch calls.
        path = 'ReviewHookProbe.java'
        content = '//' + 'x' * 128
        self.write(path, (content + '\n').encode())
        event = {
            'cwd': str(self.root), 'hook_event_name': 'PostToolUse', 'tool_name': 'apply_patch',
            'tool_input': {'command': f'*** Begin Patch\n*** Add File: {path}\n+{content}\n*** End Patch\n'},
        }
        with patch('sys.stdin', io.StringIO(json.dumps(event))), patch('sys.stderr', io.StringIO()) as error:
            self.assertEqual(agent_edit_check.main(), 2)
            self.assertIn(f'{path}:1: line is 130 columns', error.getvalue())

    def test_shell_intercepted_patch_uses_the_command_working_directory(self):
        # Codex removed the shell heredoc and sent the command cwd separately from the workspace cwd.
        name = 'ReviewHookProbe.java'
        content = '//' + 'x' * 128
        file = self.write(f'module/{name}', (content + '\n').encode())
        event = {
            'cwd': str(file.parent), 'workspace_cwd': str(self.root), 'hook_event_name': 'PostToolUse',
            'tool_name': 'apply_patch', 'parent_tool_use_id': 'call_probe',
            'tool_input': {'command': f'*** Begin Patch\n*** Add File: {name}\n+{content}\n*** End Patch'},
        }
        with patch('sys.stdin', io.StringIO(json.dumps(event))), patch('sys.stderr', io.StringIO()) as error:
            self.assertEqual(agent_edit_check.main(), 2)
            self.assertIn(f'module/{name}:1: line is 130 columns', error.getvalue())

    def test_delete_only_patch_has_no_lines_to_check(self):
        command = '*** Begin Patch\r\n*** Delete File: Gone.java\r\n*** End Patch\r\n'
        self.assertEqual(agent_edit_check.edited_paths({'cwd': str(self.root), 'tool_input': {'command': command}}),
                         set())

    def test_unexpected_hook_payloads_report_exit_two(self):
        invalid = [None, {'tool_input': 'patch'}, {'tool_input': {'file_path': None}},
                   {'tool_input': {'command': ['apply_patch', 'patch']}}, {'tool_input': {'input': 'patch'}},
                   {'tool_input': {'command': 'not a patch'}},
                   {'tool_input': {'command': '*** Begin Patch\n*** End Patch'}},
                   {'cwd': ['not a directory'], 'tool_input': {'command': 'patch'}}]
        for event in invalid:
            with self.subTest(event=event), patch('sys.stdin', io.StringIO(json.dumps(event))), \
                    patch('sys.stderr', io.StringIO()) as error:
                self.assertEqual(agent_edit_check.main(), 2)
                self.assertIn('Agent edit check could not run:', error.getvalue())
                self.assertNotIn('Traceback', error.getvalue())

    def test_internal_hook_failure_reports_exit_two(self):
        event = {'tool_input': {'file_path': str(self.root / 'New.java')}}
        with patch('sys.stdin', io.StringIO(json.dumps(event))), patch('sys.stderr', io.StringIO()) as error, \
                patch.object(agent_edit_check, 'check', side_effect=RuntimeError('checker failed')):
            self.assertEqual(agent_edit_check.main(), 2)
            self.assertIn('checker failed', error.getvalue())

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


class SkillMetadataTest(unittest.TestCase):
    def test_shared_entries_keep_matching_triggers_and_invocation_policy(self):
        project = TOOLS.parent
        for runbook in (project / '.claude/skills').glob('*/SKILL.md'):
            with self.subTest(skill=runbook.parent.name):
                entry = project / '.agents/skills' / runbook.parent.name / 'SKILL.md'
                claude_metadata = runbook.read_text(encoding='utf-8').split('---', 2)[1].splitlines()
                codex_metadata = entry.read_text(encoding='utf-8').split('---', 2)[1].splitlines()
                for field in ('name:', 'description:'):
                    self.assertEqual(next(line for line in claude_metadata if line.startswith(field)),
                                     next(line for line in codex_metadata if line.startswith(field)))
                policy = entry.parent / 'agents/openai.yaml'
                codex_manual = policy.is_file() and 'allow_implicit_invocation: false' in policy.read_text()
                self.assertEqual('disable-model-invocation: true' in claude_metadata, codex_manual)


@unittest.skipUnless(os.name == 'posix' and shutil.which('bash'), 'schema comparison uses POSIX process signals')
class SchemaComparisonTest(unittest.TestCase):
    def prepare_fixture(self, root, kind, readiness='ready', exit_code=0, compare_wait=False):
        launcher = root / 'tools/compare-local-schemas.sh'
        launcher.parent.mkdir()
        shutil.copyfile(TOOLS / launcher.name, launcher)
        jar = root / 'evita_server/target/evita-server.jar'
        jar.parent.mkdir(parents=True)
        jar.touch()
        (root / 'evita_server/run-server.sh').write_text(
            'if [[ "$SCHEMA_READY" == failed ]]; then exit 5; fi\n'
            'trap \'touch "$SCHEMA_FIXTURE/stopped"; exit 0\' TERM\n'
            'touch "$SCHEMA_FIXTURE/server-started"\n'
            'if [[ "$SCHEMA_READY" == ready ]]; then echo "API \\`$SCHEMA_API\\` listening"; fi\n'
            'while true; do sleep 0.1; done\n', encoding='utf-8')
        (root / f'tools/diff-{kind}-schemas.sh').write_text(
            'trap \'touch "$SCHEMA_FIXTURE/comparison-stopped"; exit 0\' TERM\n'
            'printf "%s\\n" "$@" > "$SCHEMA_FIXTURE/compared"\n'
            'while [[ "$SCHEMA_COMPARE" == wait ]]; do sleep 0.1; done\n'
            'exit "$SCHEMA_STATUS"\n', encoding='utf-8')
        for program in ('curl', 'docker'):
            stub = root / program
            stub.write_text('#!/bin/sh\nexit 0\n', encoding='utf-8')
            stub.chmod(0o755)
        env = {**os.environ, 'PATH': str(root) + os.pathsep + os.environ['PATH'], 'TMPDIR': str(root),
               'SCHEMA_API': 'graphQL' if kind == 'graphql' else 'rest', 'SCHEMA_FIXTURE': str(root),
               'SCHEMA_READY': readiness, 'SCHEMA_STATUS': str(exit_code),
               'SCHEMA_COMPARE': 'wait' if compare_wait else 'exit'}
        return ['bash', str(launcher), kind, '--output', 'my diff.txt'], env

    def test_server_lifetime_covers_success_and_both_failure_paths(self):
        cases = [('graphql', 'ready', 0), ('openapi', 'ready', 7), ('graphql', 'failed', 1)]
        for kind, readiness, status in cases:
            with self.subTest(kind=kind, readiness=readiness, status=status), tempfile.TemporaryDirectory() as name:
                root = Path(name)
                command, env = self.prepare_fixture(root, kind, readiness, status)
                result = subprocess.run(command, cwd=root, capture_output=True, text=True, timeout=15, env=env)
                self.assertEqual(result.returncode, status, result.stdout + result.stderr)
                comparison = root / 'compared'
                self.assertEqual(comparison.exists(), readiness == 'ready')
                if comparison.exists():
                    self.assertEqual(comparison.read_text().splitlines()[-2:], ['--output', 'my diff.txt'])
                    self.assertTrue((root / 'stopped').is_file(), result.stdout + result.stderr)

    def test_signals_stop_the_server_during_readiness_and_comparison(self):
        for interrupt in (signal.SIGTERM, signal.SIGINT):
            for comparing in (False, True):
                with self.subTest(interrupt=interrupt, comparing=comparing), tempfile.TemporaryDirectory() as name:
                    root = Path(name)
                    readiness = 'ready' if comparing else 'wait'
                    command, env = self.prepare_fixture(root, 'graphql', readiness, compare_wait=comparing)
                    marker = root / ('compared' if comparing else 'server-started')
                    with subprocess.Popen(command, cwd=root, env=env, stdout=subprocess.PIPE,
                                          stderr=subprocess.STDOUT, text=True, start_new_session=True) as process:
                        try:
                            deadline = time.monotonic() + 8
                            while not marker.is_file() and process.poll() is None and time.monotonic() < deadline:
                                time.sleep(0.05)
                            self.assertTrue(marker.is_file(), f'fixture did not reach {marker.name}')
                            process.send_signal(interrupt)
                            output, _ = process.communicate(timeout=10)
                            self.assertEqual(process.returncode, 128 + interrupt, output)
                            self.assertTrue((root / 'stopped').is_file(), output)
                            self.assertEqual((root / 'comparison-stopped').is_file(), comparing, output)
                        finally:
                            # Keep fixture children from surviving a failed assertion.
                            try:
                                os.killpg(process.pid, signal.SIGKILL)
                            except ProcessLookupError:
                                pass


if __name__ == '__main__':
    unittest.main()
