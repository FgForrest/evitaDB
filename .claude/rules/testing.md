---
paths:
  - "**/test/**/*.java"
  - "**/evita_test/**/*.java"
  - "**/evita_functional_tests/**/*.java"
  - "**/evita_performance_tests/**/*.java"
---

# Testing Conventions

- **Framework**: JUnit 5
- **Fast test location**: Functional and unit tests live in `evita_test/evita_functional_tests/src/test/java`.
  See the module table below for the other suites.
- **Test naming**: Use format `shouldDoSomethingWhenCondition` or `shouldThrowExceptionWhenCondition`
- **Display names**: Use `@DisplayName` for entire class and for test methods to provide clear descriptions (do not repeat class description content in method descriptions)
- **Coverage**: Automatically generate test cases for all public methods
- When creating new test consider implementing helper interface `io.evitadb.test.EvitaTestSupport` that provides utility methods for working with folders, ports, certificates and similar helpful things
- When creating tests consolidate similar tests in nested classes using `@Nested` annotation
- **No Java `ObjectOutputStream`/`ObjectInputStream` round-trip tests.** Many core classes (e.g. `Bitmap` implementations, index data structures) implement `java.io.Serializable` and declare a `serialVersionUID`, but they are **never** persisted via the Java object-serialization stream — persistence goes through **Kryo** serializers (`evita_store`). Testing `Serializable` round-tripping asserts a contract the system does not rely on. Test the actual persistence path (Kryo) instead, where one exists.

## Tag taxonomy

Every test method must carry **at least one layer tag** and **at least one capability tag** from
`io.evitadb.test.TestTags`. The policy is enforced by `TestTagPolicyFilter` in **strict mode by
default** — an untagged test aborts discovery, so the build fails before any test executes. Set
`-Dtest.tag.policy=warn` to downgrade to logging-only, or `-Dtest.tag.policy=off` to silence the
check entirely (only useful for ad-hoc local iteration on a freshly-stubbed test class).

- **There are no cost tags.** A test that cannot run reliably is fixed or removed, not quarantined behind a
  tag no workflow runs.
- **There is no `slow` tag.** A test too slow for the fast loop goes to `evita_long_running_tests`, which
  runs as a whole under `-P longRunning` (the weekly `long-running-tests` workflow). A slow tag inside
  `evita_functional_tests` used to exclude a test from every workflow at once - the fast loop filtered it
  out and the long-running profile never ran that module.
- **Layer (≥1 required)**: `contract`, `engine`, `indexing`, `storage`, `driver`, `server`,
  `external_api`, `rest`, `graphql`, `grpc`, `lab`, `system_api`, `observability_api`, `cli`,
  `test_harness`
- **Capability (≥1 required)**: `query`, `filter`, `order`, `require`, `attribute`, `hierarchy`,
  `facet`, `price`, `histogram`, `reference`, `schema`, `transaction`, `wal`, `cdc`, `cache`,
  `session`, `proxy`, `export`, `stream`, `serialization`, `expression`, `comparator`,
  `observability`, `task`, `security`, `data_type`, `traffic_engine`, `management`, `fulltext`, `test_harness`

A facet test exercising the GraphQL surface should carry e.g.
`@Tag(GRAPHQL) @Tag(EXTERNAL_API) @Tag(FACET)`. Tags can be applied at class level (inherited by all
methods) or per method. `indexing` and `test_harness` are listed on both axes and satisfy the policy
on their own.

Reworking the gate: it must raise from a phase whose exceptions JUnit propagates — a
`TestExecutionListener` will not do, the platform swallows those. Prove it by making a real build
fail; see `documentation/adr/2026-08-03-test-tag-policy-gate-via-post-discovery-filter.md`.

When introducing a new tag, add it to `TestTags` and register it in either `LAYER_TAGS` or `CAPABILITY_TAGS`. The taxonomy is intentionally flat — no `cap:` / `surface:` prefixes.

## Test modules

The test suite is split across four sibling modules under `evita_test/`:

| Module | Contents | Surefire default |
|---|---|---|
| `evita_test_support` | Fixtures, helpers, the tag-policy listener | n/a (helpers, no tests) |
| `evita_functional_tests` | Fast functional + unit tests | runs |
| `evita_long_running_tests` | Slow / generative / soak tests | `<skipTests>true</skipTests>` |
| `evita_documentation_tests` | Markdown + multi-language code-sample runners | `<skipTests>true</skipTests>` |

