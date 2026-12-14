---
title: Dispatch CI Release when CI Master creates a release branch, and sign with maven-gpg-plugin 3.2
date: 2026-12-14
updated: 2026-12-14 13:50
status: accepted
kind: fix
issues: [2292]
prs: [2293]
areas: [.github/workflows, pom.xml]
supersedes: [2026-09-15-release-branch-pushes-as-a-github-app]
superseded-by: []
relates: [2026-08-02-ci-release-pipeline-patch-versioning-fix]
---

# Dispatch CI Release when CI Master creates a release branch, and sign with maven-gpg-plugin 3.2

`CI Master branch` dispatches `CI Release branch` right after it creates a new `release_*` branch. A fast-forward of an existing release branch still starts `CI Release branch` through its own push trigger
and is never dispatched. The release profile signs with `maven-gpg-plugin` 3.2.8 instead of 1.6.

## Why

The release of 2026.3, the first new minor cut since `2026-09-15-release-branch-pushes-as-a-github-app`, stopped
twice (#2292).

**The new branch did not start a release.** `CI Master branch` created `release_2026-3` at the merge commit of the
release PR, and no `CI Release branch` run followed, while CodeQL started from the same push. The most likely reason:
GitHub evaluates the `paths` filter of a push that creates a branch as "a two-dot diff against the parent of the
ancestor of the deepest commit pushed", and "if there are no files changed, the workflow will not run". A new release
branch always points at a commit that `master` already has, so its push brings in no commits. GitHub also stops
evaluating a diff after its first 3,000 files, and this release changed about 5,000, so that cap cannot be ruled out
from one event. Every push-triggered release before 2026.3 was a fast-forward, which brings in the merged commits, so
this path was never exercised.

**Signing failed.** The manually dispatched run stopped in the first module:

```
[INFO] --- gpg:1.6:sign (sign-artifacts) @ evita_root ---
gpg: Sorry, no terminal at all requested - can't get input
```

`actions/setup-java` was bumped from v5.6.0 to v6.3.0 on 2026-11-23, after 2026.2.22. v6 no longer writes the
`gpg.passphrase` server into `settings.xml`; it leaves the passphrase only in the environment variable, which
`maven-gpg-plugin` reads from 3.2.0 on. With 1.6, gpg got no passphrase and tried to prompt for one. Nothing between
releases signs, so the bump went unnoticed.

### Previous state

`2026-09-15-release-branch-pushes-as-a-github-app` removed the dispatch that `2026-08-02` had introduced and relied on
the App-authored push "for a fresh branch and a fast-forward alike". It ruled out any dispatch from `ci-master.yml`
because the push would also fire and the release would build twice. That holds for a fast-forward only.

## Options considered

### Option A — dispatch only after creating a branch (chosen)

A job of its own, `dispatch-release`, runs after `build` only when `Create release branch` created the branch, and
calls the workflow dispatch API for `ci-release.yml` on that branch with `GITHUB_TOKEN`. A `workflow_dispatch` created
by `GITHUB_TOKEN` starts a run, unlike a push by it.

- **Pros:** the `paths` filter keeps its meaning for every push that does bring in commits; the dispatch follows only
  the step whose push did not start the workflow, and it checks that no run exists before it dispatches.
- **Cons:** two trigger paths again, and the double-trigger rule now has an exception that a reader must understand.

### Option B — drop the `paths` filter from the push trigger of `ci-release.yml` (declined)

- **Pros:** one trigger path; covers any reason a push filter might miss.
- **Rejected because:** pull requests are merged straight into `release_*` branches (for example #1260 and #1261,
  which only untracked files), and without the filter each of them would cut a release. Revisit if the ruleset starts
  refusing pull requests into `release_*`.

### Option C — sign by passing the passphrase on the command line (declined)

`-Dgpg.passphrase=$MAVEN_GPG_PASSPHRASE` would keep plugin 1.6 working.

- **Rejected because:** it puts the passphrase into the Maven command line, where any process listing on the runner
  sees it; 3.2.8 deprecates the `passphrase` parameter because "it may leak sensitive information". Pinning
  `actions/setup-java` back to v5 was declined too: Dependabot would bump it again.

## Decision

**Chosen: Option A and plugin 3.2.8.** Option A fixes the one path that cannot work and leaves the filter where it
protects something. The plugin bump is what setup-java v6 documents as required.

## Key technical details

- `.github/workflows/ci-master.yml` — job `dispatch-release` dispatches after `Create release branch`, signalled by
  the `release_branch_created` output; `Update release branch` must never lead to a dispatch. The dispatch is a job of
  its own because a job's permissions apply to its `GITHUB_TOKEN` as a whole, and the build job's third-party actions
  receive that token through their default inputs (`actions/setup-java` has `token: ${{ github.token }}`). The
  dispatch job holds only `actions: write`, has no checkout and runs no third-party action; the build job keeps
  `contents: read`, and its pushes still authenticate as the release bot App. It calls the dispatch endpoint directly
  through `gh api`, which needs only `actions: write`.
- Because the cause above is inferred from one event, a push-triggered run cannot be excluded for every new minor.
  Two runs started together would resolve the same version and both deploy it, since `ci-release.yml` creates its
  draft only after the build. `dispatch-release` therefore waits 30 seconds and dispatches only when the branch has no
  `CI Release branch` run yet. The window left is a push-triggered run registered later than that.
- `pom.xml`, profile `release-sign-artifacts` — `maven-gpg-plugin` 3.2.8 reads `MAVEN_GPG_PASSPHRASE`, the variable
  `ci-release.yml` already sets. The workflows name it through `gpg-passphrase-env-var`, which replaced the deprecated
  `gpg-passphrase` input. Because the name is the plugin's default, setup-java writes no `gpg.passphraseEnvName`.
- A wrong passphrase in the repository secrets now fails with `gpg: signing failed: Bad passphrase`, a missing one
  with the "no terminal" message above. The two point to different fixes.

## Verification

- Local reproduction with a throwaway ed25519 key in a temporary `GNUPGHOME`, `MAVEN_GPG_PASSPHRASE` set, no
  `gpg.passphrase` in `settings.xml`, the agent restarted before each run:
  `mvn -B -N -P release-sign-artifacts verify -Dmaven.test.skip=true`. With 1.6 it fails with the message from the
  release run; with 3.2.8 it signs and `gpg --verify` reports a good signature; with 3.2.8 and a wrong passphrase it
  fails with "Bad passphrase".
- The CI Master PGP check (`mvn org.simplify4u.plugins:pgpverify-maven-plugin:check -pl '!:evita_long_running_tests'`)
  passes with the new plugin.
- The changed workflows parse with SnakeYAML 2.7. `actionlint` is not available locally.
- Live: the 2026.3.0 release run exercises the signing through the fast-forward path. The dispatch is exercised by the
  next new minor; its `CI Master branch` log must show `Dispatched CI Release branch` and exactly one release run.

## Consequences & open follow-ups

- Releases are the only builds that sign. A signing step with a throwaway key in `CI Dev branch` would catch the next
  break of this kind before a release; it is not part of this change.
- The release process on the wiki should say to check that `CI Release branch` started after `CI Master branch`.
- If `dispatch-release` fails after the branch exists, the next `CI Master branch` run takes the fast-forward path
  and does not dispatch. Recover with `gh workflow run ci-release.yml --ref release_<major>-<minor>`.

## Related work

- `2026-09-15-release-branch-pushes-as-a-github-app` — superseded **in part**: its rule never to dispatch from
  `ci-master.yml` now applies to fast-forwards only. The App identity, the ruleset bypass and the push trigger stand.
- `2026-08-02-ci-release-pipeline-patch-versioning-fix` — the original dispatch and the tag-scanning version
  resolution this record relies on.

## Timeline

- **2026-12-14** — release PR #2291 merged; `release_2026-3` created without a release run; manual dispatch failed at
  signing before any upload; #2292 filed; PR #2293 opened.
