---
paths:
  - "**/*.java"
---

# Deprecation Policy

## What `since` means

`@Deprecated(since = "X")` follows the JDK's own convention: **`X` is the version in which the element became deprecated** — the first release that ships the deprecation notice.

It is **not**:
- the last version the element was still valid/recommended (a common mistake — this reads one or more releases too old)
- the version the element was originally introduced
- for backward-compatibility shim classes (see below), the on-disk format vintage they still support

When adding a new `@Deprecated`, use the version currently in development (the reactor `pom.xml` version, stripped of `-SNAPSHOT`/`.RCx`) — that's the release this deprecation will actually ship in.

## No exception for backward-compatibility shims

This applies uniformly, including to Kryo backward-compatibility reader classes (`*Serializer_20XX_Y.java`, `Migration_20XX_Y.java`) and other born-deprecated compat shims. Even though these classes' names already encode a format vintage (e.g. `AttributeSchemaSerializer_2024_11` reads the format as of release `2024.11`), `since` must still be the version *this class* became deprecated — i.e. normally the release right after the vintage in its name, when the superseding format/serializer landed. Do not repurpose `since` to restate the vintage; that information belongs in the class name and the `@deprecated` JavaDoc prose (e.g. "removed once no version prior to X is used"), which is a *separate* removal-safety threshold and may legitimately differ from `since`.

## Verifying values

Run `tools/audit-deprecated-since.sh` (no arguments audits the whole repo; pass one or more file/directory paths to scope it) after adding or auditing `@Deprecated` annotations. It walks each annotation line's full git history to find the commit that actually introduced the deprecation, and cross-checks the declared `since` against the first release tag that actually contains that commit.

Known tool limitations (verify flagged mismatches by hand before "fixing" them):
- Doesn't follow renames across files, and can lose tracking across very large same-file diffs — a relocated (not newly deprecated) member can be misflagged.
- Can conflate two separate, near-identical boilerplate sibling classes (common in the Kryo serializer family) as if one were a rename of the other.
- For not-yet-released commits it falls back to the reactor `pom.xml` SNAPSHOT version, which is a best-effort guess, not authoritative — a release train can close before a commit lands, pushing it into the next one.

## History

`tools/process_deprecated.sh` / `tools/update_deprecated.sh` previously backfilled `since=` on bare `@Deprecated` annotations using `git tag --merged <commit>` (the newest tag already released *before* the commit) — this is the "last valid version" mistake described above, baked into a tool. Both scripts now use `git describe --tags --contains` (the first tag that actually *contains* the commit) instead. If you find an already-annotated `since=` value that predates this fix, don't assume it's correct — run the audit tool.

## Removing deprecated backward-compatibility code

A removal campaign removes what the release it ships in no longer has to read or serve. The version in a class name
and the `since` value say nothing about that. Decide each item by what can still reach it.

**An in-place upgrade never retires a Kryo reader. Only a rebuild does.** Storage is append-only, and compaction copies
records raw (`OffsetIndex#copySnapshotTo` reads them with `StorageRecord.readRaw`). A record therefore keeps the
`serialVersionUID` it was written with until its owner is modified. No storage protocol upgrade rewrites every record:
the v4→v5 WAL migration rewrites only the framing, and the other steps rewrite only the parts they convert. So a catalog
that the supported releases upgraded in place can still hold entity bodies, schemas, index parts and WAL mutations
written by much older releases.

**The floor is an operating decision, and each release states it.** 2027.1 supports catalogs whose content was rebuilt
(reindexed from its source data) by evitaDB 2026.1 or newer. Given that floor, a reader goes when its UID was already a
backward-compatible UID at the floor release's tag and was not the live `serialVersionUID` of its class there. Read
both at the tag (`git show v2026.1.0:<configurer>`). Code that exists only to read such a format follows the same
test: legacy carriers, layout branches, stored-name folds. `CatalogHeaderSerializer_2025_6` has 2025.6 in its name, yet
2026.1 still wrote its format, so it stays. A catalog upgraded in place across the floor stops loading, so the
release's upgrade note must state the floor and say that such a catalog has to be rebuilt.

**The engine directory is not a catalog.** Its WAL has existed since 2025.7 and no catalog rebuild rewrites it. Its
unrotated files keep engine-level schema mutations, which the engine change-capture streams read. A reader of a UID
that the engine WAL can hold stays until the engine directory passes the floor too. These are the
`WalKryoConfigurer` readers of a UID that any release from v2025.7.0 on wrote as live, such as the `*_2026_1`
schema-mutation readers and the old-UID aliases of the `Modify*Mutation` classes.

Rejected alternatives:

- **Keeping every reader that a catalog upgraded in place could still need.** The 2027.1 campaign started with this
  rule. *Rejected because:* no migration rewrites every record, so the rule keeps about sixty readers, their tests and
  their legacy decode branches forever. It was dropped once every production catalog had been rebuilt on 2026.1.
  Revisit it if a release has to support in-place upgrades across a format change again.
- **Adding a migration that rewrites every record so that the old readers can go.** *Rejected because:* that migration
  needs the very readers it means to remove, and it runs in the next release anyway. A rebuild reaches the same state
  without new machinery. Revisit it if rebuilding stops being an option for the catalogs that a release supports.

Two more rules:

- **Storage protocols go by the release that wrote them, checked at the tags.** Read
  `git grep "int STORAGE_PROTOCOL_VERSION" <tag>`. For example, 2026.1 still writes protocol 4, the same as
  2025.7.1-2025.8, so the v4→v5 path stays while 2026.x data must load.
  - Refuse a dropped protocol with `ObsoleteStorageProtocolException`, and refuse a catalog header whose
    `serialVersionUID` is no longer supported the same way. Do both before any preflight or write, so that the engine
    still starts.
  - An old format is not corruption. Neither the refusal nor the log may call it that. The one exception is a
    bootstrap file written before 2025.4: its record size cannot be told from a damaged record, so it fails with
    `CorruptedRecordException`, whose message names both causes.
- **gRPC fields go when no supported released client needs the server to read or write them.** Check the client
  converters at the release tags, the client that the server bundles (evitaLab), and the client's write path as well as
  its read path. Reserve the number and the name of every removed field.