`evita_performance_tests` lives outside the default reactor (loaded via the `full` Maven profile) and is explicitly excluded from the tag taxonomy.

## What to run before a push

Run the tests that belong to the change and leave the full suite to CI. For a pull request into `dev`, the `build` job
of the `PR Review` workflow runs the complete functional suite, with the release fixtures and the tests that need
Docker. A local full run takes longer, and several at once overload the machine.

1. **Run the changed test classes and the tests of the changed production classes.** Use them while you work.
2. **Before the push, run every test with the related tags.** Take the tags of the changed code and of the code that
   calls it. An entity builder, for example, needs `reference | proxy`, because entity proxies are built on it:
   ```bash
   mvn -pl evita_test/evita_functional_tests -am test -P unitAndFunctional -Dgroups="reference | proxy"
   ```
   A broad tag such as `reference` selects thousands of tests. When the change touches one layer, narrow it down with a
   layer tag, for example `(reference & contract) | proxy`.
3. **Read the CI result.** The pull request is ready when the `build` job is green. Until then, say that the full suite
   has not run. When a test outside the chosen tags fails, fix it and add its tag to the next local run.

Run the full suite locally when CI does not cover the change or the tags cannot describe it:

- **A pull request into another branch than `dev`**, such as a backport to `release_YYYY-M`. The release and master
  workflows build with `-Dmaven.test.skip=true`, so nothing else runs the tests.
- A change of shared test support, of the Surefire configuration or of the build itself.
- A CI failure that depends on the whole suite, such as the order of tests, ports or load.

The long-running and documentation suites keep their own rules below.

## Running tests

- **Parallel runs on one machine** — pass different `-Devita.test.portBase=7000` values to Maven for each run.
  The port manager reads the base once at construction; the default is `5560`, and valid bases are `1024..65000`.
  Space bases far enough apart for all ports allocated by each run.
- **Default fast loop** — the `unitAndFunctional` profile runs the functional tests; the long-running and documentation modules are skipped via their own surefire config:
  ```bash
  mvn -pl evita_test/evita_functional_tests test -P unitAndFunctional
  ```
- **Tag-filter expressions** — pass to surefire via `-Dgroups` / `-DexcludedGroups`; JUnit 5 supports boolean expressions:
  ```bash
  mvn -pl evita_test/evita_functional_tests test -P unitAndFunctional -Dgroups="facet & external_api"
  mvn -pl evita_test/evita_functional_tests test -P unitAndFunctional -Dgroups="(query | indexing) & !external_api"
  ```
- **Documentation runners** — `mvn -P documentation`. The matching profile in the docs module flips its `skipTests` to `false`; the root profile sets `skipTests=true` everywhere else, so only documentation tests run. Running them against anything but the public demo server takes a rig — see "Documentation runners" below.
- **Slow / long-running tests** — `mvn -P longRunning`. Same pattern as `documentation`; selects only the long-running module.
- **Release upgrade fixtures** — the functional tests' build writes them in `generate-test-resources` with the
  released engines (`tools/fixtures/GenerateReleaseFixtures.java`), so the first build on an empty local repository
  needs Maven Central. `-DreleaseFixtures.skip=true` builds without it; the release upgrade tests then fail, each
  naming the fixture it misses. IntelliJ needs
  `mvn generate-test-resources -P intellij-idea-only -pl evita_test/evita_functional_tests` after every rebuild of the
  module.
- **Picking the right tags for a code change** — map the changed source path to layer + capability tags. For example, a change under `evita_engine/src/main/java/io/evitadb/index/facet/` calls for `facet | indexing`; under `evita_external_api/evita_external_api_rest/` use `rest & external_api`. The full path-to-tag mapping is documented in the `TestTags` JavaDoc and in the bulk-tagging script committed during the rollout.

## Documentation runners — running them locally

`UserDocumentationTest#testDocumentation` turns every fenced example in `documentation/user/en/**` into a
dynamic test and executes it in each language it is written in. Out of the box it runs them against
**`Environment.DEMO_SERVER`** — the public `demo.evitadb.io:5555` — which is the wrong target for verifying a
branch: that server runs a different build from the one you are changing, and in a sandbox the packets are
dropped anyway. Verifying a change means pointing the runners at a local server, which is
**`Environment.LOCALHOST`**, and that takes four steps in order.

