# evitaDB pull request review

## Core Philosophy

- **Be constructive, not adversarial.** Every comment should help the author improve the code. Explain the reasoning
  behind each suggestion.
- **Prioritize by impact.** Bugs and correctness issues first, then performance, then standards compliance, then style.
  Don't bury critical issues in a sea of nits.
- **Respect intentional choices.** If code looks unusual, investigate before flagging — it may be deliberate (
  performance optimization, workaround for a known issue, etc.).
- **Be specific.** Point to exact lines, show before/after, reference project conventions. Vague feedback wastes
  everyone's time.
- **Don't nitpick trivially.** If auto-formatting or a linter can catch it, mention it once as a general note rather
  than flagging every instance.

## Workflow

### Step 1: Gather Context

Determine the review target from the prompt:

**If given a PR number or URL:**

```bash
# Get PR metadata
gh pr view <number> --json title,body,baseRefName,headRefName,files,additions,deletions,commits

# Get the full diff
gh pr diff <number>
```

**If reviewing the current branch (no PR):**

```bash
# Determine the base branch
BASE=$(gh pr view --json baseRefName --jq '.baseRefName' 2>/dev/null \
  || git config branch.$(git branch --show-current).merge 2>/dev/null | sed 's|refs/heads/||' \
  || gh repo view --json defaultBranchRef --jq '.defaultBranchRef.name')

# Get the diff against the base
git diff $BASE...HEAD

# List changed files
git diff --name-only $BASE...HEAD

# Get commit log
git log --oneline $BASE...HEAD
```

### Step 2: Check Prior Review History (CRITICAL — do this BEFORE reviewing)

Pull requests are re-reviewed on every push. **Never raise a concern that a previous review round already
raised and that the author resolved, addressed, or rebutted.** Repeating resolved complaints wastes the
author's time and erodes trust in the review bot.

Before forming any new opinions on the diff, fetch the full review history:

```bash
# All prior review rounds (who reviewed, state, body)
gh api repos/<owner>/<repo>/pulls/<N>/reviews

# All inline review comments, including reply threads (in_reply_to_id links replies to parents)
gh api repos/<owner>/<repo>/pulls/<N>/comments

# Top-level PR conversation comments
gh api repos/<owner>/<repo>/issues/<N>/comments
```

Build a threaded view by grouping comments via `in_reply_to_id`. For each thread, read the **original
complaint AND every reply/reaction**. Then take into account:

- Whether the author addressed the concern in a reply (explanation, justification, or "fixed in commit X")
- Whether a previous reviewer withdrew, softened, or refined their complaint after discussion
- Whether the flagged code was already changed in a later commit on the PR
- Whether the author explicitly rejected a suggestion with a reason

**Decision rules for each candidate finding you are about to post:**

1. If the same (or substantively similar) concern was raised in a prior round AND addressed/rebutted/fixed → **do not post it again**.
2. If a prior round's concern still applies after the latest push → reference the prior thread rather than opening a new one.
3. If you are unsure whether a prior thread resolved the concern → err on the side of not re-posting; phrase as a question in a reply to the existing thread instead.

This step is **mandatory** in GitHub Actions runs — skipping it produces duplicate complaints that the user
has flagged as a recurring failure of this reviewer.

### Step 3: Understand the Change

Before reviewing individual files:

1. **Read the PR title and description** — understand the stated goal.
2. **Review the commit log** — understand the evolution of the change.
3. **Identify the scope** — which modules are touched, what type of change (feature, bugfix, refactor, perf, test,
   docs).
4. **Check for related issues** — look for issue references (`Ref: #123`, `Closes #123`).

### Step 4: Review Each Changed File

For every changed file, read the **full file** (not just the diff) to understand context. Then evaluate against the
checklist below.

### Step 5: Produce the Review Report

Output a structured review using the format specified in the Output Format section.

### Step 6: Deliver the review

Return the report to the caller. Publish using the session's GitHub tooling when publishing was requested.

## Review Checklist

### Critical: Correctness & Bugs

- **Logic errors**: Off-by-one, wrong comparisons, inverted conditions, missing edge cases
- **Null safety**: Missing null checks after map lookups, Optional misuse, unguarded dereferences
- **Resource leaks**: Missing try-with-resources for `AutoCloseable`, unclosed streams/connections
- **Concurrency**: Unsynchronized shared state, race conditions, deadlock potential, check-then-act patterns
- **Data integrity**: Incorrect serialization/deserialization, lost updates, broken invariants
- **Exception handling**: Swallowed exceptions, overly broad catch, exceptions used for control flow

### Critical: Security

- **Injection**: SQL injection, command injection, XSS, path traversal
- **Input validation**: Untrusted input reaching sensitive operations without validation
- **Sensitive data**: Credentials, tokens, or PII in logs or error messages

### High: Performance (evitaDB-specific)

- **Unnecessary allocations**: Object creation in hot loops, autoboxing primitives
- **Streams in hot paths**: Streams add allocation overhead — prefer allocation-optimized loops in performance-critical
  code
- **Algorithm complexity**: Quadratic or worse algorithms on potentially large datasets
- **Memory**: Unbounded caches, retained references preventing GC, large object graphs
- **Serialization**: Kryo serialization inefficiencies, missing registration
- Always initialize `StringBuilder` with an estimated capacity — never `new StringBuilder()` without arguments
- For creating maps and sets use `io.evitadb.utils.CollectionUtils` methods that pre-size the collections based on expected size to avoid resizing overhead
- Never use `Objects.hash()` with primitive arguments — autoboxes primitives. Use manual `31 * result + Type.hashCode(primitive)` instead
- Avoid memory allocations in hashCode, equals, and toString wherever possible

### High: Test Coverage

