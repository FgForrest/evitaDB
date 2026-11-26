---
title: The REST and GraphQL system APIs back up and restore catalogs as server tasks with a generic task and file API, binary transfers over plain HTTP routes and a chunked upload shared with gRPC
date: 2026-11-26
updated: 2026-11-26 15:00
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
| Push for tasks is a **polling bridge** in the API core (`TaskStatusWatcher`, P2): one timer polls every watched task once a second and publishes changes | Engine untouched; a delay below 1 s is irrelevant for operations taking minutes |
| **B1 + B-i** - start operations are only asynchronous; the backup is started through a read-write session exactly as gRPC does | No change of `EvitaManagementContract`; a read-only catalog is refused synchronously (400) as in gRPC |
| **C1 + C2b** - REST `GET /files/{id}/content`; GraphQL `FileForFetch.downloadUrl` pointing to a plain route under `/gql/system`; one shared logic, a thin handler per API | GraphQL and REST can be enabled independently, so GraphQL must not depend on REST |
| Binary streaming lives in `EndpointHandler` (`StreamedFileEndpointResponse`): backpressure via `whenConsumed`, reads on the blocking executor, request timeout re-armed after every block to 300 s (`RequestTimeoutUtil`, moved from gRPC) | A slow but progressing download must never time out; only a stall does. The 300 s budget is not configurable for REST/GraphQL |
| **U1** - chunked upload with an optional `offset`, implemented once in `RestoreUploadService` (API core) and used by gRPC, REST and GraphQL | Each chunk fits `api.maxEntitySizeInBytes` and proxy limits; `offset` makes repeating a chunk idempotent |
| The scheduler's waiting task is the **only** state of an upload - no upload registry, no lock; a chunk arriving after the task left `WAITING_FOR_PRECONDITION` only reports its status | A repeated last chunk can never start the restore twice; finished tasks stay 5 min in the queue, which answers late repeats without a tombstone |
| **a2** - restore from a server file is one `SequentialTask`: `ExportFileFetchTask` (copy into a unique `restore-copy-<uuid>.zip`) then the restore steps; name, availability and file are checked synchronously | The request returns immediately for any size; copies of concurrent restores never collide; the copy is cancellable with the task |
| A request that created a task cancels it when its response is not delivered (`EndpointExecutionContext#addUndeliveredResponseCallback`, wired in `EndpointHandler#serve` and through the GraphQL context) | Either the client has the `taskId`, or the work does not go on - otherwise a client retrying after a timeout starts the operation twice |
| Engine operations get a poll endpoint: `GET /catalogs-async/progress/{progressId}` and `query engineMutationProgress`, backed by `Evita#getEngineMutationProgressStatus` | The backup script needs a reliable completion signal for activation and replace; reading does not extend retention |
| Paths: every asynchronous operation lives under `/catalogs-async/` (the ones creating a task answer `202`; an upload chunk answers `200` with the upload state, and only the last one creates work); restore and upload have their own literal paths without `{name}` (`/catalogs-async/restore`, `/catalogs-async/restore-upload`) | A `{name}` segment under `/catalogs-async/` always denotes an existing catalog (#995 convention); literals are routed before `{name}` (tested with a catalog named `restore`) |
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
  `onError`; a status read that throws ends the subscription with the error. One instance per `ExternalApiServer`, on
  its own lazily started daemon thread (the engine exposes no service executor to the API layer).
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
  name collision, unknown upload, rollback of a failed write, read-only engine), `TaskStatusWatcherTest` (10),
  `EndpointExecutionContextTest$UndeliveredResponseCallbacks`.
- APIs: `SystemRestManagementFunctionalTest` (12: backup → poll → download → delete, full backup, 404s, read-only
  catalog → 400 without a task, chunked upload → restore, 413, restore from file + activation polled by progress id,
  restore to version, filtered listings, literal routing, WebSocket, OpenAPI) and
  `SystemGraphQLManagementFunctionalTest` (6, including the plain download/upload routes and the subscription).
- Regression run of the `external_api | management | task | export | driver | grpc` groups: 6,010 tests, 0 failures;
  3 errors only from tests needing Docker (S3, JFR), which is unavailable in the sandbox.
- `tools/evita-backup.sh` was run against a local server over both APIs: backup into the same folder twice (snapshot
  and full), listing of backups without `--snapshot`, restore with `fail`, `skip` (activates an inactive catalog),
  `replace`, a multi-chunk upload (`--chunk-size 100`) and refusal of an archive not matching the manifest.

Not covered by automated tests (known gaps): a request timing out at 200 ms for each operation (only the callback
mechanism and the end-to-end happy paths are tested), a slow download outliving the request timeout and a client
disconnecting mid-download, the call of `restoreCatalog(name, fileId)` returning before the copy finishes, a gRPC test
of `RestoreCatalogFromServerFile` and of the new `offset` field, expiry of an abandoned upload, a backup failing on the
export limit through REST, routing with catalogs named `actions`, `progress` or `restore-upload`, a late WebSocket
subscriber, a failed or expired engine operation polled through the APIs, and a backup of a catalog in `WARMING_UP`.
The OpenAPI/GraphQL schema diffs (`tools/diff-*-schemas.sh`) and the documentation runners were not run - they need
the public demo server.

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
