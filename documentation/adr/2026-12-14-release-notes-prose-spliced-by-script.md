---
title: Build the release notes from the release pull request and let the model write only the prose, spliced in by a script
date: 2026-12-14
updated: 2026-12-14 17:59
status: accepted
kind: infrastructure
issues: []
prs: [2301]
areas: [.github/workflows, .claude/skills/release-notes, tools]
supersedes: []
superseded-by: []
relates: [2026-12-14-dispatch-ci-release-for-a-new-release-branch]
---

# Build the release notes from the release pull request and let the model write only the prose, spliced in by a script

The release notes that `CI Release branch` drafts for a new minor now start from the body of the merged release pull
request (`Release X.Y`, `dev` → `master`) instead of the milestone issues plus raw commit subjects. A script collects
the sources beforehand: the upgrade note of every breaking change and the issue or commit behind every feature. The
model of the `release-notes` skill reads them, without a shell or a GitHub token, and writes only short prose keyed by
bullet; `tools/release_notes.py` splices it into the skeleton. A breaking change gets prose only from its upgrade note.

## Why

The enrichment of the 2026.3.0 notes (run 49294841668) produced nothing usable:

- The skeleton had 115,074 characters: 1,468 `*` bullets, most of them commit subjects that the skeleton generator
  added to the issues of a milestone, and 22 dependency lines. GitHub refuses a release body over 125,000 characters.
- The skill asked the model to look up every breaking and interesting feature bullet with a separate `gh` call and to
  rewrite the whole body at the end. With `--max-turns 75` and no time limit it ran 28 minutes and stopped with
  `Reached max turns (75)`. The step failed, so the draft kept the skeleton, and the prose written so far was only in
  the run's artifact.
- The prose itself was unreliable: a fact-check of the 38 breaking lines against their upgrade notes changed 32 of them.
  About half had been written from the issue title, which names the fixed bug, and left out the action the note
  requires or the request it now refuses; one said the opposite of its note. The skill told the model to paraphrase
  the title when it found no note.

### Previous state

`tools/generate-release-notes.sh` merged the milestone issues with the commits since the previous tag in MAJOR mode and
used the commits alone for a patch. The skill read issues one by one with the job's write-capable token in reach and
wrote `release-notes.md`, the whole body, which the workflow PATCHed onto the draft only when the model step succeeded.
Claude CLI 2.1.89 and `claude-sonnet-5` were pinned.

## Options considered

### Option A — release pull request as skeleton, collected sources, model writes prose only (chosen)

- **Pros:** the skeleton is what `/release-pr` curated and the maintainer reviewed before merging, 33,786 characters
  for 2026.3; the body is assembled deterministically, so titles and references cannot drift; the model needs no turn
  per issue, no shell and no token; prose saved before the model stops is still used.
- **Cons:** the draft depends on a pull request titled exactly `Release <milestone>` merged into `master` as the
  released commit; a cut that bypasses `/release-pr` falls back to the milestone issues alone.

### Option B — milestone issues only as skeleton (the fallback, not the default)

- **Pros:** needs no pull request; 32,199 characters and 274 `*` bullets for 2026.3.
- **Cons:** loses the commits `/release-pr` judged user-facing, and differs from the body the maintainer reviewed.
- **Rejected because:** the reviewed body is the better source whenever it exists. It stays the fallback.

### Option C — keep the model rewriting the body and fetching issues, with more turns and a time limit (declined)

- **Rejected because:** the output scales with the whole body, not with the prose; a run that stops leaves nothing
  usable; nothing guarantees that untouched bullets and references survive byte for byte; and the model would keep
  reading untrusted issue text with a token that can write releases.

## Decision

**Chosen: Option A, with Option B as the fallback.** It bounds what the model must produce to the prose itself, keeps
the prose saved before a failure, and takes the token and the shell away from the step that reads untrusted text. The
breaking-change rules in the skill (prose only from a collected note, keep its direction and scope, keep identifiers
verbatim) address the failure the fact-check found.

## Key technical details

- `tools/generate-release-notes.sh --release-sha <sha>` (with `--milestone`) first looks for the one pull request
  merged into `master` as exactly `<sha>` and titled `Release <milestone>`, whose body starts with `## What's Changed`
  and lists a bullet, and prints that body with the compare trailer. Otherwise it falls back to the milestone issues
  with a warning, and fails when they come back empty. MAJOR mode no longer adds commit subjects; a patch lists commits.
