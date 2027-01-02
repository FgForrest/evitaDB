# Contributor conventions

## Libraries

Prefer the libraries already in use — Kryo (binary serialization), RoaringBitmap (bitmaps), Jackson (JSON), Netty/Armeria (web server & client), gRPC-Java & GraphQL-Java (APIs), Logback (logging), Byte Buddy (runtime codegen), MinIO (S3 storage), Caffeine (bounded in-memory caches, see `documentation/adr/2026-11-13-graphql-parsed-document-cache.md`). Don't introduce an alternative for a job one of these already does without discussion.

The same applies to the project's own helpers: `evita_common`'s `io.evitadb.utils` package already solves most small problems, and a hand-rolled second version drifts from it. Inventory and when to reach for each: `documentation/developer/utilities.md`.

## Customer names

**Never introduce a customer's name into a decision record, into user documentation, or into code.**
Keep every number; drop every name.

Those three surfaces are where a customer name is *never* acceptable — in prose, in filenames, in
identifiers, in comments, in hardcoded paths, and in the **commit messages** that carry them. A name
scrubbed from a file but left in `git log` has not been scrubbed. Verbatim sample values from a
customer dataset count as identifying too: give the shape (`13 digits`, `two upper-case letters then
four digits`), never the value.

| Surface | Customer names |
|---|---|
| `documentation/adr/**` | **never** |
| `documentation/user/**` | **never** |
| code — identifiers, comments, hardcoded paths, test fixtures | **never** |
| agent guidance, rules, skills and agent definitions | **never** |
| blog, research, publishing, PR material, `documentation/performance/**` | **allowed** — consent covers these |

The last row is a real exemption, not an oversight: do not "fix" it. Published performance
comparisons name the datasets they compare on purpose.

**What to write instead.** Name the workload, not the customer — "a production e-commerce catalog
(~157,000 products, 18 collections)", "a production CMS catalog (972,611 articles)". For identifiers,
name the property the thing actually exercises (`PriceHeavyCatalogBenchmark`), never the industry —
sector plus a known customer list is trivially re-identifiable, which defeats the point.

**Existing violations are reported, not silently fixed.** Anonymizing takes a decision about which
label to use, and rewriting published history is the author's call. Report the existing violation for the author to resolve.

Detail and the ADR-specific application: `.claude/rules/adr.md`.

## Naming

**Search the codebase for a name before you invent one.** Two different things wearing the same name — or
one thing wearing a word the codebase already spends elsewhere — costs every future reader a lookup to
disambiguate, and costs a wide mechanical rename to fix once the name has spread through an API, its gRPC
mirror, its tests and its documentation. Ambiguity is not a cosmetic problem; comprehension is the thing
being paid for.

Before naming a new type, enum or enum constant:

```shell
rg -n "enum <Name>|class <Name>|record <Name>|interface <Name>" --glob '*.java'   # is the type name taken?
rg -rn "\b<CONSTANT>\b" --glob '*.java' -l | head                                 # are the constants taken?
```

Three checks, in order:

1. **Is the name already taken by something else?** Then either reuse that type or pick a different name.
   Never mint a second `Foo` whose values happen to read the same as the first one's.
2. **Does the codebase already have a word for this?** Follow the local vocabulary rather than a synonym —
   a package of `...Statistics` types gets another `...Statistics`, not a `...Snapshot`.
3. **Is the word load-bearing already?** Some words carry a specific technical meaning here and must not be
   borrowed: `Snapshot` / `Snapshotable` is the transactional MVCC memento mechanism, so a weakly-consistent
   read of live counters must not be called one.

Where two enums genuinely name **different axes**, name their constants after their own axis rather than
after each other: schema flags are `FILTERABLE` / `SORTABLE` / `UNIQUE` (after `filterable()`, `sortable()`,
`unique()`), physical index structures are `FILTER` / `SORT` / `UNIQUE` / `CHAIN`. Identical constant names
across two enums in one package is the failure this rule exists to prevent — and the reuse question ("should
these be one enum?") must be answered *before* the second one ships, not after.

**A formula's `CLASS_ID` is generated, never invented or copied.** It is the numeric half of the same
problem: the constant keys the result cache, so two classes sharing one can answer each other's queries.
Mint it with `tools/generate-class-id.sh <fully.qualified.ClassName>` and never regenerate it afterwards —
`FormulaClassIdUniquenessTest` fails the build on a duplicate. Why the value is seeded on the class name
rather than its signature, and what changing an existing one costs: `.claude/rules/formula-class-id.md`.

## Code Quality Requirements

- Line coverage with unit tests must be >= 70%
- All classes and methods must have comprehensible JavaDoc
- No TODO statements in committed code
- No commented out code
- No production code without a production caller when the work merges. A method, constructor, field or class that
  only tests reach is dead code: delete it together with the tests that exist only to exercise it, and rewrite tests
  that merely used it onto the paths production calls. When new code supersedes old code, the old path goes in the
  same change - it is never kept "in case it is needed later", and is re-added with its first real caller if one
  ever appears. Two exceptions:
  - **New functionality built ahead of its caller.** A step of a plan may land a new structure whose production
    caller a later step of the same plan adds, as long as both land in the same pull request. Before that pull
    request opens, every member it adds must have a production caller - check it, do not assume it.
  - Public client API retired under `.claude/rules/deprecation-policy.md`.
- `@Deprecated(since = ...)` follows a specific convention (and has a verification tool): see `.claude/rules/deprecation-policy.md`
