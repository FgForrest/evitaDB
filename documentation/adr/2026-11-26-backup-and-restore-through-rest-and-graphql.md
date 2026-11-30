---
title: The REST and GraphQL system APIs back up and restore catalogs as server tasks with a generic task and file API, binary transfers over plain HTTP routes and a chunked upload shared with gRPC
date: 2026-11-26
updated: 2026-11-30 10:00
status: accepted
kind: feature
issues: [627]
prs: []
areas: [evita_engine/src/main/java/io/evitadb/core/management, evita_engine/src/main/java/io/evitadb/core/transaction/engine, evita_external_api/evita_external_api_core/src/main/java/io/evitadb/externalApi/api/system/management, evita_external_api/evita_external_api_core/src/main/java/io/evitadb/externalApi/http, evita_external_api/evita_external_api_rest/src/main/java/io/evitadb/externalApi/rest/api/system, evita_external_api/evita_external_api_graphql/src/main/java/io/evitadb/externalApi/graphql/api/system, evita_external_api/evita_external_api_grpc/server/src/main/java/io/evitadb/externalApi/grpc/services, tools/evita-backup.sh]
supersedes: []
superseded-by: []
relates: [2026-11-18-engine-mutation-progress-by-id, 2026-11-05-backup-stops-at-the-export-limit, 2026-08-24-grpc-streaming-backpressure-readiness-gate]
---

# Backups and restores are server tasks exposed through a generic task and file API in REST and GraphQL

The REST (`/rest/system`) and GraphQL (`/gql/system`) system APIs can now back up a catalog (snapshot, point-in-time,
with WAL, full), restore it from a file on the server, from a file uploaded by the client, or to an earlier version, and
follow, cancel, list, download and delete what these produce. Every such operation runs as a server **task**: the
request validates, creates the task and returns its `TaskStatus` (`202 Accepted` + `Location` in REST); the client then
polls the task or subscribes to its changes. Binary data never goes through JSON or GraphQL - a download is a plain
streamed `GET`, an upload a sequence of binary chunks, and GraphQL serves both through plain HTTP routes next to its
endpoint. `tools/evita-backup.sh` backs up and restores a whole server over either API with nothing but `curl` and `jq`.

## Why

Issue #627: backups were reachable only through gRPC (Java driver, evitaLab), while the people asking for them script
against REST/GraphQL with `curl`. A backup of a production catalog takes minutes and produces gigabytes, so neither
a blocking call (cut by the request timeout of the HTTP APIs) nor base64 in JSON (+33 %, assembled in memory) can carry
it. Two existing asynchronous vocabularies had to be reconciled: engine operations from #995 have a `progressId` with
push but no poll, server tasks have a `taskId` with poll but no push.

### Previous state

- Only gRPC exposed backup/restore. The chunked upload (`RestoreCatalogUnary`) was implemented inside the gRPC service.
- `EvitaManagement#restoreCatalog(name, fileId)` copied the whole export file synchronously into `<fileId>.zip` in the
  work directory before submitting the task - 3.4–4.5 s for a 1.74 GB backup of a production e-commerce catalog
  (1.9 GB on disk, warm page cache, ~500 MB/s) - and concurrent restores of one file overwrote each other's copy
  (four parallel restores: the fourth failed in `RestoreTask.doRestore`, the first three survived only because the
  bytes were identical).
- Engine operations of #995 had no poll endpoint (an open follow-up of `2026-11-18-engine-mutation-progress-by-id`).

## Decisions taken

