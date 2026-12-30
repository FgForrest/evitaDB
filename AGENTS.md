# evitaDB contributor instructions

evitaDB is an in-memory NoSQL database used as a secondary search and lookup index. The
[README](README.md) describes the modules and their dependencies.

## Build and verification

- Run Maven on OpenJDK 21. Check `mvn -version` and follow the [toolchain setup](README.md#how-to-build-evitadb).
  The full build is `mvn clean install`.
- The fast suite is `mvn -P unitAndFunctional -pl evita_test/evita_functional_tests test`. Add `-Dtest=ClassName`
  for a targeted run. Check the Surefire reports for the expected test count. The
  [testing rules](.claude/rules/testing.md) cover tags, reactor dependencies, stale artifacts, and other profiles.
- Before a push, run the tests with the tags related to the change and leave the full suite to CI. Pull requests into
  other branches than `dev` need the full suite locally. See
  [what to run before a push](.claude/rules/testing.md#what-to-run-before-a-push).
- Use tabs for Java indentation and limit lines to **120 columns**, honoring the exceptions in
  [`.editorconfig`](.editorconfig). Check changed lines with `python3 tools/check_editorconfig.py` (`py -3` on Windows).
- For a protobuf change, run `bash tools/lint-proto.sh` with Buf or Docker available.

## Repository rules

Read the applicable guidance before making changes. The [deprecation policy](.claude/rules/deprecation-policy.md)
applies to Java APIs.

| Work | Read |
| --- | --- |
| Java, including tests | [Java style](.claude/rules/code-style.md) |
| Tests and verification | [Testing conventions](.claude/rules/testing.md) |
| Filesystem or storage SPI | [Module boundaries](.claude/rules/module-boundaries.md) |
| Persistence, recovery, or storage errors | [Durability model](.claude/rules/durability-model.md) |
| GraphQL and REST implementation | [External API structure](.claude/rules/external-api-structure.md) |
| `.proto` files | [Protobuf documentation](.claude/rules/proto-documentation.md) |
| Query formulas and bitmap suppliers | [Formula class IDs](.claude/rules/formula-class-id.md) |
| Query planning, constraint translators and sorters | [Constraint check mode](.claude/rules/query-check-mode.md) |
| User documentation | [Documentation workflow](.claude/rules/documentation.md) |
| Branches, commits, PRs and reviews | [Git workflow](.claude/rules/git-workflow.md) |
| Architectural decisions | [ADR policy](.claude/rules/adr.md) |

- Catalog filesystem access belongs in `evita_store`. Storage SPI types are contracts and perform no I/O.
- Catalog data becomes durable when the bootstrap record publishes it. Read the durability model before changing
  persistence decisions, failure handling, or messages about possible data damage.
- Search [existing ADRs](documentation/adr/README.md) for the area you are changing and read relevant consequences
  and open follow-ups. Record decisions that meet the ADR criteria. Keep working plans in `specifications/` and
  remove them when the work is finalized, following the ADR policy.
- Follow the [contributor conventions](documentation/developer/contributor-conventions.md) for customer attribution,
  naming, libraries and code quality. Keep customer names and identifying sample values out of code, agent files,
  user docs, ADRs and the commit messages that carry them. Use the existing
  [project utilities](documentation/developer/utilities.md) before adding a helper.
- Generate new formula class IDs with `tools/generate-class-id.sh <fully.qualified.ClassName>`.
  Keep existing IDs stable.
- Keep `documentation/user/en/` as the source of truth. Use Comenius for new or substantially revised
  Czech translations and preserve reviewed wording with targeted edits in `documentation/user/cs/`.
  Follow the [documentation workflow](.claude/rules/documentation.md) for source tracking and link checks.
- Preserve `documentation/research/` as the original 2020–2022 research archive. Exclude its text, metadata,
  author names and titles, benchmarks, links and assets from editorial updates, translation and modernization.
  Add historical context in the website rendering layer and publish new results separately.
- In the `author` field of blog posts and user documentation, use full names without academic titles.
  Preserve diacritics and the order of co-authors across English and Czech versions.
- Give every post under `documentation/blog/`, including drafts, exactly one `category` in its YAML front matter.
  Use the same value in English and Czech. Choose `release` for evitaDB release notes, `deep-dive` for technical
  explanations, `evitalab` for the web or desktop client, `tooling` for development tools and documentation,
  or `company` for project news, team decisions and year-end reviews.
- In a Piper/Hole session, use its mounted worktree pool for work that requires a separate checkout.
  When `$HOLE_WORKTREES_DIR` is set, create worktrees there. Outside Hole, use the project's normal Git workflow.

## Agent workflows

Use `new-constraint`, `evita-schema-change`, `new-external-api-object`, or `kryo-bwc-audit` when the task matches.
See the [agent tooling guide](documentation/developer/agent-tooling.md) for discovery, hooks, and other workflows.