**1. Seed the dataset from the published archive, every time. Never reuse a directory another build wrote.**

```shell
wget https://evitadb.io/download/evita-demo-dataset.zip
rm -rf <rig>/data-demo && mkdir -p <rig>/data-demo
unzip -d <rig>/data-demo evita-demo-dataset.zip      # the archive contains a bare `evita/` catalog folder
```

The archive carries the catalog and **no engine bootstrap record**; the server writes a fresh one on first
start. A directory left over from an earlier run does carry one, and its `EngineState` is pinned by a serial
version UID — so a copy last opened by a newer build stops an older one dead before any port opens:

```
StoredVersionNotSupportedException: Cannot deserialize class
io.evitadb.spi.store.engine.model.EngineState with serial version UID <n>.
Supported backward compatible versions for this class are: ...
```

That is not a defect in the branch under test. It is a stale `evitaDB.boot`, and re-seeding is the fix.
Seed a **copy**, never the working `data/` directory — the runners execute write examples.

**2. Start a server over that copy, on plain HTTP.**

TLS is where this rig goes wrong, so take it out of the picture: `api.endpointDefaults.tlsMode=FORCE_NO_TLS`.
A generated self-signed certificate means trust configuration on three separate clients, and mTLS is not
self-consistent here anyway — with `api.endpoints.gRPC.mTLS.enabled=true` the server serves `client.crt` /
`client.key` and then rejects the client presenting them, because the generated certificate is not in
`allowedClientCertificatePaths`.

**3. Point the harness at it.** **Five** edits, all of them **working-tree only — never commit them**:

| file | change |
|---|---|
| `UserDocumentationTest#testDocumentation` | `Environment.DEMO_SERVER` → `Environment.LOCALHOST` |
| `rest/RestTestContext` | `https://localhost:5555` → `http://localhost:5555` |
| `graphql/GraphQLTestContext` | `https://localhost:5555` → `http://localhost:5555` |
| `evitaql/EvitaTestContext` | `ClientTlsOptions.tlsEnabled(false)`, `useGeneratedCertificate(false)` |
| `src/test/resources/META-INF/documentation/evitaql-init.java` | same, on its `LOCALHOST` branch |

**The fifth one is the easy one to miss, and it costs a whole run.** It is a *resource*, not a source file,
and it is the JShell bootstrap every JAVA example evaluates - so it builds its **own** `EvitaClient` and none
of the four above reach it. Its `LOCALHOST` branch ships `useGeneratedCertificate(true).mtlsEnabled(true)`,
which against a plain-HTTP server fails at startup for every Java example at once:

```
JavaExecutionException: Failed to download certificates from server http://localhost:5555/system/server.crt
```

185 errors, one per Java example, all with that single line. The count is the tell: an error total in the
high hundreds with one repeated message is a rig fault, not a branch fault.

Keep an apply/revert script next to the rig rather than editing by hand, and revert **before** pushing.
Under `LOCALHOST` the examples marked `local` are skipped by design — they start their own embedded instance
and would collide on the port.

**4. Run the factory by name, not the class.**

```shell
mvn -o -P documentation -pl evita_test/evita_documentation_tests -am test \
  -DroaringBitmap.skipTests=true \
  -Dtest='UserDocumentationTest#testDocumentation' \
  -Dsurefire.failIfNoSpecifiedTests=false
```

`-Dtest=UserDocumentationTest` also selects `testSingleFileDocumentation()`, a debug factory pinned to one
file against `DEMO_SERVER`. Its javadoc says "the test is disabled" but it carries no `@Disabled` (its sibling
does), so it runs first and, in a sandbox, burns minutes of kernel SYN-retry per `EvitaClient` construction
before the real sweep starts.

### Judging the result

**A green run is not the bar, and never has been.** The recorded snippets drift from the published dataset —
histogram and price-bucket counts especially — so a correct branch still fails a couple of dozen examples.
The bar is an **A/B against the same lineage**: run the identical rig on the branch and on its merge base,
sort the failing example names, and `diff`. An empty diff is the pass; a non-empty one names exactly what the
branch changed. Comparing against a baseline from a *different* lineage silently attributes lineage
differences to the branch — and reads as the branch having fixed or broken examples it never touched.

## Reading test results — the false-green traps