- `tools/release_notes.py`:
  - `upgrade-notes` collects the top-level `> [!IMPORTANT]` blocks of the body a breaking bullet's `[upgrade note]`
    link points to (another issue or a pull request than the bullet's own number is fine), or of its own issue
    without a link; it retries a failed read, loses only that note when it still fails, and lists the bullets with a
    note in its first line.
  - `feature-sources` collects the issue body behind every feature (its first 6,000 characters), or the commit message
    of a feature without a number.
  - `apply` merges the prose files, skips entries that are not text, splices them into breaking and feature bullets
    only (a feature without a number is keyed by its title), gives a breaking change prose only when its note was
    collected, keeps every other line byte for byte, and cuts the body to 125,000 characters (Python code points) by
    dropping bug-fix bullets from the end.
- `.github/workflows/ci-release.yml`, all files under `target/release-notes/` (ignored by git and by the repository's
  edit hook): the skeleton step writes `generated.md` and a trimmed `skeleton.md` for the draft; `Collect release
  notes sources` fetches the sources and records a hash of the tracked files and of the two inputs the splice reads,
  the skeleton and the upgrade notes (the feature sources only feed the model, which could write any prose without
  touching them, so hashing them would detect nothing); the model step runs
  Claude CLI 2.1.346 with `--restricted --strict-mcp-config`, `claude-sonnet-5-5`, `--max-turns 100`,
  `timeout-minutes: 30`, only `Read` and `Write`, and empty `GITHUB_TOKEN`/`GH_TOKEN`; the splice step runs the script
  as committed, refuses to splice when the hash changed, and the PATCH keys on its `ready` output. No step condition
  calls `hashFiles`, whose failure would fail the job after the deploy. The job reads issues and pull requests with
  `issues: read` and `pull-requests: read`.
- `.claude/skills/release-notes/SKILL.md` saves `prose-breaking.json` before it reads the feature sources, then
  `prose-features.json`.

## Verification

- `python -m unittest discover -s tools/tests -p 'test_*.py'` (now run by `Repository change checks`): splicing,
  byte-for-byte preservation, re-enriching an enriched bullet with several continuation lines, prose for bug fixes and
  unknown keys ignored, breaking prose refused without a note, unnumbered features keyed by title, invalid entries and
  broken files skipped, trimming and its failure, note collection across linked issues and pull requests with a
  failed read, fenced examples and sibling alerts, and the command line.
- On the 2026.3 data: `generate-release-notes.sh --release-sha 0f771a85fc…` prints the body of #2297 plus the
  trailer, while an abbreviated or other commit falls back to the issues. Splicing the fact-checked prose of the 38
  breaking changes into #2297's body reproduces the breaking section of the published notes exactly, except #1365,
  whose prose was corrected by hand. `upgrade-notes` collects all 38 notes in 22 seconds (four blocks for #1615, the
  note of #1657 from #1601, that of #1643 from the pull request); `feature-sources` reads the 32 features in 43 s.
- `actionlint` reports nothing for `ci-release.yml` that it does not report for `dev`.
- One dry run of the model step on the 2026.3 inputs, with the flags and prompt of the workflow: 11 turns, 97 seconds,
  USD 0.70. It wrote prose for all 38 breaking changes and 23 of 32 features, saved the breaking file first, and
  every name in backticks in the breaking prose appears verbatim in its note. The cases the fact-check had found wrong
  (#1920, #2182, #1917, #1657, #1365) now follow their notes. The spliced body has 51,225 characters.

## Consequences & open follow-ups

- The draft of a minor follows the release pull request; a maintainer who edits the release notes should edit the
  pull request body before merging it, or the draft afterwards.
- A breaking change whose note cannot be collected keeps its plain bullet; the draft review has to supply the prose.
- A release body rejected by GitHub for its length at draft creation would still fail the job after the deploy; the
  trim keeps the skeleton below the limit GitHub reports, but the exact server-side count is unverified.

## Related work

- `2026-12-14-dispatch-ci-release-for-a-new-release-branch` — the other fix of the 2026.3 release pipeline.
- `2026-08-02-ci-release-pipeline-patch-versioning-fix` — the MAJOR/patch split of the release notes inputs.
