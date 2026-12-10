# Agent tooling

[AGENTS.md](../../AGENTS.md) is the common entry point. Claude Code imports it from `CLAUDE.md` so older
clients, including the release runner, load the same guidance. The file links to existing rules by task.
Claude's additional path-based rule loading still uses `.claude/rules/`.

## Skills and review

- Claude discovers runbooks under `.claude/skills/`. Codex discovers regular-file entries under `.agents/skills/`
  and opens the same runbooks. Edit the procedural content in the runbook. Copy the full trigger description
  into both skill files and align their invocation settings. The harness tests check this metadata. Regular files
  work with Git's symlink support disabled.
- To invoke a skill explicitly, use `/skill-name` in Claude or `$skill-name` in Codex. Both clients require
  explicit invocation for release PRs, Dependabot consolidation, and the two benchmark skills. The workflow
  still requires operator authorization for external writes such as pushing, closing issues, or posting a review.
- The [review procedure](pr-review.md) is shared by the Claude reviewer and Codex's `pr-review` skill. The
  PR workflow provides the Claude runner with its tool allowlist and GitHub posting instructions. The release
  workflow uses the release-notes runbook to produce a file for the workflow to publish.
- Use the GitHub or JDWP tools supplied by your environment when a task needs them. Project instructions and
  skills carry no credentials and require no project MCP registration.

## Checks

- Run `python3 tools/check_editorconfig.py` from the root (or `py -3 tools/check_editorconfig.py` on Windows).
  Use Python 3.9 or later and Git. The command checks lines introduced since `HEAD`, including untracked files.
  Pass file paths to scope a local check. Use `--base <revision>` for the whole change against a PR base.
- The checker reads the root `.editorconfig` and follows its 120-column, tab-stop, and whitespace settings.
  Java accepts IntelliJ SMART_TABS alignment. Generated files, the vendored module, and documentation examples
  follow their own existing conventions. IDEA still applies its `ij_*` properties.
- Run `bash tools/lint-proto.sh` for gRPC protocol definitions. Use Buf or Docker, as described by its `--help`.
  The PR and `dev` checks supply the CI path for this lint. When Buf and Docker are unavailable locally, the
  edit hook reports the skip.
- Claude and Codex can run the shared check after native edits. In Codex, open `/hooks` and review and trust
  the repository hook for this checkout or worktree. A changed hook definition needs another review. CI checks
  the PR diff on Linux and Windows, including edits from headless sessions that lack prior hook trust.
- On Windows, put Git Bash on `PATH` and install the Python launcher (`py -3`). Run the command manually
  for shell edits or in sessions where hooks are inactive.
- Run `python3 -m unittest discover -s tools/tests -p test_agent_checks.py` to exercise the shared checker and
  hook input formats with disposable Git fixtures.

## Reproducible local workflows

Use the Java 21 executable selected by `JAVA_BIN`, `JAVA_HOME`, or `PATH`. Benchmark launchers default to
this checkout and accept `ROOT` to select another build. Their Bash, Java profiler, and data prerequisites
are described in each runbook. Run Linux-specific profiling on Linux or WSL. Keep each run's fixture, work
folder, and artifacts separate. Run `bash tools/compare-local-schemas.sh graphql` or use `openapi` to
compare against a server started from this checkout. The command keeps startup, comparison and shutdown
in one shell. Reuse an existing server only after confirming the build it is serving.

To check discovery from a fresh repository session, use `/context all` in Claude and the `$` skill picker in
Codex. Ask each for the required guidance and verification for a Java test change, a protobuf change, and a
persisted schema change. Those three prompts exercise the file rules and the skill routing.