| Decision | Why |
|---|---|
| **A1** - a generic task and file API (list, get, cancel; list, get, download, delete) in both APIs, with polling **and** push | Mirrors Java/gRPC, covers every task (backup, restore, JFR, traffic export), works from `curl` |
| Push for tasks is a **polling bridge** in the API core (`TaskStatusWatcher`, P2): one poll task on the engine's service scheduler polls every watched task once a second and publishes changes | Engine untouched; a delay below 1 s is irrelevant for operations taking minutes |
| **B1 + B-i** - start operations are only asynchronous; the backup is started through a read-write session exactly as gRPC does | No change of `EvitaManagementContract`; a read-only catalog is refused synchronously (400) as in gRPC |
| **C1 + C2b** - REST `GET /files/{id}/content`; GraphQL `FileForFetch.downloadUrl` pointing to a plain route under `/gql/system`; one shared logic, a thin handler per API | GraphQL and REST can be enabled independently, so GraphQL must not depend on REST |
| Binary streaming lives in `EndpointHandler` (`StreamedFileEndpointResponse`): backpressure via `whenConsumed`, reads on the blocking executor, request timeout re-armed after every block to 300 s (`RequestTimeoutUtil`, moved from gRPC) | A slow but progressing download must never time out; only a stall does. The 300 s budget is not configurable for REST/GraphQL |
| **U1** - chunked upload with an optional `offset`, implemented once in `RestoreUploadService` (API core) and used by gRPC, REST and GraphQL | Each chunk fits `api.maxEntitySizeInBytes` and proxy limits; `offset` makes repeating a chunk idempotent |
| The scheduler's waiting task is the **only** state of an upload - no upload registry, no lock; a chunk arriving after the task left `WAITING_FOR_PRECONDITION` only reports its status | A repeated last chunk can never start the restore twice; finished tasks stay 5 min in the queue, which answers late repeats without a tombstone |
| **a2** - restore from a server file is one `SequentialTask`: `ExportFileFetchTask` (copy into a unique `restore-copy-<uuid>.zip`) then the restore steps; name, availability and file are checked synchronously | The request returns immediately for any size; copies of concurrent restores never collide; the copy is cancellable with the task |
| A request that created a task cancels it when its response is not delivered (`EndpointExecutionContext#addUndeliveredResponseCallback`, wired in `EndpointHandler#serve` and through the GraphQL context) | Either the client has the `taskId`, or the work does not go on - otherwise a client retrying after a timeout starts the operation twice |
| Engine operations get a poll endpoint: `GET /catalogs-async/progress/{progressId}` and `query engineMutationProgress`, backed by `Evita#getEngineMutationProgressStatus` | The backup script needs a reliable completion signal for activation and replace; reading does not extend retention |
| Paths: every asynchronous operation lives under `/catalogs-async/` (the ones creating a task answer `202`; an upload chunk answers `200` with the upload state, and only the last one creates work); restore and upload have their own literal paths without `{name}` (`/catalogs-async/restore`, `/catalogs-async/restore-upload`) | A `{name}` segment under `/catalogs-async/` always denotes an existing catalog (#995 convention); literals are routed before `{name}` (tested with a catalog named `restore`) |
| The catalog is named by `name` in REST and GraphQL (`backupCatalog(name: …)`, `{"fileId", "name"}`, `restore-upload?name=…`), while gRPC keeps `catalogName` | It is the convention of both system APIs since 0.9 (`catalog`, `renameCatalog`, `deleteCatalogIfExists`, the `{name}` path and the `name` of `CreateCatalogRequest`) and of all engine mutations of #995 (`createNewCatalog`, `makeCatalogAlive`, ...); each API stays consistent with itself |
| GraphQL mutations carry no `...WithProgress` suffix | The suffix means "returns a `progressId` for `onEngineMutationProgressChange`"; these return a `TaskStatus` observed by `onTaskStatusChange` |

## Rejected outright

| Option | Rejected because | Revisit if |
|---|---|---|
| A2 - wrap tasks into `Progress` and reuse `EngineMutationProgressRegistry` / `onEngineMutationProgressChange` | Different id space, no result (no `fileId`), the name "engine mutation" would lie, unrelated operations would share retention, and the registry hangs on `applyMutationInternal`, not on the scheduler | - |
| A3 - unify `Progress` and `Task` into one operation model | Cross-cutting, breaking change of `evita_api`, the engine and all three APIs - far beyond the issue | A long-term redesign of the asynchronous model is planned |
| P1 - a listener inside the engine tasks for instant push | It would have to sit on `ServerTask` (`SequentialTask` does not extend `AbstractServerTask`), funnel about eight status writes into one and make sequences forward step events - an engine change for an API concern | Push is needed for short tasks, or subscriptions grow into the hundreds |
| B2 - a blocking backup variant | It holds a pool thread for minutes and is cut by the request timeout (same reasoning as #995) | - |
| B-ii - make `EvitaManagementContract#backupCatalog` return `Task` | Breaking for Java clients and nothing needs it; the session API already returns a `Task` | A Java user needs the task id from the management API |
| C2a - GraphQL `downloadUrl` pointing into the REST API | GraphQL would depend on REST being enabled | - |
| C2c - serve downloads from `evita_external_api_system` (`/system/`) | That endpoint bootstraps clients, often without TLS/mTLS, and would hand out complete data | - |
| C2d - presigned S3 URL / `302` | S3 only, bypasses the server | Downloads through the server become a bottleneck on S3 |
| U2 - one streamed `POST` of the whole file | Needs a per-route exception from `maxRequestLength`, streaming of the body, timeout re-arming, hits proxy limits and restarts from zero after a failure - gRPC client streaming was abandoned for the same reasons | A convenience for small files is wanted (it can be a single-chunk upload) |
| U3 - GraphQL multipart upload | Not supported natively by graphql-java and still one request (all problems of U2) | - |
| Upload as a "server file", then `restoreCatalog(name, fileId)` | The file would live in the export storage (subject to `sizeLimitBytes` and purge) and be copied again for the restore - on disk twice | - |
| A switch disabling downloads | The system API already allows destructive operations; the real boundary is access to the API (network, mTLS), and gRPC `FetchFile` has no switch. Documented instead | Operators ask to expose the system API without data access |
| a1 - restore from a server file assembled in the API core | Every API including gRPC and evitaLab has the same synchronous-copy defect; it is an engine fix, not an API feature | - |
| b - keep the synchronous copy | REST/GraphQL request timeouts (2 s default) cut a 3.4 s copy while the copy and restore go on - the client retries and restores twice | - |
| Client-generated upload ids | A repeated **first** chunk cannot be recognized (the client has no `fileId` yet); it starts a second upload and the first one is discarded by the 10-minute purge of waiting tasks. Accepted as a known limitation | Orphaned first chunks of large uploads become a disk problem |
| A lock around chunk writes (global, striped, or per `fileId`) | It only resolves rare races of a chunk with its own retry, whose worst outcome is an error and a new upload, never damaged data (the restore publishes nothing until the archive unpacked; a damaged archive is tested to fail the restore). A per-id lock would also need a map with cleanup | Concurrent chunks of one upload become a supported use case |
| Renaming `catalogName` to `targetCatalogName` for restores | gRPC would need a new field and a deprecation (a plain rename breaks generated clients including evitaLab and JSON transcoding); consistency across APIs is worth more | - |
| Naming the catalog `catalogName` in REST and GraphQL too, as in the Java API and gRPC | Either the new fields would differ from the rest of the system API (`createCatalog(name:)` next to `backupCatalog(catalogName:)`), or the released GraphQL fields (`catalog`, `renameCatalog`, `deleteCatalogIfExists`) and the REST `{name}` would have to be renamed - a breaking change needing deprecated aliases. The released `onCatalogChange(catalogName:)` stays the one exception | The system APIs get a new major version |
| Restoring over an existing catalog | Kept refused as in gRPC and evitaLab; replacing is a separate, explicit step (`--on-conflict replace` in the script uses restore + activate + `replace`) | - |
| `Content-Disposition` with only `filename*=UTF-8''…` | `curl -J` does not read it; catalog names are ASCII classifiers, so the plain quoted form suffices | Non-ASCII file names appear |

## Key technical details

- `ExportFileFetchTask` owns its local file: a failed or interrupted copy deletes it; `release()` (attached to the
  sequence's completion) deletes it unless the copy is still running, in which case the copy deletes it when it stops -
  `SequentialTask#cancel` completes the future while the step in flight still runs. Copies left by a crash are swept
  by `FileManagementService` on start by their `restore-copy-` prefix. The task type of such a restore is
  `ExportFileFetchTask, RestoreTask, registerInactiveCatalog`, so filtering by `RestoreTask` (evitaLab) still finds it.
- `RestoreUploadService`: a failed chunk write is truncated back to the size before the chunk (interrupt flag cleared
  around the truncate). The offset check is written as `offset <= size - length` so it cannot overflow. A repeated
  chunk that finds the archive complete but the task still waiting submits it - the earlier submission must have
  failed. Two concurrent submissions of the last chunk: the second fails on `TaskStatus#transitionToIssued`, the
  restore runs once (tested).
- `TaskStatusWatcher` reads only through `getTaskStatus`, never the waiting-task lookup, which would refresh the
  activity of an abandoned upload. "Not found" is reported after two consecutive misses because `Scheduler#getTaskStatus`
  is not atomic with the purge of the queue. A failure is a normal terminal item (`FAILED` + public message), never
  `onError`; a status read that throws ends the subscription with the error. One instance per `ExternalApiServer`. The
  polls run as a `DelayedAsyncTask` on `Evita#getServiceExecutor()` - no thread of its own - scheduled by the first
  subscription and paused by a poll that finds nothing watched, so an idle server does not tick. The tick shares the
  service pool with the backups and restores it reports on: while every service thread is busy, the push waits until
  one frees - delayed, the terminal item is never lost. Once the scheduler is shut down the polls stop; a new
  subscription then completes every open one, and `ExternalApiServer#close` completes the rest.
- Upload chunks are written on the transaction executor **detached** from request cancellation
  (`executeAsyncInTransactionThreadPoolDetached`), so a timed-out request loses only its response, never half a chunk.
- REST serializes `Long` values as strings (REST convention): `read`, `totalSizeInBytes`; the GraphQL upload route does
  the same so the two upload contracts are identical. The stack trace of a task (`exceptionWithStackTrace`) is never
  exposed, as in gRPC.
- Not found is answered explicitly by each handler (`NotFoundEndpointResponse`). The global exception mapping was
  deliberately left alone: `TaskNotFoundException`, `FileForFetchNotFoundException` and `CatalogNotFoundException`
  extend `EvitaInvalidUsageException` (400), and remapping them globally would change the #995 endpoints.
- Pagination uses `pageNumber`/`pageSize` - the names of the gRPC requests and of the output `PaginatedList` - rather
  than the `number`/`size` arguments of the GraphQL data API, whose context comes from the field they hang on. The
  pages have the shape of `PaginatedListDescriptor`. Filters are singular repeated query parameters in REST
  (`taskType`, `state`, `origin`) and plural list arguments in GraphQL (`taskTypes`, `states`, `origins`), following
  each API's convention.
- A task result is exposed as `resultFile` (a `FileForFetch`) or `resultText`, mirroring the gRPC `oneof`, rather than
  as a GraphQL union - simpler for clients and identical in both APIs.
- The progress of a restore from a server file jumps to 50 % once the copy ends: `SequentialTask` weighs its steps
  equally regardless of their duration. Cosmetic, accepted.
- The first block of a download - including opening the file on S3 - must arrive within the ordinary request timeout
  (2 s by default), because the streaming budget is re-armed only with it. The file is opened before the headers are
  written so a missing file is still a `404`.
- `DELETE /tasks/{taskId}` answers a bare boolean (the plan sketched `{cancelled}`), the same value GraphQL returns.
- A later upload chunk is not checked against the `totalSizeInBytes` of the first one (the API core cannot read the
  size the restore task was created with). A smaller value starts the restore early, a larger one never does; the
  upload then fails or is purged after 10 minutes - no data is damaged.
- A backup of a read-only catalog is refused because the backup needs a read-write session (`EvitaSession` checks
  `!isReadOnly()`), although a backup writes nothing; why that check exists is not evident from the code. REST and
  GraphQL behave as gRPC (`400`); supporting it is a separate change across all APIs.
- The script: backups run one at a time and each archive is deleted from the server after download, because parallel
  exports can push each other out of the size-limited export storage. It does not retry a backup whose message contains
  `.sizeLimitBytes` - fragile, but `TaskStatus` carries no other distinguishing mark. `--on-conflict skip` does not
  verify that the existing catalog comes from the backup. A catalog backed up while warming up is restored warming up,
  so the script switches it to `ALIVE` after activation. A single-chunk upload whose response is lost after the
  restore already created the catalog is reported as failed (the repeated first chunk finds the name taken).
- Behaviour changes for existing clients: a restore from a server file refuses a taken or malformed name and a missing
  file synchronously (before: a failed task); `RestoreCatalogUnary` requires the same `catalogName` on every chunk and a
  positive `totalSizeInBytes`, reports an unknown `fileId` as not found and an overflow as invalid usage (before: an
  internal `UnexpectedIOException`), so the gRPC status codes of those errors change.
- The "not delivered" hook fires on any exceptional completion of the response writer. A reset after the headers were
  sent therefore cancels a task whose `Location` the client may already hold; the task list remains the way to find
  a task whose response was lost after it was written.

## Verification

- Engine: `ExportFileFetchTaskTest` (copy, size mismatch, missing file, broken read, cancellation in the middle, release
  while copying), `RestoreCatalogFromServerFileTest` (inactive result, no leftover copy, `RestoreTask` type filter,
  four concurrent restores of one file, synchronous refusals), `FileManagementServiceTest` (leftover sweep),
  `EngineMutationProgressRegistryTest$PollingTest`.
- Core: `RestoreUploadServiceTest` (16 cases: offsets, repeated and concurrent last chunk, damaged archive, overflow,
  name collision, unknown upload, rollback of a failed write, read-only engine), `TaskStatusWatcherTest` (12,
  including the pause on an empty watch set and the resume with the next subscription),
  `EndpointExecutionContextTest$UndeliveredResponseCallbacks`.
- APIs: `SystemRestManagementFunctionalTest` (13: backup → poll → download → delete, full backup, 404s, read-only
  catalog → 400 without a task, chunked upload → restore, 413, restore from file + activation polled by progress id,
  restore to version, filtered listings, catalogs named `restore`, `restore-upload`, `progress` and `actions` routed
  to the catalog, WebSocket of a finished task, backup of a `WARMING_UP` catalog restored `WARMING_UP`, OpenAPI) and
  `SystemGraphQLManagementFunctionalTest` (6, including the plain download/upload routes and the subscription).
- Work outlasting the request timeout: `SystemManagementSlowWorkTest` (6, ~11 s) runs its own server on real pools
  with a 1 s request timeout and a single service thread the test holds, so every task waits in the queue
  deterministically. Every task-creating operation of both APIs (backup, full backup, restore to version, restore from
  a server file - whose copy has not started - and the last upload chunk) answers within the timeout; the tasks then
  finish with no `restore-copy-` file left. Also: a task cancelled while queued reads `FAILED` with a public message
  in both APIs and no stack trace in REST (GraphQL has no such field), the WebSocket pushes a live `QUEUED` →
  `FINISHED` change, a 6 MB file streams to a client reading for ~3 s, and a client leaving mid-download makes the
  server close the file (open descriptors of the JVM, Linux only). Removing the stream close or the timeout re-arm
  from `EndpointHandler` fails the two download tests.
- Regression run of the `external_api | management | task | export | driver | grpc` groups: 6,019 tests, 0 failures;
  3 errors only from the Testcontainers tests (S3, JFR): the sandbox reaches a Docker daemon over TCP, where Ryuk
  cannot start and the container wait strategies time out, although the same image answers when started by hand.
- Schema diffs against the public demo (2026-11-27): GraphQL `/gql/system` - 19 changes, all additions, no breaking
  change (`graphql-inspector` 5); OpenAPI `/rest/system` - 14 new endpoints, backward compatible (`openapi-diff`).
  Both ran in Docker, but not through `tools/diff-*-schemas.sh`: the `kamilkisiela/graphql-inspector:latest` image
  fails to load its own code loader, and a bind mount of the sandbox's paths is empty inside a container run by the
  host daemon, so the schemas were copied in with `docker cp`. The catalog APIs were not diffed (the branch does not
  change them). The documentation runners were not run: the branch adds only `plain` blocks, which they skip.
- `tools/evita-backup.sh` was run against a local server over both APIs: backup into the same folder twice (snapshot
  and full), listing of backups without `--snapshot`, restore with `fail`, `skip` (activates an inactive catalog),
  `replace`, a multi-chunk upload (`--chunk-size 100`) and refusal of an archive not matching the manifest.

Not covered by automated tests (known gaps):

- the gRPC `RestoreCatalogFromServerFile` and the mapping of the new `offset` field in `EvitaManagementService` -
  the Java client never sends `offset`; the shared offset logic is covered by `RestoreUploadServiceTest`,
- expiry of an abandoned upload through the APIs - the purge runs on a one-minute timer and its clock is
  package-private to `Scheduler`; covered at the engine level by `SchedulerTest`,
- a backup failing on the export limit through the APIs - covered by `BackupTaskSizeLimitTest`; the API path of a
  `FAILED` task (public message, no stack trace) is covered by the cancelled task above,
- a failed or expired engine operation polled through the APIs - no engine operation reachable from REST fails
  after it was accepted in a way a test can provoke (a rename onto a taken name, for one, is refused synchronously);
  covered by `EngineMutationProgressRegistryTest$PollingTest`.

## Measurements behind a2 (2026-11-23, image 2026.2.20, Armeria 1.40.0)

Kept because they cannot be repeated without the production dataset. A gRPC-web client (as evitaLab) and a Java probe
called `RestoreCatalogFromServerFile` for the 1.74 GB backup with the server request timeout lowered to 200 ms:

| `grpc-timeout` from the client | result |
|---|---|
| none | OK in 2.1–2.3 s |
| `10000000u` (10 s) | OK in 3.9 s |
| `100m` | client `CANCELLED` after 116 ms, **the restore task still ran and the catalog was created** |

Unary gRPC returns `HttpResponse.of(CompletableFuture)`; Armeria schedules the server request timeout only when the
response is subscribed, which for a deferred response happens after the future completes - so
`api.requestTimeoutInMillis` does not bound a unary gRPC call while it is processed. On Armeria 1.43 `FramedGrpcService`
clears the request timeout of a framed call without a `grpc-timeout` header, so the client alone decides the timeout.
The statement in `2026-08-24-grpc-streaming-backpressure-readiness-gate` that "absent it the server's own
`api.requestTimeoutInMillis` stays in force" does not hold for unary calls on 1.40 nor for streams on 1.43 (until the
gate re-arms them). The gRPC timeout policy was deliberately not changed here. REST and GraphQL, in contrast, do apply
the request timeout (`EndpointHandler#serve` streams its response so the timeout starts immediately), which is why the
synchronous copy had to go.

## Related work

- `2026-11-18-engine-mutation-progress-by-id` - the engine operations and their `progressId`; this record adds the
  poll endpoint its follow-ups asked for and the second (task) vocabulary next to it.
- `2026-11-05-backup-stops-at-the-export-limit` - a backup over the export limit ends as `FAILED` with a public message;
  the APIs expose that message and the script does not retry it.
- `2026-08-24-grpc-streaming-backpressure-readiness-gate` - source of the re-arming technique now shared as
  `RequestTimeoutUtil`; its claim about the server timeout is corrected by the measurements above.

## Timeline

- **2026-11-23** - measurements of the synchronous copy and the gRPC timeout behaviour
- **2026-11-26** - implemented on branch `627-rest-graphql-support-for-backup-process`