These bite when running a **targeted** class from the command line and reading the outcome. Some make a green,
correct change *look* broken or unrun; the worse half do the opposite — they print `BUILD SUCCESS` while proving
nothing at all. Treat every `BUILD SUCCESS` that is suspiciously fast, or that reports a test count you did not
expect, as unproven until you have read the count.

- **The console names a test class by its `@DisplayName`, and its count covers every `@Nested` child.** The convention here is to consolidate methods into `@Nested` inner classes (see above), so most test classes have **no** direct `@Test` methods. Surefire prints one `Tests run: N … -- in <display name>` line per top-level test class, and N is the whole class: direct methods plus all nested ones. The outer `.txt` report (`target/surefire-reports/io.evitadb.<...>.<Class>.txt`) carries the same total under the fully qualified name. So when you search the console for a class, search for its `@DisplayName`, not its class name — and nested display names never appear there at all.
- **Never attribute a count to a nested class without the XML.** Neither the console nor the `.txt` splits a class by its nested classes, and a number quoted as "the nested class has 31" is the kind that ends up in a decision record. The XML carries one `classname` per testcase, as the binary name `Outer$Nested`:
  ```shell
  grep -o 'classname="[^"]*"' target/surefire-reports/TEST-<fqcn>.xml | sort | uniq -c
  ```
  The same file's `tests="N"` attribute is the authoritative class total. Note also that a run with `-am` builds and tests upstream modules too, so the console aggregate spans more than the module you targeted — sum the XML files when you need the figure for one module.
- **Verify test execution.** Use `-P unitAndFunctional` to match the CI fast suite and check
  `target/surefire-reports` for the expected test count. A successful Maven command alone does not establish
  that the intended tests ran.
- **Stale engine jar in the local repository after a signature change.** A dependent test module resolves
  `evita_engine` from the local repository — see the next bullet for where that actually is — not from its
  freshly-compiled `target/classes`. After any signature / type-parameter / method change in `evita_engine`,
  reinstall it before running dependent-module tests:
  ```bash
  mvn -o -pl evita_engine install -DskipTests
  ```
  Skip this and the failure surfaces as a **compile** error in the test module (e.g. `wrong number of type arguments; required 3`, `NoSuchMethodError`) that points at test code which is actually fine — the stale binary is the real cause.
- **The local repository is not always `~/.m2` — check `MAVEN_OPTS` before you reason about what is installed.**
  Some environments (sandboxed agent runs among them) configure a **split** local repository, so that a build's own
  project artifacts land in an isolated directory while third-party jars still resolve from the shared host
  repository. The mechanism is two properties, normally arriving via `MAVEN_OPTS`:
  ```
  -Dmaven.repo.local=/tmp/.maven-cache            # isolated; this project's own artifacts are WRITTEN here
  -Dmaven.repo.local.tail=<host>/.m2/repository   # read-only fallback for everything else
  ```
  When they are set, `mvn install` writes to the isolated directory and **`~/.m2/repository` is never touched** —
  so "I reinstalled the engine" and "the engine jar under `~/.m2` is fresh" are different claims, and inspecting
  the wrong one will tell you the opposite of the truth. When they are **not** set (an ordinary developer machine,
  or an agent running outside its sandbox), only the shared repository exists and `settings.xml` decides it — here
  `<localRepository>${env.HOME}/.m2/repository</localRepository>`. Do not hard-code either path: read
  `MAVEN_OPTS`, and if an isolated repository is configured, look there **first**. The directory name is not
  guaranteed to be `/tmp/.maven-cache`, and it may not exist at all.
- **`evita_long_running_tests` must be built *with* `evita_functional_tests`, and `install` cannot rescue
  it.** It depends on functional_tests' **test-jar** for shared fixtures, but functional_tests sets
  `maven.install.skip=true`, so that test-jar is *never* refreshed in `~/.m2` — `mvn install` on it prints
  "Skipping artifact installation" and exits **successfully**, which is what makes this one so easy to
  misdiagnose. Building the long-running module alone therefore resolves whatever `-tests` jar happens to
  sit in the local repository, possibly months stale, and you get dozens of compile errors against helper
  signatures (`AssertionUtils.assertSavepointCommitKeeps` and friends) pointing at long-running test code
  that is perfectly correct. Always use one reactor:
  ```bash
  mvn -pl evita_test/evita_functional_tests,evita_test/evita_long_running_tests test -P longRunning
  ```
  The tell is a signature in the error that exists nowhere in the source: compare the compiler's
  `declared in method` line against the current declaration **before** touching a single call site.
  `javap -cp <local-repo>/.../evita_functional_tests-<version>-tests.jar io.evitadb.utils.AssertionUtils` settles
  it in one command.
