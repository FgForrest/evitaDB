---
name: consolidate-version-bumps
description: "Use when there are open Dependabot \"bump\" PRs (maven and/or github_actions, authored by app/dependabot) to assess, test locally, and consolidate into one commit on dev, or when reviewing/resolving Dependabot security alerts. Triggers include \"consolidate the bump PRs\", \"handle the dependabot PRs\", \"bump dependencies\", \"close the version-bump PRs\". Leaves feature/fix PRs and frozen research artifacts untouched."
---

Use this workflow only when the user explicitly requests it.

Open the [project runbook](../../../.claude/skills/consolidate-version-bumps/SKILL.md) before starting.
Follow its procedure and resolve its references relative to the runbook.
