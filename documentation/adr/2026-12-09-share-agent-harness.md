---
title: Share source-controlled contributor instructions and checks across coding agents
date: 2026-12-09
updated: 2026-12-09 12:58
status: accepted
kind: infrastructure
issues: []
prs: [2250]
areas: [AGENTS.md, CLAUDE.md, .agents, .claude, .codex, tools]
supersedes: []
superseded-by: []
relates: [2026-08-02-editorconfig-formatting-parity]
---

# Share source-controlled contributor instructions and checks across coding agents

Use `AGENTS.md` to route contributor work to the repository's rules, runbooks, and verification commands.
Keep thin entry points for the agents that load instructions and skills through different paths.

## Why

Claude Code loaded the root instructions, the path-based rules, and the skill catalog. A default Codex
session loaded none of those project assets. The two edit payloads also differ. A hook that keys only on
Claude's `file_path` silently passes a Codex patch even when it introduces a formatting violation.

## Options considered

- **Shared instructions, regular-file skill entries, and a common checker** (chosen). One procedure per
  skill and one formatting policy across clients and CI. The clients retain their native discovery and
  event formats. Each shared skill uses the same trigger description in both clients.
- **Duplicated native rule and skill trees.** Each client could read everything directly. This would create
  multiple editable versions of the storage, compatibility and release procedures. A drift in those rules
  could change which data or external writes a client treats as safe.
- **Symlinks and user-specific fallback settings.** They can make either client work locally with little
  duplication. Git checkouts with symlinks disabled then get plain text in place of skill directories, and
  a checkout with the default Codex settings would still need personal configuration.

## Decision

`AGENTS.md` holds repository-wide rules and links to the detailed, task-specific files. `CLAUDE.md` imports
it for both current clients and the older release runner. Plain Markdown entries make the existing runbooks
available to Codex regardless of Git's symlink setting. Task procedures remain at their existing paths,
including the release-notes path passed to the pinned headless runner.

Use a common changed-line checker driven by `.editorconfig` and thin adapters for local edit events. GitHub
PR CI checks the changed lines regardless of how contributors edit them. A local Codex hook runs after the
operator approves its exact definition for that checkout. Headless runs without prior hook trust rely on CI.
The earlier formatting decision still governs SMART_TABS, IDEA-specific settings, and checking added lines
without asking every contributor to reformat the pre-existing source.

## Verification

The fixture suite covers the 120-column boundary with Unicode and tab stops, paths containing spaces,
SMART_TABS, excluded trees, untracked files, renames, the PR base, and both clients' event payloads.
A loopback provider replay exercised direct, code-mode, and shell-invoked `apply_patch` in Codex 0.175.0.
All three emitted `tool_input.command` as a bare patch and reported the 130-column fixture with the hook
active. The shell invocation from a subdirectory used that directory as `cwd` and reported the correct path.
Schema comparison fixtures cover SIGTERM and SIGINT during server readiness and during the comparison.

## Consequences & open follow-ups

When adding a skill, maintain identical descriptions and invocation constraints in both clients.
The harness tests check the shared metadata. A skill can
use Bash or the profiler on a platform that supports it even though discovery and the Python formatting
check require neither a symlink-capable checkout nor a particular coding agent.

## Related work

- [EditorConfig formatting parity](2026-08-02-editorconfig-formatting-parity.md) defines the diff-scoped policy
  carried forward by the shared checker.

## Timeline

- **2026-12-09** — Implemented the shared contributor entry point and client adapters. Accepted for merge in PR #2250.