- **`mvn test-compile` reports `BUILD SUCCESS` without compiling anything.** After a signature change in an
  upstream module (`evita_api`, `evita_engine`), the incremental compiler can decide the test sources are current
  and print `Nothing to compile - all classes are up to date.` — hiding every breakage the new signature caused. It
  once concealed 36 broken call sites this way. Only `clean test-compile` surfaces them. **After any upstream
  signature change, `clean` is not optional**, or the compile step proves nothing.
- **`-Dtest` with exclusions only fails the build for a reason that has nothing to do with your change.** A
  pattern made purely of negations — `-Dtest='!SomeTest,!OtherTest'`, measured alongside `-Dgroups` — also
  selects classes surefire otherwise skips, among them the deliberately untagged fixtures nested in
  `TestTagPolicyFilterTest`. Discovery then aborts with `Test tag policy violated: 4 test(s) are missing required
  tags`, naming `UntaggedFixture` and its siblings, before a single test runs. Do not go tagging those fixtures —
  they exist to prove the gate fires. Always lead with an explicit include: `-Dtest='**/*Test,!**/SomeTest'`,
  and check the count is the one you expected.
- **`-Dtest` naming an *abstract* base class selects nothing.** Several functional suites are written as an
  abstract base with concrete per-scope subclasses (`AbstractEntityByAttributeFilteringFunctionalTest` and its
  siblings). Surefire matches the pattern against class *names* and then finds nothing runnable, so
  `-Dtest='AbstractEntityByAttributeFilteringFunctionalTest'` prints `Tests run: 0` and `BUILD SUCCESS` — measured,
  and `failIfNoTests` does **not** rescue it, since surefire treats "pattern matched a class" as tests having been
  selected. Name the concrete subclasses instead. Find them with
  `rg -l 'extends <AbstractClassName>' --glob '*.java'` before you rely on the run.
- **`-Dtest='Class#method'` selects nothing when the method lives in a `@Nested` class.** Because the convention
  here is to consolidate methods into `@Nested` inner classes, the method is almost never declared on the outer
  class, and the outer-class selector therefore matches no method: `Tests run: 0`, `BUILD SUCCESS`, again
  regardless of `failIfNoTests`. Use the nested wildcard —
  `-Dtest='TrigramSubstringSearchTest$*#shouldRejectAFalseCandidate'` — which was measured to select exactly the
  one method (`Tests run: 1`) where the plain `Class#method` form selected zero. Quote the argument so the shell
  leaves `$*` alone.
- **`-DsurefireArgLine` silently replaces JaCoCo's agent rather than appending to it.** The surefire `argLine` is
  built from `${surefireArgLine}`, which `jacoco:prepare-agent` populates. Passing `-DsurefireArgLine=...` on the
  command line is a *user property* and therefore **wins outright**, dropping the coverage agent from the forked
  JVM. Coverage silently reports nothing — and, because the agent changes timing and retained memory, any
  behaviour that depends on it changes too: at least one heap-accounting assertion only fails when the agent is
  present. If you need to add a JVM flag, add it without displacing that variable, and state in your findings
  whether the agent was in the fork.
