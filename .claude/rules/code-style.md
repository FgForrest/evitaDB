---
paths:
  - "**/*.java"
---

# Java Code Style

**Before writing a helper, check `documentation/developer/utilities.md`.** `evita_common`'s `io.evitadb.utils` package holds thirty shared utilities, and most of them wrap a subtlety that is easy to get wrong by hand. The rules below name the ones that are mandatory; the reference covers the rest.

- **Indentation**: Use literal tabs for Java indentation and spaces for alignment (IntelliJ SMART_TABS).
- **Line Length**: Limit lines to 120 characters — the project hard wrap (`.editorconfig`, `max_line_length = 120`)
- **Java modules**: Use Java modules to organize code
- **JavaDoc**: Use Markdown syntax for formatting in JavaDoc - never use HTML tags
- **JavaDoc tags**: every method and constructor JavaDoc (private ones included; `@Override` methods inherit theirs)
  documents each parameter and type parameter with `@param` and a non-void result with `@return`, saying what the
  signature does not: units, what `null` means, special return values. A one-line summary does not replace them.
- **Data structures**: Prefer immutable classes / records for data structures
- **Maps and sets**: create them through `io.evitadb.utils.CollectionUtils` — `createHashMap(n)`, `createLinkedHashMap(n)`, `createHashSet(n)`, `createLinkedHashSet(n)`, `createConcurrentHashMap(n)` — never `new HashMap<>(n)`. The JDK constructor takes a **bucket capacity**, not an expected element count, so `new HashMap<>(64)` rehashes once it passes 48 entries; the factories convert the count you actually know (`n / 0.75 + 1`) into the capacity the JDK wants. Two things are *not* covered and stay as they are: copy constructors (`new HashMap<>(otherMap)`), which the JDK already sizes from the source, and a genuinely unknown size, which stays `new HashMap<>()`.
- **Annotations**: Automatically add `javax.annotation.Nullable` and `javax.annotation.Nonnull` annotations to method parameters and return types
- **Optional as parameter**: `java.util.Optional` is permitted **only as a method return type**, and as a local
  variable holding one. Never declare it as a method parameter, constructor parameter, or field. A field pays a
  wrapper object per instance for something `null` already expresses, and then drags it through every copy,
  serializer and equality check on the class. An argument forces every caller to wrap while the parameter still
  accepts `null` — a signature promising a guarantee it does not give. For an optional input use a `@Nullable`
  reference instead; for optional state store the bare value and wrap it with `Optional.ofNullable(...)` at the
  read boundary. The case that tempts a field is memoizing a nullable lookup, where `null` means *not computed*
  and *absent* at once: do not separate them with an `Optional` field — recompute instead, and keep the scan
  allocation-free. `ReferenceContent#getFilterBy` is the worked example.
- **Local variables**: Use `final` for local variables
- **Instance variables**: Use `this` for instance variables
- **Type declarations**: Never use `var` - always use explicit types
- **Imports**: Wildcard imports (`import foo.bar.*;`) are **allowed** and follow IntelliJ's default auto-folding threshold (5+ imports from the same package). Do not flag or expand existing wildcard imports in reviews — this is not a project convention.
- **Resource management**: Use try-with-resources for all `AutoCloseable` resources wherever applicable
- **Documentation**: Automatically add JavaDoc to all generated classes and methods
- **`@param` and `@return`, private methods included**: every method and constructor in main code documents each
  parameter with `@param` and a non-void result with `@return`, whatever its visibility. A record documents its
  components with `@param` in the record's own JavaDoc. A private helper is read by whoever changes it next, and its
  contract - nullability, units, what an empty, negative or `null` result means - is as easy to get wrong as a public
  one's. Say what the value means to this method, not its type: `@param index the position within the posting
  list` - never `@param index the index`. Two exemptions: test code (`src/test/**`), whose methods still carry
  JavaDoc but need no tags, and an `@Override` without its own JavaDoc (the tags are inherited).
- **Comments**: Add line comments to complex logic

## Defensive Design

- **Never silently skip unexpected states.** If a code path should be unreachable (e.g., an `else` after
  exhaustive enum checks, a `default` in a switch over a closed enum), it must throw an exception
  (`GenericEvitaInternalError` or equivalent) — never `continue`, `return`, `break`, or no-op.
- Treat every unhandled enum value, unexpected type, or impossible branch as a programming error that must
  surface immediately at runtime.

## Locking

- **Never use the `synchronized` keyword**, neither on a method nor as a block, in main or test code. Guard shared
  state with `java.util.concurrent.locks.ReentrantLock` (`ReentrantReadWriteLock` when reads dominate): call `lock()`
  immediately before `try` and `unlock()` in its `finally`. Replace `wait`/`notify` with a `Condition` of that lock.
- **Why:** the project runs on JDK 21, where a virtual thread that blocks while it holds a monitor (file I/O, waiting
  for another lock) pins its carrier thread, and enough pinned carriers stall every virtual thread in the JVM. evitaDB
  starts no virtual threads itself, but an application embedding it may call it from them. A `ReentrantLock` never
  pins, and its `tryLock` with a timeout is what the storage write handles already use.
- **Lazily published state goes through a CAS, not a lock**, when building it speculatively is safe: the constructor
  has no side effects and a lost candidate can simply be dropped. Publish it with an `Atomic*FieldUpdater` (or a
  `VarHandle`) on a `volatile` field, and have the loser return the published winner, never its own candidate.
  `AttributeIndex` and `HierarchyIndex` show the shape.
- **Objects created per entity index get no lock of their own.** A `ReentrantLock` costs about 48 B per instance
  where a monitor cost nothing until contended, and every entity index (reduced indexes included) carries its own
  attribute, hierarchy and inverted indexes. For rare single-flight work on such objects, share a static pool of
  striped locks, allocated lazily, as `InvertedIndex#refreshValueIdDirectory` does.
- The only remaining `synchronized` code is the Undertow-adapted router in
  `evita_external_api_core` (`io.evitadb.externalApi.utils.path`), which #1825 replaces with Armeria's own routing.
  Do not extend it, and do not copy its pattern.

## Performance-Critical Code

- Prefer performance to readability in performance-critical code
- Avoid unnecessary memory allocations
- Avoid unnecessary object boxing
- Avoid streams - write allocation optimized loops instead
- Avoid using exceptions for control flow
- Always initialize `StringBuilder` with an estimated capacity — never use `new StringBuilder()` without arguments
- Never use `Objects.hash()` with primitive arguments — it autoboxes every primitive into an `Object`. Use manual `31 * result + Type.hashCode(primitive)` computation instead
