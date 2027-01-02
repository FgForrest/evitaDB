---
name: openapi-breaking-changes
description: "Analyze OpenAPI (REST) breaking changes between the public evitaDB demo server schema and the current local branch's schema. Builds the project, boots the local server, runs openapi-diff via `tools/diff-openapi-schemas.sh`, and writes a prose summary of breaking changes and their client-facing implications. If the user provides a path to a downstream project that generates a REST client from evitaDB's OpenAPI schema, the summary is tailored to that project specifically (TypeScript-heavy by default). Read-only: never modifies project code."
---

Open the [project runbook](../../../.claude/skills/openapi-breaking-changes/SKILL.md) before starting.
Follow its procedure and resolve its references relative to the runbook.
