---
title: Backup & restore
perex: Learn how to back up and restore your data in evitaDB using various methods, including current snapshots, point-in-time snapshots, and full file system copies.
date: '24.8.2025'
author: 'Ing. Jan Novotný'
---

evitaDB offers multiple ways to back up your data, and all of them are available through the gRPC/Java API, evitaLab, and the [REST and GraphQL system APIs](#backup-and-restore-through-the-rest-and-graphql-apis). There are three main ways to back up your data - the PIT (point-in-time) backup is available only when the *time-travel* option is enabled in the [configuration](configure.md#storage-configuration):

![Backup options in evitaLab](assets/backup-options.png "Backup options in evitaLab")

None of these backup options interferes with normal database operations; you can continue to read and write data while the backup is being created. Because of the append-only storage architecture, the backup process can run safely without blocking any operations. However, keep in mind that creating a backup may have some performance impact.

Whichever option you choose, the backup has to fit into the export storage, whose total size is limited by the `sizeLimitBytes` setting of the [file system](configure.md#file-system-export-configuration) or [S3](configure.md#s3-export-configuration) export configuration. The final size of a backup depends on how well the data compresses, so it is not known in advance. A backup that would exceed the limit stops as soon as it crosses it: it keeps nothing, and the task fails with an error that names the setting to raise. Raise the limit and restart the server before trying again. Keep in mind that the storage removes its oldest files whenever the total exceeds the limit, so a large backup can push out older exports. With the file system backend, this can happen while the backup is still being written, even if it is refused in the end.

<Note type="info">

If you need to know more about the storage architecture and internals that these backup options are based on, please refer to the [storage model documentation](../deep-dive/storage-model.md#backup-and-restore).

</Note>

## Current snapshot

The current snapshot contains a copy of the current data and, optionally, the contents of the transaction log (WAL), if you request that option when the backup is created. The contents of the transaction log are copied in full, and they may contain operations already reflected in the snapshot as well as operations that haven't been applied yet. When you restore data from such a backup, the snapshot is restored first, and then all unprocessed operations from the transaction log are applied in the order they were originally executed. This way, you can restore the database to the exact state it was in at the moment of backup creation. If you don't include the transaction log in the backup, the database is restored to the state it was in at the time of snapshot creation but might miss some unprocessed updates. The benefit of this approach is that a snapshot backup without WAL is the smallest possible backup you can create.

## Point-in-time snapshot

A point-in-time (PIT) snapshot is a special type of backup that can be created only when the *time-travel* option is enabled in the [configuration](configure.md#storage-configuration). This type of backup contains a copy of the database at a specific point in the past. When you create such a backup, you specify the exact timestamp you want to back up. The system then creates a snapshot of the database as it was at that moment. This is particularly useful when you need to restore the database to a specific historical state, such as after accidental data deletion or corruption.

There is a limited time window in the past for which you can create PIT snapshots. Two independent limits bound that window, and whichever one is reached first decides how far back you can go.

The first is the retention period of the transaction log, configured in the [transaction configuration](configure.md#transaction-configuration) via the parameters *walFileSizeBytes* and *walFileCountKept*. The database keeps all historical data for all committed transactions that are still present in the transaction log (WAL) files. When a WAL file is deleted, all files with historical data referenced from that WAL file are deleted as well.

The second is *timeTravelSizeLimitBytes* in the [storage configuration](configure.md#storage-configuration), which caps how much disk space the retained history may occupy on top of the active data set (1 GB by default). When the retained history exceeds it, the oldest historical data is given up until it fits again. The two limits count different things and there is no fixed relation between them: WAL rotation is driven by appended mutation bytes, while the size limit is driven by the data file copies that <a href="../deep-dive/storage-model.md#cleaning-up-the-clutter">compaction</a> leaves behind. A catalog that compacts frequently can therefore exhaust its size budget long before its WAL files rotate.

If you try to create a PIT snapshot for a timestamp older than the oldest retained historical data, the operation will fail. By tuning these configuration parameters, you can control how far back in time you can create PIT snapshots. The period is highly dependent on database activity - the more updates you perform, the more historical data is generated, and the faster both the WAL files are rotated and the size budget is consumed.

<Note type="info">

You can include transaction log (WAL) files in the PIT snapshot backup as well, but this is intended only for debugging use cases. When you restore from a PIT snapshot that includes WAL files, the database is restored to the specified point in time, and then all operations from the included WAL files that were executed after that point are applied. You will end up with the current state of the database, just like with a current snapshot backup that includes WAL files.

</Note>

## Full file system copy

The full file system copy is the simplest way to back up the database. It copies and compresses the entire catalog storage directory, with files processed in the correct order. It might be quite large, but it contains all data, including historical data. When you restore from such a backup, the database is restored to the exact state it was in at the moment of backup creation. You can still perform PIT backups from a database restored this way, as all historical data is still present.

## Restoring a catalog to a past version

A catalog that is in service can be put back to the state it had at an earlier version in a single operation - the one behind the *Restore to this version* action in evitaLab. You name the catalog, the version (or the moment) you want it returned to, and optionally the catalog the result should be served under; everything else is done for you:

1. a point-in-time snapshot of the requested version is created,
2. the snapshot is restored into a temporary catalog,
3. the temporary catalog is loaded and its indexes are built,
4. the temporary catalog takes the place of the target catalog.

Only the last step is visible to your clients, and it is a pointer swap that takes the same negligible time whatever the size of the catalog. Everything before it happens beside the running catalog, which keeps answering queries and accepting writes throughout. Sessions open across the swap are closed and have to be reopened; a query already in flight always finishes.

The whole operation is tracked as a single background task, so a user interface can show its progress and report when the catalog is ready.

<Note type="warning">

**This operation destroys data, and none of it can be recovered afterwards.**

- The catalog being replaced is **removed together with its entire history**. Create a [full file system copy](#full-file-system-copy) first if you may want that state back.
- The restored catalog carries **no transaction log**. Its history begins at the moment it is restored, so it cannot itself be taken back to a version older than that. The log is excluded on purpose: a restore that included it would replay the log forward and end up at the state you are trying to leave.
- Writes committed to the replaced catalog after the selected version are discarded with it. This includes writes committed while the operation is running, as the catalog keeps accepting them until the swap.

</Note>

How far back you may go is bounded by the retained history, exactly as it is for a [point-in-time snapshot](#point-in-time-snapshot): asking for a version that is no longer retained fails immediately, before any work is done. Asking for no version at all copies the catalog as it currently stands, which needs no retained history and is a way of taking a defensive copy of a catalog under another name.

Naming a target catalog other than the source leaves the source untouched and puts the restored state under that name instead - replacing the catalog that holds it, or creating it when the name is free. Which catalog is to be replaced is decided when the operation starts, and the operation keeps to that decision: if the target is dropped, replaced by another catalog, or - where it was free - taken by one while the restore is running, the restore fails instead of publishing over a catalog it was not aimed at.

If the operation fails or is cancelled before the final swap, the catalog it was going to replace is left exactly as it was, and an intermediate snapshot that was completed stays among the files available for download so the restore can be repeated by hand. Cancellation is noticed only at the boundaries between the steps, so a cancellation that arrives once the swap has begun does not stop it - the swap commits and the catalog is replaced regardless. An operation that reaches the swap gives the snapshot up; a snapshot that cannot be removed is reported in the log rather than failing the operation, so it may occasionally outlive a successful run.

A failure *inside* the swap itself is the one case the swap cannot take back. Past a certain point the restored catalog's storage has already been relabelled, while the engine has not yet recorded the exchange, and there is no way back to either end state. The catalog you were replacing keeps the contents it already had, and the restored copy is discarded rather than published - it is reported as corrupted under the temporary name and then removed. Restarting the server does not bring it back, because the restored data is recovered by name and that name never changed hands. The snapshot is kept in this case, so the restore can be repeated from it.

The temporary catalog is named after the catalog being restored, followed by `_restore_` and eight hexadecimal characters — `myCatalog_restore_3f7a1c02`, say. It is created and removed by the operation itself, with one exception: **if the server is stopped or crashes while a restore is in progress, the temporary catalog survives the restart** and appears in the catalog listing like any other. It is safe to delete. A crash can leave one other artefact beside it — a copy of the snapshot in the work directory, named after the snapshot's file id — which is equally safe to delete; a clean stop, a cancellation and an ordinary failure all clear that one for you. The size of the snapshot is worth considering before you start, because the snapshot is written into the export storage, and that storage is [size-limited](configure.md#file-system-export-configuration). A snapshot that does not fit stops the restore before anything is unpacked, with an error naming the setting to raise, and the catalog it was going to replace keeps serving untouched.

## Backup and restore through the REST and GraphQL APIs

The system APIs of REST (`/rest/system`) and GraphQL (`/gql/system`) expose the same operations as the gRPC API, so
backups can be scripted with nothing more than `curl`. Every backup and restore runs on the server as a background
*task*: the request only validates the input, creates the task and returns its status right away. You then follow the
task until it ends - by polling it, or by subscribing to its changes.

<Note type="warning">

The system API hands out complete copies of your data and accepts data that replace whole catalogs. Protect access to
it the same way you protect the gRPC API - by network rules or mTLS. There is no separate switch for the download of
backups.

</Note>

### Operations

| Operation | REST | GraphQL |
|---|---|---|
| backup (snapshot, optionally PIT or with WAL) | `POST /catalogs-async/{name}/actions/backup` with `{pastMoment?, catalogVersion?, includingWal?}` | `mutation backupCatalog(catalogName, pastMoment, catalogVersion, includingWal)` |
| full backup | `POST /catalogs-async/{name}/actions/full-backup` | `mutation fullBackupCatalog(catalogName)` |
| restore from a file stored on the server | `POST /catalogs-async/restore` with `{fileId, catalogName}` | `mutation restoreCatalogFromFile(catalogName, fileId)` |
| restore from a file of the client | `POST /catalogs-async/restore-upload` (chunks, see below) | the same plain HTTP route under `/gql/system` |
| restore to a past version | `POST /catalogs-async/{name}/actions/restore-to-version` with `{pastMoment?, catalogVersion?, targetCatalogName?}` | `mutation restoreCatalogToVersion(catalogName, pastMoment, catalogVersion, targetCatalogName)` |
| task status | `GET /tasks/{taskId}`, `GET /tasks?taskType=..&state=..&pageNumber=..&pageSize=..` | `query task(taskId)`, `query tasks(taskTypes, states, pageNumber, pageSize)` |
| task status changes | WebSocket `GET /tasks/progress` with the payload `{"taskId": "..."}` | `subscription onTaskStatusChange(taskId)` |
| cancel a task | `DELETE /tasks/{taskId}` | `mutation cancelTask(taskId)` |
| files of the export storage | `GET /files?origin=..`, `GET /files/{fileId}` | `query files(origins, ..)`, `query file(fileId)` |
| download a file | `GET /files/{fileId}/content` | `GET` of the `downloadUrl` of `FileForFetch` (a plain HTTP route under `/gql/system`) |
| delete a file | `DELETE /files/{fileId}` | `mutation deleteFile(fileId)` |

REST answers the operations that create a task with `202 Accepted`, the status of the task in the body, and a
`Location` header pointing to `/tasks/{taskId}`. A missing catalog or file is answered with `404`; GraphQL returns an
error or `null`. All of them live under `/catalogs-async/` because they are asynchronous, but they are observed by
their `taskId` - not by the `progressId` that the [engine operations](../use/api/control-engine.md) return.

A finished backup task carries the archive in `resultFile` (`fileId`, `totalSizeInBytes`, ...). Download it promptly,
because the export storage removes old files once it exceeds its size limit or retention period, and delete it from the
server afterwards:

```plain
# start a backup - 202 Accepted with the task status
curl -X POST -H 'Content-Type: application/json' -d '{"includingWal": false}' \
  https://localhost:5555/rest/system/catalogs-async/evita/actions/backup
# poll until simplifiedState is FINISHED or FAILED (FAILED carries publicExceptionMessage)
curl https://localhost:5555/rest/system/tasks/{taskId}
# download the archive named in resultFile.fileId
curl -o evita.zip https://localhost:5555/rest/system/files/{fileId}/content
```

The download is a plain binary stream with `Content-Length` and `Content-Disposition`; a transfer cut short is
recognized by the received length not reaching `Content-Length`. A slow but progressing download never times out - the
request timeout is renewed after every block, and only a transfer that makes no progress for 5 minutes is abandoned.

### Following a task

The status of a task (`taskType`, `simplifiedState`, `progress`, `resultFile` or `resultText`, `publicExceptionMessage`,
...) never contains the stack trace of a failure, only its public message. `FINISHED` and `FAILED` are terminal states;
a cancelled task ends as `FAILED`. A finished task is kept by the server for 5 minutes - if you look later, find the
archive among the files (`GET /files?origin=BackupTask`) instead.

The subscription (or the WebSocket) delivers the current status first, then every change - checked once per second -
and ends after the terminal status. A failure is a normal message with `publicExceptionMessage`, not an error; an
unknown or expired task ends the stream with an error.

When the response of a request that created a task cannot be delivered - the request timed out or the connection
dropped - the task is cancelled, so a client that saw the request fail never leaves an operation running that it
knows nothing about. The response can still be lost after it was sent; such a task can be found in the task list.

### Errors worth knowing

- A backup that exceeds the size limit of the export storage ends as `FAILED` with a message naming the setting to
  raise. Repeating it does not help until the limit is raised.
- A read-only catalog cannot be backed up - the request is refused with `400` (an error in GraphQL), exactly as in
  gRPC, and no task is created.
- A restore needs a name that no catalog uses; a taken or malformed name is refused right away. The restored catalog is
  `INACTIVE` and has to be activated (`PATCH /catalogs-async/{name}` with `{"state": "ALIVE"}`, or
  `activateCatalogWithProgress`).
- Restoring from a file stored on the server copies the archive out of the export storage as the first phase of the
  restore task, so the request returns immediately even for a large archive.

### Uploading a backup from the client

Request bodies are limited by `api.maxEntitySizeInBytes` (2 MB by default; a larger request is refused with `413`), so a
backup archive is uploaded in chunks - e.g. of 1 MB, sent one after another:

```plain
POST /rest/system/catalogs-async/restore-upload?catalogName=evita&totalSizeInBytes=5242880&offset=0
Content-Type: application/octet-stream

<first chunk>
```

The response carries the `fileId` of the upload, the number of bytes received so far (`read`) and the status of the
restore `task`. Every following chunk carries the same `catalogName` and `totalSizeInBytes`, the `fileId`, and the
`offset` it starts at. The restore starts on its own once the received bytes reach `totalSizeInBytes`.

The `offset` makes repeating a chunk safe: a chunk the server has already received is acknowledged without being
written again, and a chunk that does not continue the received bytes is refused with `400` stating how many bytes the
server has. A repeated first chunk (without `fileId`) starts a new upload; an upload that receives no chunk for 10
minutes is discarded together with its data.

### Backup script

The repository contains [`tools/evita-backup.sh`](https://github.com/FgForrest/evitaDB/blob/dev/tools/evita-backup.sh),
which backs up all catalogs of a server into a local folder and restores them, using either API. It needs only `bash`,
`curl`, `jq`, `dd` and `sha256sum` (or `shasum`):

```plain
tools/evita-backup.sh backup|restore --api rest|graphql --url https://localhost:5555 --dir ./backups
  [--catalog <name>]... [--full] [--include-wal]
  [--snapshot <timestamp>] [--on-conflict fail|skip|replace]
  [--cacert <file> | --insecure] [--cert <file> --key <file>]
  [--poll-interval <seconds>] [--timeout <seconds>] [--chunk-size <bytes>]
```

- `backup` writes each run into a new folder `<dir>/<timestamp>/` with one `<catalog>.zip` per catalog and
  a `manifest.json` recording the outcome, size and SHA-256 of each archive. Inactive, unusable and read-only catalogs
  are skipped. An archive is downloaded as `<catalog>.zip.part` and renamed only after its size is verified, and it is
  deleted from the server afterwards. A failed backup is retried twice, except when it exceeded the size limit.
- `restore` restores the archives of `<dir>`, or of the backup chosen by `--snapshot`. Without `--snapshot` it lists
  the available backups and exits - it never picks one on its own unless it runs in a terminal and you choose. Only the
  archives the manifest marks as successful are restored, after their size and SHA-256 are verified. A catalog that
  already exists is left alone with `--on-conflict fail` (the default), only activated when inactive with `skip`, and
  replaced with `replace`: the archive is restored under a temporary name, activated, and then swapped in place of the
  existing catalog, which stays untouched if anything fails. Restored catalogs are activated - a catalog that was
  backed up while warming up is switched to `ALIVE` as well. Note that `skip` does not verify that the existing
  catalog comes from this backup; use `replace` when that matters.

The script exits with a non-zero code when any catalog failed.

