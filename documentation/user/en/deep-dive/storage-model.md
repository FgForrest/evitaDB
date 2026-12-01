---
title: Storage Model
perex: |
  If you're interested in the internal data storage model of the system, then this article is meant for you. From a user perspective, knowledge of this model isn't necessary, but it can help you understand certain aspects of the system and its behavior. Unlike many other systems, evitaDB uses its own data storage model built on the key-value store principle with variable value length. At the same time, data storage is strictly append-only, meaning once written, the data never changes.
date: '5.4.2024'
author: 'Ing. Jan Novotný'
---

## Basic File Types and Their Relationships

evitaDB stores data in files on disk in a data directory specified in the configuration. The top level of this directory contains subdirectories for individual catalogs. Each catalog directory holds all the files required for working with that catalog (no external information outside of its directory is needed). The directory always contains:

1. **[Bootstrap file](#bootstrap-file)** – a file corresponding to the catalog name with the `.boot` extension containing critical pointers to the other files
2. **[Write-ahead log (WAL)](#write-ahead-log-wal)** – a file corresponding to the catalog name with the suffix `{catalogName}_{index}.wal`, where `index` is an ascending number starting from zero; the file contains a sequence of catalog changes over time
3. **[Catalog data file](#data-files)** – a file corresponding to the catalog name with the suffix `{catalogName}_{index}.catalog`, where `index` is an ascending number starting from zero; the file contains data tied to the catalog, such as the catalog schema and global indexes
4. **[Entity collection data files](#data-files)** – files corresponding to an entity name with the suffix `{entityTypeName}_{index}.colection`, where `index` is an ascending number starting from zero; these files contain all data associated with the given entity collection—its schema, indexes, and entity data

The files contain mutual references in the form of pointers to key positions within the file. The bootstrap file includes a pointer to the WAL file as well as to the location of the [offset index](#offset-index) in the catalog file. The catalog data file contains a catalog header, which then includes pointers to key positions in the individual entity collection data files. The pointer mechanism is depicted in the diagram below:

```mermaid
flowchart TD
A["Bootstrap File\n(catalog.boot)"] -->|"Pointer to WAL"| B["WAL file\n(catalog_{index}.wal)"]
A -->|"Pointer to offset index\nin the catalog"| C["Catalog data file\n(catalog_{index}.catalog)"]

    subgraph S["Entity collection data files"]
        D1["Entity collection data file\n(entity1_{index}.colection)"]
        D2["Entity collection data file\n(entity2_{index}.colection)"]
        Dn["Entity collection data file\n(entityN_{index}.colection)"]
    end

    C -->|"Catalog header\n(contains pointer to offset index)"| D1
    C -->|"Catalog header\n(contains pointer to offset index)"| D2
    C -->|"Catalog header\n(contains pointer to offset index)"| Dn
```

The content of each file type is described in more detail in the following sections.

### Record Structure in the Storage

All records in the bootstrap file, WAL, and all data files are stored in a binary format based on the [Kryo](https://github.com/EsotericSoftware/kryo) library and have the following structure:

| Information             | Data type | Length in bytes |
|-------------------------|-----------|-----------------|
| Record length in Bytes  | int32     | 4B              |
| Control Byte            | byte      | 1B              |
| Generation Id           | int64     | 8B              |
| Payload                 | byte[]    | *               |
| Checksum – CRC32C       | int64     | 8B              |

Below is an explanation of the individual items:

<dl>
    <dt>Record length in Bytes</dt>
    <dd>The length of the record in bytes. This is compared against the value of *Record pointer: length* and must match; otherwise, data integrity has been compromised.</dd>
    <dt>Control Byte</dt>
    <dd>A single byte whose individual bits are flags with key information about the nature of the record. Bits are numbered from the least significant one, starting at zero; bit no. 0 is not used:<br/><Table><Thead><Tr><Th>Bit no.</Th><Th>Mask</Th><Th>Meaning</Th></Tr></Thead><Tbody><Tr><Td>1</Td><Td>`0x02`</Td><Td>the record closes a generation – in data files, it ends the block of records written under one generation id, and the generation id may change only after such a record</Td></Tr><Tr><Td>2</Td><Td>`0x04`</Td><Td>a continuous record, with the payload continuing in the immediately following record</Td></Tr><Tr><Td>3</Td><Td>`0x08`</Td><Td>a computed checksum is available for the record</Td></Tr><Tr><Td>4</Td><Td>`0x10`</Td><Td>the record is compressed</Td></Tr></Tbody></Table></dd>
    <dt>Generation Id</dt>
    <dd>A generation number assigned to each record. This number is not actively used but can be utilized for possible data reconstruction. It typically matches the version of the <a href="#offset-index">offset index</a> that points to this record.</dd>
    <dt>Payload</dt>
    <dd>The actual record data. This section can have variable length and contains the specific information corresponding to the record type. The size of the output buffer (see <a href="/documentation/operate/configure?lang=evitaql#storage-configuration" target="_blank">outputBufferSize</a>) limits the payload of a single record (one frame) and any single string or binary value in it. A larger payload continues in the immediately following records (control bit no. 2), so the size of the stored data as a whole is not limited by the buffer.</dd>
    <dt>Checksum - CRC32C</dt>
    <dd>A checksum used to verify the integrity of data within the record. It is used to detect errors when reading data in the payload section. It covers the payload as stored on disk (compressed, if the record is compressed) and the control byte, but not the record length or the generation id. The CRC32C value itself has 32 bits and is stored in an 8-byte field. When checksums are disabled, the field holds `0xFFFFFFFFFFFFFFFF` and control bit no. 3 is not set.</dd>
</dl>

#### Reason for the Maximum Record Size Restriction

The maximum record size is limited by the fact that data is written to disk in a strictly append-only manner. The first piece of information in the record is its size, which is not known until the record is fully created. Practically, this means the record is formed in a memory buffer, the final size is then written to the first position of the record, and only afterward is the record written to disk.

#### Splitting the Payload into Multiple Records

There are numerous scenarios in which the amount of data in the payload exceeds the maximum allowed payload size. During storage, we can often split the payload across multiple records at serialization time, placing them consecutively. Each of these records is compressed individually and has its own checksum. The linkage between records is maintained by setting control bit no. 2. However, it’s crucial for the deserialization mechanism to detect the need to load the next record.

#### Costs of Checksums and Compression

An optimized variant of CRC32 (specifically <a href="https://www.ietf.org/rfc/rfc3720.txt" target="_blank">CRC32C</a>) included in the JDK is used for checksum calculations. The overhead of computing and verifying checksums is minimal, so we recommend keeping them always enabled (which is the default configuration). Still, it can be disabled via the `computeCRC32C` setting in the <a href="/documentation/operate/configure?lang=evitaql#storage-configuration" target="_blank">storage configuration</a>. If disabled, existing checksums in records are ignored on read, and new checksums will not be computed on write.

Enabling compression increases the memory requirements for the output buffer, because it must be allocated twice—once for writing the uncompressed data, and again for the compressed version. If the data is poorly compressible, you might find that the compressed data is the same size or even larger than the original. In such cases, the original uncompressed data is stored, though the overhead of attempting compression remains. During reading, this is determined by checking control bit no. 4—making it clear in advance whether the record needs to be decompressed before deserialization. Apart from the CPU cost of decompression, no additional overhead is incurred during reading. In short, most of the expense related to compression arises during data writes. Data compression can be enabled via the `compress` setting in the <a href="/documentation/operate/configure?lang=evitaql#storage-configuration" target="_blank">storage configuration</a>. By default, compression is turned off. If you try to read compressed data while compression is disabled, a read error will occur.

### Bootstrap File

The bootstrap file is the first file created during catalog initialization. It is the only file with a fixed record size, where its records (lines) are stored consecutively. These records are strictly uncompressed (otherwise it would be impossible to maintain a fixed size), are written using the <a href="#record-structure-in-the-storage">unified format</a>, include a checksum, and are stored in the order they were created. The data portion of each record contains the following:

| Information                     | Data type | Length in bytes |
|--------------------------------|-----------|-----------------|
| Storage protocol version       | int32     | 4B              |
| Catalog version                | int64     | 8B              |
| Catalog file index             | int32     | 4B              |
| Timestamp                      | int64     | 8B              |
| Record pointer: start position | int64     | 8B              |
| Record pointer: length         | int32     | 4B              |

Below is an explanation of the individual items:

<dl>
    <dt>Storage protocol version</dt>
    <dd>The version of the data format in which the catalog data is stored. This version changes only if there have been significant modifications in naming or structure of data files, or changes to the general structure of the records in the storage. This information allows us to detect when a running evitaDB instance expects data in a newer format than what is actually on disk. If such a situation arises, evitaDB contains a conversion mechanism to migrate data from the old format to the current one.<br/>Currently, the data format version is `7`.</dd>
    <dt>Catalog version</dt>
    <dd>The catalog version is incremented upon completion of each committed transaction that pushes the catalog to the next version. There isn’t necessarily one bootstrap record per transaction. If the system manages to process multiple transactions within a time frame, the jumps between consecutive catalog versions in the bootstrap file can be greater than 1.<br/>If the catalog is in *warm-up* mode, each of the bootstrap records may have a catalog version set to `0`.</dd>
    <dt>Catalog file index</dt>
    <dd>Contains the index of the catalog data file. Using this information, you can construct the file name corresponding to the catalog’s data file in the format *catalogName_&lbrace;index&rbrace;.catalog*. Multiple data files for the same catalog can coexist in the directory with different indexes, indicating the availability of the <a href="#time-travel">time travel</a> feature.</dd>
    <dt>Timestamp</dt>
    <dd>A timestamp set to the time the bootstrap record was created, measured in milliseconds from `1970-01-01 00:00:00 UTC`. This is used to locate the correct bootstrap record when performing <a href="#time-travel">time travel</a>.</dd>
    <dt>Offset index pointer: start position</dt>
    <dd>A pointer to the first byte of the initiating record of the <a href="#offset-index">offset index</a> in the catalog’s data file.</dd>
    <dt>Offset index pointer: length</dt>
    <dd>The length, in bytes, of the initiating record of the offset index in the catalog’s data file. This is crucial for properly reading the offset index from the catalog’s data file.</dd>
</dl>

### Data Files

All data files have records of variable length and lack any internal organization. Data is written sequentially as individual <a href="#data-records">data records</a> in the <a href="#record-structure-in-the-storage">defined structure</a>. To later access these records, a so-called <a href="#offset-index">offset index</a> is maintained, containing information about the position of each record in the data file. This index is written incrementally at predetermined times, appended after the data records themselves. A pointer to the initiating (last) offset index record must be stored in some external location—for the entity collection data files, that location is the catalog header; for the catalog data file (including the mentioned header), it’s the bootstrap file.

#### Offset Index

<SourceClass>evita_store/evita_store_key_value/src/main/java/io/evitadb/store/offsetIndex/OffsetIndex.java</SourceClass> is a simple data structure in the <a href="#record-structure-in-the-storage">standardized format</a> whose payload is a straightforward collection of:

| Information                     | Data type | Length in bytes |
|--------------------------------|-----------|-----------------|
| Primary key                    | int64     | 8B              |
| Record type                    | byte      | 1B              |
| Record pointer: start position | int64     | 8B              |
| Record pointer: length         | int32     | 4B              |

Always preceded by this header:

| Information                     | Data type | Length in bytes |
|--------------------------------|-----------|-----------------|
| Effective length               | int32     | 4B              |
| Record pointer: start position | int64     | 8B              |
| Record pointer: length         | int32     | 4B              |

The *Effective length* value is key for determining how many records are in the payload, because when the record is compressed, the on-disk size of the record cannot be used for that calculation. This size is divided by the size of a single record in the collection to derive the number of records to load from the payload. The *Record pointer* indicates the position of the previous offset index fragment recorded in the data file. All offset index fragments are always located in the same file.

Specific offset index entries have the following meaning:

<dl>
    <dt>Primary key</dt>
    <dd>The primary key of the record. evitaDB typically represents primary keys as `int32`, but for some keys, two such identifiers are needed. In these cases, two `int32` values are merged into a single `int64`.</dd>
    <dt>Record type</dt>
    <dd>The record type. It is used internally to distinguish the type of the record—specifically, it stores the type of <SourceClass>evita_store/evita_store_common/src/main/java/io/evitadb/store/model/StoragePart.java</SourceClass>. Because the numeric mapping uses only positive numbers starting from 1, the negative of these types marks “removed value.” The principle of loading and handling removed items is explained later.</dd>
    <dt>Record pointer: start position</dt>
    <dd>A pointer to the first byte of the previous offset index fragment in the current data file.</dd>
    <dt>Record pointer: length</dt>
    <dd>The length of the previous offset index fragment.</dd>
</dl>

Reading all the available record information in the data file goes as follows:

1. Load the initiating fragment of the offset index (typically the most recent one in the file).
2. Read all pointer information for the records in this fragment:
    - if the record type is negative, it indicates a removed record—this is noted in a hash table of removed records.
3. Load the previous offset index fragment using its pointer and process it similarly:
    - if a fragment entry references a record that appears in the removed records hash table, that record’s information is ignored during loading.
4. Repeat this until you reach the very first offset index fragment, which no longer holds a pointer to a previous fragment.

Offset index fragments are usually written at the end of transaction processing (or a set of consecutive transactions, if handled within a dedicated time window). Only new/modified/removed records from that transaction set are stored in the fragment.

#### Data Records

Data records contain the actual data payload for each record type and are used to store schemas, entities, and all other infrastructural data structures such as search indexes, and so on. The record itself does not indicate whether it is valid or not—this information is available only at the offset index level.

### Write-Ahead Log (WAL)

The write-ahead log is a separate data structure to which all transactional changes are written in the form of serialized "mutations" when a transaction commit is accepted. Individual mutations are written using the <a href="#record-structure-in-the-storage">standard structure</a>, one after the other, in the order they were performed in the transaction. Transactions are separated by a header that contains the overall transaction length in bytes (`int32`). Also, at the start of each transaction, a <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/transaction/TransactionMutation.java</SourceClass> record is written, containing basic information about the transaction itself for easier orientation. After this, the list of individual mutations follows. The transaction length header allows fast navigation between transactions in the WAL file without deserializing each mutation.

Each transaction in the WAL is followed by a cumulative CRC32C checksum (8 bytes as `int64`). This checksum is calculated over all bytes written to the WAL file from the beginning up to (but not including) the checksum itself. This includes the transaction length headers, TransactionMutation records, and all mutation payloads. If a checksum mismatch is detected during WAL reading, the database will truncate the WAL at the point of corruption and recover using only the valid preceding transactions.

<Note type="info">

<NoteTitle toggles="true">

##### What the cumulative checksum does and does not detect

</NoteTitle>

The name *cumulative* makes it sound as though each checksum vouches for the whole file up to that point. In practice each one vouches for its own transaction. The distinction matters if you are reasoning about what the WAL protects you from, so it is worth a paragraph.

The checksum after a transaction is calculated from every byte before it, and those bytes include the checksums of the earlier transactions. That last part is the catch. CRC checksums have a well-known property: if you feed some data into the calculation and then feed in that data's own checksum, you always land on the same fixed number, whatever the data was. It is the trick network protocols use to check a packet in a single pass. Here it means the calculation effectively starts fresh at every checksum, so each one ends up describing only the transaction it follows.

That still leaves your data covered, just by two mechanisms rather than one:

- **A half-written or damaged transaction is caught by the checksum.** This is the failure that actually happens — the server loses power in the middle of a commit, or a disk hands back bad bytes. The damaged transaction fails its check and everything written before it stays valid. It is also why turning `computeCRC32C` off makes writes slower: without the checksum to spot the damage, evitaDB has to prevent it instead, by flushing every write to the device in order (see the <a href="/documentation/operate/configure?lang=evitaql#storage-configuration" target="_blank">storage configuration</a>).
- **Transactions that are shuffled, repeated or missing are caught by the catalog version.** Every transaction is stamped with the catalog version it produces, and those numbers increase by exactly one. When evitaDB replays the log it insists on seeing them in that order with none skipped, so a log whose transactions have been reordered, duplicated, or copied in from elsewhere is rejected before any of it is applied.

Neither mechanism is intended to protect against someone deliberately editing the WAL, and a cleverer checksum would not change that — anyone who can alter the data can recalculate the checksums to match. Checksums catch accidents, not sabotage.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### What happens when a bit flips on disk

</NoteTitle>

Storage hardware occasionally returns something other than what was written to it — a bit flipped by a failing cell, a controller firmware bug, a cable glitch. No database can stop that from happening. What evitaDB guarantees is that it will not *silently replay* the result: corrupted transactions are recognised as corrupted rather than applied as if they were genuine changes to your data.

A flipped bit anywhere inside a transaction changes the bytes the checksum was calculated from, so the value on disk no longer matches what gets recalculated on the way in. That holds wherever the flip lands — in a mutation payload, in the record headers, in the transaction length prefix, or even inside the stored checksum itself. Any of them produce a mismatch.

CRC32C is chosen for this because its detection guarantees are precise rather than probabilistic in the cases that matter most:

- a single flipped bit is **always** detected;
- a run of consecutive damaged bits up to 32 bits long — the typical shape of a hardware read error — is **always** detected;
- for wider or more scattered damage, the chance of corruption slipping through is about one in four billion.

A transaction also passes a second, independent check. Every record inside it carries its own CRC32C as part of the <a href="#record-structure-in-the-storage">standard record structure</a>, verified when the record is deserialized during replay. Damage therefore has to defeat two separate checksums to reach your data.

When a mismatch is found, evitaDB trims the WAL back to the last transaction that verified and keeps the original file as `_damaged_wal.bck`, so the untrimmed bytes remain available for inspection. Note that this drops the damaged transaction *and everything recorded after it* — the log is a sequence, and there is no way to safely apply later changes across a gap. Everything before the damaged transaction is kept and replayed as normal.

One consequence worth planning around: **all of this depends on `computeCRC32C` being enabled** (it is by default). Switch it off and both layers of checking become no-ops that always answer "matches", so damaged data would be replayed as though it were real. The write-ordering mode that replaces it protects against a crash leaving a half-written transaction; it does nothing about a disk that hands back the wrong bytes. Leave checksums on unless you specifically want that write throughput and accept losing silent-corruption detection to get it.

</Note>

The write-ahead log has a maximum file size set by the <a href="https://evitadb.io/documentation/operate/configure#transaction-configuration" target="_blank">walFileSizeBytes</a> setting. Once this limit is reached, the file is closed and a new one is created with the next index number in its name. The maximum number of WAL files is determined by <a href="https://evitadb.io/documentation/operate/configure#transaction-configuration" target="_blank">walFileCountKept</a>. When this maximum is reached, the oldest file is removed. This mechanism ensures WAL files never grow excessively large and do not accumulate indefinitely on the disk.

Each WAL file starts and ends with a cumulative CRC32C checksum. The one at the start is a copy of the closing checksum of the previous WAL file (or zero for the very first file), so each file records which one it followed. As the note above explains, it is the catalog versions rather than this value that actually verify that order when the database starts.

At the end of each WAL file except the current one that is still being written to, there is a pair of `int64` values representing the first and last catalog versions recorded in that WAL file, followed by a third `int64` value containing the final cumulative CRC32C checksum, calculated over everything before it including those two versions. The version pair is what lets evitaDB go straight to the right file when it needs the transaction that moved the catalog to a particular version, instead of opening them all.

#### WAL Transaction Format

Overall, the WAL file structure is as follows:

| Information                | Data type | Length in bytes |
|----------------------------|-----------|-----------------|
| Initial Cumulative CRC32C  | int64     | 8B              |
| Transaction 1              | variable  | variable        |
| Transaction 2              | variable  | variable        |
| ...                        | ...       | ...             |
| Transaction N              | variable  | variable        |
| First Catalog Version      | int64     | 8B              |
| Last Catalog Version       | int64     | 8B              |
| Final Cumulative CRC32C    | int64     | 8B              |

Each transaction in the WAL file has the following structure:

| Information           | Data type | Length in bytes |
|-----------------------|-----------|-----------------|
| Transaction length    | int32     | 4B              |
| TransactionMutation   | record    | variable        |
| Mutation payloads     | record[]  | variable        |
| Cumulative CRC32C     | int64     | 8B              |

The cumulative CRC32C is computed as the bytes are written to the WAL file, and checked again when transactions are read back. A transaction that fails the check on startup does not stop the database. evitaDB trims the WAL back to the last transaction that verified, keeps the untrimmed file next to it as `_damaged_wal.bck` so nothing disappears silently, and logs a warning. Recovering as far as the data is sound is deliberate — the alternative would be a database that refuses to start because its last commit was interrupted. A `WriteAheadLogCorruptedException` (for catalog WAL) or `EngineMutationLogCorruptedException` (for engine WAL) is raised only for damage that cannot be handled this way, such as a WAL file that is missing altogether or too short to make sense of.

If the end of a WAL file contains a partially written record or transaction (i.e., its size does not match the size specified in the transaction header or in a transaction mutation), the WAL file is truncated to the last valid WAL entry upon database startup.

## Data Mechanics

Data writes in evitaDB are strictly append-only, meaning once written, data is never overwritten. This has both positive and negative implications.

On the positive side, you don’t need to handle file locking during concurrent reads and writes, nor do you need to manage free space information or optimize data layout for defragmentation. Records themselves can have variable length, which grants flexibility in the stored data (e.g., we can allow compression). The fact that older (overwritten) versions of logical records remain in the file also enables <a href="#time-travel">time travel</a> and point-in-time <a href="#backup-and-restore">backup and restore</a>.

On the negative side, there is the gradual accumulation of “outdated” data in the files. This data must be periodically cleaned up so it does not slow down the database startup (unused records still appear in the <a href="#offset-index">offset index</a>) and so it doesn’t occupy file cache space that could otherwise be used for relevant data. This cleanup is handled by <a href="#cleaning-up-the-clutter">cleaning up the clutter</a>, which involves copying the current records into a new file (still strictly append-only). Additionally, we need to maintain an <a href="#offset-index">offset index</a> containing positional information for every record, since variable record lengths make it impossible to simply compute record positions directly.

Deflate compression (part of the JDK) is used to compress data in the payload section. The output buffer still limits the uncompressed payload of each record in a chain, not the stored data as a whole—compression only occurs once the buffer is filled or when the payload has been completely written. If the compressed payload ends up the same size or larger, the uncompressed version is used instead.

### Cleaning Up the Clutter

Cleaning up the clutter is the process of preventing an excessive amount of “outdated” data from piling up in data files. Large amounts of stale data slow down database startup (because it has to be traversed and then ignored), and it also consumes space in the operating system’s file cache, reducing the likelihood that truly needed data is cached. Therefore, evitaDB includes an automatic *compaction* process that regularly cleans up this data whenever the configured <a href="/documentation/operate/configure#storage-configuration" target="_blank">thresholds</a> for `minimalActiveRecordShare` are exceeded and the file size surpasses `fileSizeCompactionThresholdBytes`.

This process takes place during transaction processing if it’s found that these conditions are met after the transaction completes. On the one hand, this prevents backlog and overgrowth of data in the file. On the other hand, it means the transaction’s completion may take longer than usual because it includes the compaction work.

Compaction itself is relatively fast. A new data file with an index one higher is created, and all current records that the in-memory <a href="#offset-index">offset index</a> for the current version references are copied into it. Finally, a single consecutive fragment representing the state of this offset index is appended. Then, the relevant pointers in the corresponding header (stored in another, parent data file—either the catalog data file or the bootstrap file) are updated to point to the new file. Because copying takes place at the block level, contents of the records need not be deserialized and reserialized, which speeds up the entire process. Checksums are also verified at this stage if checksums are enabled in the configuration.

The original data file is either removed, or—if <a href="#time-travel">time travel</a> is enabled—remains on disk even if it is no longer actively used.

### Time Travel

Because data is stored in an append-only manner, it is possible to access data that has been changed or even removed in the current version, as long as the original data file still exists. The entire principle of time travel is based on locating the corresponding record in the bootstrap file, reading the appropriate offset index in the relevant data file (whether actively used or left on disk after <a href="#cleaning-up-the-clutter">compaction</a>), finding the relevant entry in the offset index, and finally reading the data record from the data file.

This process is not heavily optimized for speed—rather, it simply takes advantage of the append-only nature of the data for historical record lookup (this feature alone does not make evitaDB a fully temporal database specialized in time-based queries). However, it does allow you to retroactively track the history of a record (or set of records), and also enables you to perform point-in-time backups of the database.

#### How far back you can travel

A bootstrap record can only be read when *all three* of these hold: the record is still present in the bootstrap file, the catalog data file it points at is still on disk, and every entity collection alive at that version still has its collection data file on disk. Call that tuple a **generation**—it, and not the individual bootstrap record, is what retention actually keeps or gives up, because consecutive records routinely share one generation.

Every file index a record pins only ever increases, so history has exactly one *horizon*: deleting the lowest-index file of any component kills a prefix of the records, and what remains reachable is always a suffix. Per-collection compaction happening at different moments therefore never leaves a ragged frontier—it only means that moving the horizon frees a different amount per component, sometimes nothing at all.

Two independent bounds move that horizon, and the higher one wins:

- **Write-ahead log retention** (`transaction.walFileSizeBytes` × `transaction.walFileCountKept`) bounds how far the mutation history reaches.
- **[`storage.timeTravelSizeLimitBytes`](../operate/configure.md#storage-configuration)** bounds how much disk the retained generations may occupy on top of the active data set. Without it, retention was bounded only by the write-ahead log—which bounds WAL bytes, not disk bytes, and let historical data files grow without limit.

Neither can pull data out from under a session that is still reading it: both are clamped by the oldest catalog version an open session or writer still references.

### Backup and Restore

Handling files also permits a naive backup method—simply copying the files in this order:

1. The bootstrap file
2. The catalog data files
3. The entity collection data files
4. The WAL files

Even while the database is running, copying the on-disk data this way captures the current state consistently. That’s because if the bootstrap file is copied first, it necessarily contains a correct pointer to fully written data at the respective location it references. The database writes the bootstrap record last—i.e., only after all data it references has been completely written. If additional data exists that nothing points to, the database won’t mind during the next startup. Moreover, if WAL files are copied last, you also capture the most recent changes. During restore, evitaDB attempts to replay them. Any partially written transaction at the end of a WAL file is automatically dropped, so even if a transaction was only half-written, it should not impede the database from starting up from these copied data files.

There are two ways to handle backups:

1. **Full backup** – a backup of all data files and WAL files, including historical ones.
2. **Active backup** – a backup of only the currently used data files and WAL files.

A full backup employs the naive approach described earlier, but it can be quite large if there is a significant amount of historical data. On the other hand, it can be performed while the database is running since it’s purely a file-copying operation.

An active backup more closely resembles <a href="#cleaning-up-the-clutter">cleaning up the clutter</a>. For each data file, a new file is first created that holds only the current set of records for the (latest) version of the <a href="#offset-index">offset index</a>. This is done first for the entity collection files, then for the catalog data file, and finally a new bootstrap file is created containing only a single historical record. The system continues running normally (transactions are still being processed) while the backup is taking place. Thanks to immutability, the backup will represent the data as it was at the moment the backup started, ignoring any subsequent changes. At the end of the backup process, however, the WAL files produced from the time the backup started until it finished are also included. Thus, upon restoration, those WAL entries are replayed, ensuring the active backup is fully current regardless of how long the backup process took.