- **`-DfailIfNoTests=false` does not cover a reactor run, and `-Dsurefire.failIfNoSpecifiedTests=false` does.**
  When `-pl` spans a module with no matching tests — `evita_engine` alongside a `-Dtest=` pattern naming only
  functional-test classes — that module's surefire aborts the build with `No tests matching pattern ... were
  executed`, and `-DfailIfNoTests=false` does **not** suppress it. Measured: a run that printed `BUILD FAILURE`
  having executed **zero** tests. The flag that works is `-Dsurefire.failIfNoSpecifiedTests=false`. Confirmed
  independently by two agents in the same session, each of whom lost a run to it first.
- **A backgrounded `mvn ... > log 2>&1; echo "EXIT=$?"` reports the `echo`'s status, not Maven's.** The wrapper
  exits 0 while the build failed, so a harness that surfaces the wrapper's code announces success over a
  `BUILD FAILURE`. Measured twice in one session — once on a 22,256-test sweep that ended in 8 errors and was
  reported as exit 0. Capture Maven's own code (`mvn ...; echo "EXIT=$?"` as the *last* command, or test `$?`
  immediately) and, either way, grep the log for `BUILD SUCCESS` / `BUILD FAILURE` rather than trusting an exit
  code that passed through a wrapper. Pairs badly with the flag above: together they make "zero tests, build
  failed" read as green.
- **Concurrent agents in one working tree corrupt each other silently.** Two Mavens over one
  `evita_engine/target/` produced a byte-buddy `Cannot resolve type description for io.evitadb.core.Evita` and a
  `mvn clean` that could not delete `target/classes` — neither a code fault. Worse, a counterfactual harness that
  snapshots a source file, mutates it, and restores it will **erase** anything another agent wrote to that file in
  the window, with no error anywhere; `cp -p` preserves mtime, so a timestamp check cannot even detect it
  afterwards. Serialize builds, keep exactly one writer per file, verify a restore by CONTENT (`cmp` against the
  snapshot, or grep for the edits you expect) and never by mtime, and build counterfactuals into an isolated
  local repository so a mutated jar cannot reach the shared `-Dmaven.repo.local` other agents resolve from.
- **An execution agent that reports nothing has not necessarily done nothing.** An empty `git diff --stat` and an
  empty `ListAgents` can BOTH be true while the agent is still mid-turn; neither is a completion signal, and two
  false signals agreeing is not confirmation. Only the task-completion notification is. Acting on the pair once
  produced two writers on one file in this repo.
- **`unzip` is not installed here, and fails silently through a pipe.** `unzip -l some.jar | grep -c Foo` returns
  `0` whether or not `Foo` is present, because the pipeline swallows the missing-binary error and `grep` counts an
  empty stream. That reads as "the class is absent" and can convince you the wrong artifact is installed. Use
  `jar tf` for archive listings, and `javap` to inspect what a class actually contains.
- **`evita_test/evita_performance_tests` builds only under the `full` profile.** A plain
  `mvn clean install` never compiles that module, so it reports `BUILD SUCCESS` having compiled *none* of it —
  a change that does not compile at all looks verified. Measured: a rename touching 63 classes in that module
  passed a full reactor build that silently skipped every one of them. To actually compile it:
  `mvn -o -P full -pl evita_test/evita_performance_tests test-compile`. The general form of the trap is that a
  green reactor build only proves the modules the *active profiles* selected, so whenever a change lands outside
  the default set, name the module you compiled rather than trusting the top-level result.
- **A JMH benchmark jar shades its constants at package time.** Editing a constant in `evita_engine` and
  re-running an existing `benchmarks.jar` measures the OLD value, and the run looks entirely healthy — a gate
  constant that changed from admitting to declining will silently take the other branch and the two "arms" then
  measure the same path. Before trusting any benchmark that depends on a constant, `javap -p -constants` the
  packaged jar and confirm the value, then repackage. This has fired twice.

## Waiting for concurrency — the asymmetry that decides flakiness

Tests run in **parallel forks that contend for CPU**. A wall-clock budget that is comfortable on an idle
laptop is not comfortable in CI, so every wait has to be chosen by what it is asserting — not by what
felt long enough when it was written.

**Positive waits ("this must happen") are the flake risk. Negative waits ("this must not happen") are not.**
A loaded machine can only make work take *longer*, so it pushes a positive wait toward expiry (false
failure) and a negative wait toward holding (still passes). The two therefore get opposite treatment:

- **Positive → latch, and generous.** Use `CountDownLatch` / `join` sized to the work, awaited at **30 s**.
  A generous bound costs nothing on a passing run — the latch returns the instant the work completes —
  and still fails a genuine hang. Prefer one latch over a barrier when both would do.
- **Negative → short, and left alone.** `assertFalse(latch.await(250, MILLISECONDS))` is correct as-is.
  Do **not** lengthen it "to be safe": it cannot fail spuriously, and every extra millisecond is paid on
  every run. The real caveat is that a short window *proves less* on a loaded box — that is reduced
  sensitivity, not flakiness, and the fix is a better seam, not a bigger number.

**Never poll with `Thread.sleep`.** `for (i < N && !condition) Thread.sleep(20)` is the worst of both:
slower than needed when the code works, and expiring when the machine is busy. It is a positive wait
wearing a loop — replace it with a latch. `Thread.sleep` is acceptable only as a *detection widener*
(a 1 ms pause **inside** a task to make an overlap observable), where a slow machine makes detection
more likely and can never cause a false failure. Say which one it is in a comment.

**A stress loop belongs in `evita_long_running_tests`, never in the fast loop.** When an interleaving
cannot be hit deterministically — no seam exists between the two statements that race — the answer is not
to give up on coverage, and not to sweep the loop into `evita_functional_tests` either. In the fast loop a
probabilistic test fails once per few hundred CI runs and teaches everyone to press re-run. That module
exists precisely for tests that need time and an idle box. Put it there, and in order of preference:

1. **Introduce a real seam** and test it deterministically in the fast loop, if one can exist.
2. **Stress test in `evita_long_running_tests`, ENABLED** — sweep the timing rather than fixing it,
   and **state the calibration**: what counterfactual makes it fail, and how fast. A stress test that no
   longer fails when the guarded code is removed has silently become decorative, and only a recorded
   calibration lets the next person notice.
3. **Leave it uncovered and say so in a comment at the site**, so the next reader does not delete it as
   dead code — last resort, and only when even a sweep cannot reach it.

**`@Disabled` is not the default here, and it used to be.** The module is reached only by the weekly
`long-running-tests` workflow, which already *is* the isolation the fast-loop objection asks for; disabling
on top of that buys nothing but invisibility. It cost exactly that once: a stress test whose javadoc said
"enable after touching X" was not run by the change that touched X, and by the time anyone did, its race
window had narrowed and it no longer failed on its own counterfactual. Reserve `@Disabled` for a test that
genuinely cannot run unattended — one that needs a truly idle box to mean anything, or that runs long
enough to blow the workflow's budget — and say which in the annotation. Tests already carrying `@Disabled`
are worth revisiting **one at a time**, not bulk-enabling: each needs its counterfactual re-measured first,
because a disabled test has had no opportunity to tell you it went blunt.

**Split the obligation, because running it more often does not cover all of it.** Weekly CI catches the
guarded code being removed or weakened. It cannot catch the test going blunt — a narrowed window passes
just as green — and nothing automatic can, short of mutation-testing the guarded method. So the
calibration is a standing human obligation, and it has to be stated **at the guarded code**, not only in
the test: whoever edits that method is not reading your test's javadoc. Name the test, give the command
that runs it, and say that making the code *faster* can be enough to decalibrate it.

Either way, name the reachable neighbour that *is* covered in the fast loop. See the `finally` re-check in
`SerialCdcExecutor.drain()` and `LongRunningSerialCdcExecutorStressTest` for the worked example.

**Name the test after the path it actually takes.** A test named for a window it never reaches is worse
than no test: it reports coverage that does not exist. Verify by reverting the code the test claims to
guard and confirming it fails — a guard that survives its own removal is guarding nothing.

**Shut fixtures down, with daemon threads.** `Executors.newSingleThreadExecutor()` creates **non-daemon**
threads; a fixture that leaks one keeps the surefire JVM alive and pollutes JVM-wide assertions made by
sibling classes in the same fork. Give fixture pools a daemon `ThreadFactory` *and* close them in a
`finally` or `@AfterEach`.

## Test performance — reuse shared datasets

Booting an embedded evitaDB instance and building a catalog is the dominant cost in a test; amortise it rather than paying it per method (see `@DataSet` / `@UseDataSet` in `io.evitadb.test.annotation`):

- Share one `@DataSet` across many `@Test` methods via `@UseDataSet` — a dataset referenced by the same name is **not** rebuilt or cleared between consecutive tests. Prefer one rich shared dataset per class over a per-method dataset.
- A test with **no** `@UseDataSet` spins up an anonymous ephemeral instance created and destroyed for that single method — convenient but slow; avoid except for genuinely one-off scenarios.
- Keep `readOnly = true` (the default) — it is what makes sharing safe. Avoid `destroyAfterTest` / `destroyAfterClass` unless the dataset was deliberately mutated; each forces a full rebuild for the next consumer.
- Request the minimum `openWebApi` — each API listed (gRPC / REST / GraphQL) starts a real server.
- Use `@IsolateDataSetBySuffix` for subclass hierarchies that alter a shared dataset differently.

See `documentation/developer/test_guidelines.md` for the fuller narrative and the dataset-annotation reference.
