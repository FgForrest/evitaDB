---
name: gql-breaking-changes
description: "Analyze GraphQL breaking changes between the public evitaDB demo server schema and the current local branch's schema. Builds the project, boots the local server, runs graphql-inspector via `tools/diff-graphql-schemas.sh`, and writes a prose summary of breaking changes and their client-facing implications. If the user provides a path to a downstream project that generates a GraphQL client from evitaDB's schema, the summary is tailored to that project specifically (TypeScript-heavy by default). Read-only: never modifies project code."
---

Open the [project runbook](../../../.claude/skills/gql-breaking-changes/SKILL.md) before starting.
Follow its procedure and resolve its references relative to the runbook.