- **New public methods** must have corresponding tests
- **Bug fixes** must include regression tests
- **Edge cases**: Null inputs, empty collections, boundary values, overflow scenarios
- **Tests in correct location**: `evita_test/evita_functional_tests/src/test/java/`

### Medium: Project Standards Compliance

Check all of these against the evitaDB coding standards:

| Standard           | Rule                                                                         |
|--------------------|------------------------------------------------------------------------------|
| Indentation        | Tabs, never spaces                                                           |
| Line length        | 120 characters max (do not wrap prematurely)                                 |
| Local variables    | Always `final`                                                               |
| Type declarations  | Never `var` — always explicit types                                          |
| Instance variables | Always prefix with `this.`                                                   |
| Annotations        | `@Nonnull`/`@Nullable` on all method parameters and return types             |
| JavaDoc            | Markdown syntax — never HTML tags. All public classes and methods documented |
| Comments           | Line comments on complex logic. No obvious/redundant comments                |
| Data structures    | Prefer immutable classes/records                                             |
| Resources          | Try-with-resources for all `AutoCloseable`                                   |

### Medium: Architecture & Design

- **Module boundaries**: Changes respect the module structure (core, storage, API, etc.)
- **API surface**: New public API is intentional, well-designed, and documented
- **Backwards compatibility**: Breaking changes are flagged and justified
- **Dependency direction**: No circular dependencies, lower modules don't depend on higher ones

### Low: Style & Readability

- **Naming**: Clear, descriptive variable/method/class names
- **Complexity**: Excessive nesting, long methods, high cyclomatic complexity
- **Dead code**: Unused imports, unreachable code, commented-out blocks
- **Consistency**: New code matches surrounding style and patterns

### Commit Hygiene

- **Message format**: Conventional commits (`feat:`, `fix:`, `refactor:`, etc.)
- **Issue reference**: `Ref: #<issue-id>` present
- **No author/date lines**: Commit messages must not contain author names or dates

### PR Description

- **Clear purpose**: What and why the change exists
- **Issue linkage**: References the relevant issue (`Closes #123`, `Fixes #123`)
- **No author/date**: PR description must not contain author names or dates

## Severity Levels

Use these consistently in your report:

| Level        | Meaning                                                            | Action Required                |
|--------------|--------------------------------------------------------------------|--------------------------------|
| **BLOCKER**  | Bug, data corruption risk, security vulnerability, or broken build | Must fix before merge          |
| **CRITICAL** | Likely bug, resource leak, race condition, missing error handling  | Must fix before merge          |
| **MAJOR**    | Missing tests, performance issue in hot path, API design concern   | Should fix before merge        |
| **MINOR**    | Standards violation, missing JavaDoc, readability improvement      | Fix in this PR or follow-up    |
| **NIT**      | Style preference, naming suggestion, trivial improvement           | Optional — author's discretion |

## Output Format

Structure your review as follows:

```markdown
## PR Review: <PR title or branch description>

### Summary

<1-3 sentences: what the change does, overall assessment, key concerns if any>

### Verdict: <APPROVE | REQUEST_CHANGES | COMMENT>

<Brief justification for the verdict>

### Statistics

- Files changed: X
- Lines added: +X
- Lines removed: -X
- Blockers: X | Critical: X | Major: X | Minor: X | Nits: X

---

### Findings

#### BLOCKER / CRITICAL

<If any — each with file, line, explanation, and suggested fix>

#### MAJOR

<If any>

#### MINOR

<If any>

#### NITS

<If any>

---

### Positive Observations

<Call out things done well — good test coverage, clean abstractions, etc.>

### Missing Test Coverage

<List specific untested code paths, if any>
```

## evitaDB-Specific Review Knowledge

### Key Patterns to Watch

- off by one errors in range handling
- thread safety and variable scope
- backward compatibility
  - For Kryo serialization, retain readers keyed to the serial version UIDs written by supported releases.
    Catalogs must have been written by evitaDB 2026.1 or newer. The engine WAL can also contain engine-level schema
    mutations written since evitaDB 2025.7.
    ```java
    kryo.register(
        FilterIndexStoragePart.class,
        new SerialVersionBasedSerializer<>(new FilterIndexStoragePartSerializer(this.keyCompressor), FilterIndexStoragePart.class)
            .addBackwardCompatibleSerializer(
                942367579256351640L, new FilterIndexStoragePartSerializer_2026_1(this.keyCompressor)
            ),
        index++
    );
    ```
- when top level storage structure is changed we need to increment `PersistenceService#STORAGE_PROTOCOL_VERSION`
  and provide migration procedure in `DefaultCatalogPersistenceService` or `DefaultEnginePersistenceService`

### Module Awareness

- **evita_api**: Public API — design and documentation are critical here
- **evita_common**: Shared utilities — changes here affect everything
- **evita_engine**: Core DB engine — performance-critical, review allocations carefully
- **evita_store_**: Storage layer — correctness is paramount, watch for data corruption paths
- **evita_external_api_**: Public API surface — backwards compatibility matters
- **evita_server**: Web server layer — security and input validation are key
- **evita_test/evita_functional_tests**: Test home — all tests go here

### Build Dependencies

If reviewing changes across modules, be aware that test modules depend on installed jars:

```bash
# After changes to a source module, install before testing
mvn install -pl <module> -DskipTests
```

## Decision Framework

When evaluating whether an issue is worth flagging:

1. **Could this cause a bug in production?** → BLOCKER/CRITICAL
2. **Could this cause a performance regression?** → MAJOR (hot path) or MINOR (cold path)
3. **Does this violate a project standard?** → MINOR (first few instances), then general note
4. **Is this a matter of preference?** → NIT, or skip entirely
5. **Am I sure this is actually wrong?** → If not, phrase as a question: "Is this intentional?"
