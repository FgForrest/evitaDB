---
title: Release a new release branch through a dispatch from CI Master, never through the push that creates it
date: 2026-12-14
updated: 2026-12-14 16:50
status: accepted
kind: fix
issues: [2296]
prs: [2299]
areas: [.github/workflows]
supersedes: [2026-09-15-release-branch-pushes-as-a-github-app]
superseded-by: []
relates: [2026-08-02-ci-release-pipeline-patch-versioning-fix, 2026-12-14-release-notes-prose-spliced-by-script]
---

# Release a new release branch through a dispatch from CI Master, never through the push that creates it

When `CI Master branch` creates a new `release_*` branch, it starts `CI Release branch` with a `workflow_dispatch`
that names the commit it checked. `CI Release branch` never publishes from a push that creates, deletes or
force-moves a branch, and runs one release at a time per branch. A fast-forward of an existing release branch and a
hotfix merged into one still start a release through the push trigger, as before.

## Why

2026.3 was the first new minor cut since `2026-09-15-release-branch-pushes-as-a-github-app`. `CI Master branch` run
49279508145 created `release_2026-3` at `42278158b3`, and no `CI Release branch` run followed for that push, while
CodeQL, which has no `paths` filter, ran on it (#2296). A manual dispatch, run 49282654878, failed at signing before
any upload. 2026.3.0 was released by run 49294841668, started by the push of the fast-forward after release PR #2297.

The cause is inferred from that one event. GitHub evaluates the `paths` filter of a push to a new branch as "a two-dot
diff against the parent of the ancestor of the deepest commit pushed", and a new release branch points at a commit
`master` already has, so that diff is probably empty. Two other documented rules could decide the outcome as well: a
diff of more than 3,000 files is matched against the files GitHub returns first (release PR #2291 changed 4,448), and
a push of more than 1,000 commits always starts the workflow. The push route therefore cannot be relied on in either
direction for a new branch, and the fix must neither depend on it nor run beside it.

### Previous state

`2026-09-15` removed the dispatch that `2026-08-02` had introduced and relied on the App-authored push "for a fresh
branch and a fast-forward alike". It ruled out a dispatch from `ci-master.yml` because the push would start the
release too and build it twice. Every release after that was a fast-forward, so the creation path was never
exercised. Two `CI Release branch` runs on one branch were never serialized either.

## Options considered

### Option A — dispatch after creation, and creation pushes never publish (chosen)

The job `dispatch-release` in `ci-master.yml` dispatches `ci-release.yml` on the new branch with the checked commit as
input `sha`, only when the push of `Create release branch` reports that it created the ref. The job condition of
`ci-release.yml` refuses push events with `created`, `deleted` or `forced` set.

- **Pros:** a small change; the native `paths` filter keeps its meaning for every update; the creating push and the
  dispatch exclude each other by event type, not by timing; the dispatched run refuses a branch that moved on.
- **Cons:** two routes into one workflow; `actions: write` is needed, in a job of its own; a dispatch whose response
  is lost leaves its outcome uncertain and must not be retried automatically; updates stay subject to the 3,000-file
  cap.

### Option B — one push route, with the path decision made in a read-only gating job (declined)

Drop the `paths` filter from the push trigger. A job without publishing credentials compares the trees before and
after the push against the same allowlist, admits a new branch at the checked `master` commit explicitly, and gates
the publishing job.

- **Pros:** one route, no dispatch, no diff cap.
- **Cons:** a local evaluator of the glob allowlist that has to match GitHub's semantics and stay a superset of the
  filter of `ci-master.yml`.
- **Rejected because:** it reimplements path matching to fix a single path that a dispatch fixes with less code.
  Revisit if an update push is ever missed because of the diff cap.

### Option C — drop the `paths` filter without a gate (declined)

- **Rejected because:** pull requests are merged straight into release branches, for example the fix #1258 into
  `release_2026-1`, and without the filter a merge that changes only documentation or repository housekeeping would
  cut a release. Revisit if release branches stop accepting pull requests.

### Option D — dispatch after creation behind a wait-and-count guard (declined)

Revision `0a6b5f3b13` of PR #2293: wait 30 seconds, list the `CI Release branch` runs of the branch, and dispatch
only if there are none.

- **Rejected because:** a push run registered after the count still releases beside the dispatched run, and both pick
  the same `.0`, because a run picks its version before the build and creates its draft only after the deploy. Once
  creation pushes are skipped, the count would also see the skipped run and suppress the only release.

## Decision

**Chosen: Option A.** It removes the dependency on how GitHub filters a creating push, and makes a double release from
the creating push and its dispatch impossible by construction. Serializing the release runs of a branch covers the
remaining overlap, a dispatched run and an update pushed right after it. Option B wins if the diff cap ever costs an
update release.

## Key technical details

- `.github/workflows/ci-release.yml`:
  - The `if` of job `build` admits `workflow_dispatch` and a push with `created`, `deleted` and `forced` all false.
  - `concurrency` on job `build`, group `ci-release-<ref>`, without cancelling: a run picks its version before the
    build and creates its draft after the deploy, so an overlapping second run on the branch would pick the same
    version. A waiting run is replaced by a newer one, which builds the branch tip and so contains its commits.
  - The first step, `Verify the release ref`, runs before checkout, signing and deployment. It checks the exact form
    `refs/heads/release_<year>-<number>` (the job condition compares the prefix case-insensitively) and, with a
    non-empty `sha` input, that the branch still points at that commit. An empty input keeps manual runs working.
  - The draft targets the built commit (`github.sha`), not the branch, so the tag created on publication points at
    what was deployed.
- `.github/workflows/ci-master.yml`:
  - Job `build` runs on `refs/heads/master` only, because the `branches` filter does not limit `workflow_dispatch`,
    and its first step repeats the check case-sensitively.
  - The release version derived from `pom.xml` must be `v<year>.<number>.0`, and the branch name
    `release_<year>-<number>`; a malformed version is refused instead of being cut down to a wrong release line.
  - The lookup asks for the exact ref with `git ls-remote --exit-code`: 0 exists, 2 absent, anything else fails the
    run; a found answer must name exactly that ref, because `ls-remote` matches ref tails. The previous lookup piped
    the answer into `grep`, so a failed `ls-remote` read as an absent branch.
  - `Create release branch` reports creation only when `git push --porcelain` flags the ref with `*`. A ref that
    appeared after the lookup is fast-forwarded or rejected instead; the step then fails for inspection and nothing is
    dispatched.
  - `Update release branch` fast-forwards to `$GITHUB_SHA`, the commit the run checked, instead of the current
    `origin/master`, and pushes nothing when the branch already contains it.
  - `cancel-in-progress: false`: a newer run waits rather than cancelling one that may have pushed a new branch and not
    yet dispatched. The group is prefixed with `ci-master-`, because groups are shared by all workflows.
  - `dispatch-release` holds only `actions: write`, has no checkout and runs no third-party action; the build job's
    actions receive its token through their default inputs, so the permission stays out of it. It sends API version
    `2026-03-10`, which answers with the id and URL of the started run, and logs the URL.
- A workflow runs in the version stored at the ref it runs on. A branch cut before this change, such as
  `release_2026-3`, keeps the old workflows.

## Verification

- `actionlint` (Docker image `rhysd/actionlint`) on both workflows reports nothing that it does not report for
  `origin/dev` as well.
- The `run` blocks of the changed steps, executed with `bash -e` (the runner's default shell) against a throwaway bare
  repository: the version check accepts `v2027.1.0` and refuses `v2027.0` and `v2027.1.2-beta.0`; the lookup answers
  absent, absent while only `release_2027-10` exists, present, fails for an unreachable remote (exit code 128) and for
  an answer that names only a ref ending in the name; a new branch is reported as created, while a ref that appeared
  behind the commit (`' '`) or at it (`'='`) fails the step; the update moves the remote branch exactly to
  `$GITHUB_SHA` and pushes nothing when the branch already contains it; the ref check refuses
  `refs/heads/release_2027-1-fix` and `refs/heads/Release_2027-1`, passes a matching `sha` and refuses another.
- `X-GitHub-Api-Version: 2026-03-10` is accepted by the API (`gh api versions` lists it, and a read with the header
  answers with that version selected).
- Not exercised: the job condition of `ci-release.yml` on a real creating push, the concurrency groups (including
  whether a job skipped by its condition joins its group) and the dispatch itself. The first live run is the cut of 2027.1. Its `CI Master branch` log must show the URL of the dispatched run,
  and exactly one `CI Release branch` run must publish, with event `workflow_dispatch`; a push run for the creating
  push, if GitHub starts one, must show job `build` skipped.

## Consequences & open follow-ups

- **Recovery.** If `dispatch-release` fails, or the run is cancelled by hand after the push, the branch exists and the
  next `CI Master branch` run takes the update path and dispatches nothing. An error from the dispatch call does not
  prove that GitHub rejected it, and an empty run list right after it proves nothing either. One operator, with
  nothing else released on that line meanwhile:
  1. Look for a `CI Release branch` run on the branch whose job `build` ran (a run for the creating push with `build`
     skipped is expected). If one ran, follow it; a failed one needs its deploy steps checked.
  2. Check that the version has no tag, no release under its name or tag on any page of the release list, and no
     pending or published deployment on Maven Central, and that the branch points at the intended commit. Stop on any
     doubt.
  3. Dispatch once with the full commit: `gh workflow run ci-release.yml --ref release_<major>-<minor> -f sha=<commit>`.
     Never re-run `dispatch-release` instead; it would resend the request without these checks.
- A force-push to a release branch no longer releases; follow the same checks and dispatch by hand if a release is
  intended.
- Review findings left for separate work: credential-holding steps in jobs of their own; the release lookups in
  `ci-release.yml` read the first 100 releases only; a run that crashes after the deploy and before its draft leaves
  nothing that stops the next run from picking the same version; the `paths` filter of `ci-master.yml` lacks the root
  `pom.xml`, so a merge changing only that file does not move the release branch.

## Related work

- `2026-09-15-release-branch-pushes-as-a-github-app` — superseded **in part**: its rule never to dispatch from
  `ci-master.yml` now applies to fast-forwards only. The App identity, the ruleset bypass and the push trigger for
  updates stand.
- `2026-08-02-ci-release-pipeline-patch-versioning-fix` — the original dispatch, and the tag-scanning version
  resolution both routes rely on.

## Timeline

- **2026-12-14** — release PR #2291 merged; `release_2026-3` created without a release run; a manual dispatch failed
  at signing (fixed by #2295); 2026.3.0 released by the fast-forward after #2297; the first fix (PR #2293) reviewed
  and replaced by this one.
