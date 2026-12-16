---
title: Change data capture
perex: |
    Change data capture (CDC) is a design pattern used to track and capture changes made to schema and data in a database. evitaDB supports CDC through all its APIs, allowing developers to monitor and respond to data changes very easily in near real-time in their preferred programming language. This document explains how to implement CDC using our API.
date: '21.10.2025'
author: 'Ing. Jan Novotný'
proofreading: 'needed'
preferredLang: 'java'
---
The database maintains a so-called [Write-Ahead Log (WAL)](https://en.wikipedia.org/wiki/Write-ahead_logging) that records all changes made to the database. This log is used to ensure data integrity and durability, but it can also be leveraged to implement change data capture (CDC) functionality. Once the catalogue is switched to the `ACTIVE` (transactional) stage, clients can start consuming information about changes made to both the schema and the data in the catalogue.

There is also a special CDC available for the entire database engine that allows clients to monitor high-level operations such as catalogue creation, deletion, and other global events (for more details, consult the [Control Engine chapter](control-engine.md)).

<Note type="warning">

Change data capture is not available for catalogues in the `WARMING_UP` stage since the WAL is not being recorded during that phase.
This phase is considered "introductory" and clients should not work (query) with the data in that phase anyway. Clients should wait until the catalogue reaches the `ACTIVE` stage and perceive all the data at that moment as a consistent snapshot of the first version of the catalogue. 

</Note>

<Note type="info">

Engine and catalogue-level CDCs cannot be combined into a single stream since they operate on different levels (engine vs. catalogue). Catalogue-level CDC is always tied to a particular catalogue (name). If you need to capture all changes across all catalogues, you need to subscribe to engine-level CDC and then for each catalogue separately to catalogue-level CDC. The engine-level CDC notifies about catalogue creation/deletion events, so clients can dynamically subscribe/unsubscribe to catalogue-level CDCs as catalogues are created/deleted.

</Note>

The basic principle in all APIs is the same:

1. clients define a predicate/condition that specifies which changes they are interested in,
2. define a starting point in the form of a catalogue version from which they want to start receiving changes,
3. and subscribe to the change stream.

From that point onwards, clients will receive notifications about all changes that match their criteria. The changes are delivered in the order they were made, ensuring that clients can process them sequentially. The second step is optional — if no starting version is specified, the change stream will start from the next version of the catalogue.

## Subscription lifecycle

Once subscribed, the change stream remains active until one of the following occurs:

1. the client explicitly cancels the subscription
2. the client can't keep up with the rate of incoming changes (backpressure)
3. the client throws an exception during processing
4. the client doesn't react within a timeout
5. the server shuts down, or the catalogue is deleted or replaced
6. the server doesn't react within a timeout
7. the subscription TTL (time-to-live) expires - see [configuration settings](../connectors/java.md#configuration)
8. the position the subscription is asked to start at can't be served - see [resuming a catalogue subscription](#resuming-a-catalogue-subscription)

As you can see, there are many reasons why a subscription may end. Therefore, clients should be prepared to handle such situations gracefully. The standard approach is to implement the `AutoCloseable` interface in your subscriber and re-establish the subscription in the `close()` method or schedule a re-establishment by another application service. Your subscriber should also track the resume position of the last successfully processed event - for a catalogue subscription the `catalogId`, `version` and `index` of the capture - so that it can resume from the correct point when re-establishing the subscription. The criteria handle version and index as inclusive, so you should skip the first event after resumption if it matches the last processed version and index.

### Resuming a catalogue subscription

A catalogue version means something only within one incarnation of the catalogue. Replacing a catalogue (for example at the end of a full reindex into a temporary catalogue), restoring it from a backup or duplicating it puts a catalogue with a different identity and its own version sequence under the name. Renaming a catalogue or restarting the server keeps both its identity and its versions. The resume position of a catalogue subscription is therefore the triple `(catalogId, version, index)`:

- every catalogue capture carries `catalogId` - the identity of the catalogue incarnation that produced it,
- store it together with the `version` and `index` of the last processed capture,
- and pass all three back in the request - as `catalogId`, `sinceVersion` and `sinceIndex` - when you re-subscribe.

A position the catalogue can't serve ends the subscription with <SourceClass>evita_api/src/main/java/io/evitadb/api/exception/ChangeCaptureResumePositionInvalidException.java</SourceClass>. Its reason tells you why:

<dl>
  <dt>`DIFFERENT_INCARNATION`</dt>
  <dd>
    The `catalogId` of the request differs from the identity of the catalogue that bears the name - the catalogue has been replaced, restored or duplicated since the position was recorded. The decision is driven by identity alone: the position is refused whether the versions of the new incarnation happen to be lower or higher than the requested one.
  </dd>
  <dt>`AHEAD_OF_CATALOG`</dt>
  <dd>
    The `sinceVersion` lies more than one version past the current catalogue version. A position recorded on this incarnation is at most one version past it (the version the next change will carry, which is also where a subscription without `sinceVersion` starts), so such a position was recorded elsewhere. This check applies with or without `catalogId` and is the only protection a request without `catalogId` has - and it catches only a stale position that happens to lie ahead. A stale position that lies behind the current version of the new incarnation would be served from an unrelated version sequence, so always pass `catalogId`.
  </dd>
  <dt>`OUTSIDE_RETENTION`</dt>
  <dd>
    The write-ahead log no longer holds the changes the position points at. The position belongs to this incarnation, but the consumer fell too far behind and the changes it missed cannot be replayed. This is detected when the subscription catches up from the write-ahead log, so it can also end a subscription that is already running.
  </dd>
</dl>

The exception extends <SourceClass>evita_api/src/main/java/io/evitadb/api/exception/TemporalDataNotAvailableException.java</SourceClass>, so a handler written for data that is no longer available catches every reason. It also carries the `catalogId` and the `currentCatalogVersion` of the catalogue the position was checked against; the inherited `catalogVersion` is the oldest catalogue version still available, when it is known.

<LS to="j">

In the embedded engine, `registerChangeCatalogCapture` throws the exception for a position from a different incarnation or ahead of the catalogue, and a position outside the retention reaches the subscriber's `onError`. The Java client contacts the server only when you call `subscribe()` on the publisher, so there the refusal is thrown from `subscribe()` and delivered to the subscriber's `onError` as well. The exception type and its fields are the same in all cases.

</LS>
<LS to="g,r">

The subscription ends with an error whose message names the reason, the requested position, and the current identity and version of the catalogue.

</LS>

Whatever the reason, the consumer can't continue where it left off: the changes between its position and the present are either gone or belong to a different dataset that merely carries the same name. Don't rewind the position silently - a consumer that holds state derived from the stream (a cache, a projection) has a gap in it and must rebuild it:

1. drop the derived state together with the stored resume position,
2. rebuild the state from one consistent snapshot of the catalogue - the data read by a single session, which always reads one catalogue version,
3. resume right after that snapshot: with the snapshot's `catalogId`, `sinceVersion` one past the snapshot's catalogue version and `sinceIndex` `0`,
4. if this position is refused too - the rebuild took longer than the write-ahead log retains changes - rebuild again.

<LS to="j">

In Java, the snapshot's identity and version are `getCatalogId()` and `getCatalogVersion()` of the session the rebuild reads its data from.

</LS>

Subscribing from the head of the stream (without `sinceVersion`) once the rebuild has finished loses changes: the head has moved on while the rebuild ran, so the changes committed in the meantime never reach the derived state. Alternatively, you can register the subscription first, buffer its captures while the rebuild runs, and apply them once the rebuild has finished - as long as applying a change the rebuild has already seen does no harm.

## Hierarchy of mutations

Not all mutations operate on the same level, and some mutations may encapsulate others. For example, when an entity is upserted, it may contain multiple mutations within it (multiple attribute, associated data, price operations, etc.). The hierarchy of mutations is as follows:

- <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/mutation/EngineMutation.java</SourceClass> ([complete listing](control-engine.md), available in [engine change capture](#engine-change-capture))
    - <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/mutation/CatalogBoundMutation.java</SourceClass> ([complete listing](../schema.md), available in [catalog schema change capture](#catalogue-change-capture))
        - <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/LocalCatalogSchemaMutation.java</SourceClass>
            - <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/LocalEntitySchemaMutation.java</SourceClass>
                - <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/reference/ModifyReferenceAttributeSchemaMutation.java</SourceClass> 
    - <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/EntityMutation.java</SourceClass> ([complete listing](../data-model.md), available in [catalog data change capture](#catalogue-change-capture))
        - <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/LocalMutation.java</SourceClass>
- <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/transaction/TransactionMutation.java</SourceClass> (available in all change capture streams)

When you don't specify any filtering criteria, you will receive all mutations in flattened form, i.e. you will receive all mutations regardless of their hierarchy. So, for example, an entity attribute upsert will be delivered once as part of the entity upsert mutation and once as a standalone attribute upsert mutation. In practice, a client usually wants either high-level information about entity changes (so only entity mutations) or very specific low-level changes (e.g. only changes to attributes of a particular name). The approach with a simple flattened stream that is filtered by a single predicate covers all these use cases very well, and it is very easy to understand and implement.

<LS to="g">

## GraphQL client setup

In order to consume the change capture streams, you need to set up a GraphQL client to send subscription
requests to the server via WebSockets using the
[GraphQL over WebSocket](https://github.com/enisdenjo/graphql-ws/blob/master/PROTOCOL.md) protocol.
The WebSocket URLs are the same as for the query/mutation requests.
Send GraphQL queries and mutations over HTTP. The WebSocket endpoint accepts subscriptions only.
Include an `Origin` header matching the server's HTTP(S) origin in the WebSocket handshake.

Each [API instance](/documentation/user/en/use/connectors/graphql.md#graphql-api-instances) provides specific
subscriptions for the API instance domain (described below); however, all API instances provide certain CDC
subscriptions.

A notable aspect of our GraphQL implementation is that each subscription is available in two versions:

- typed
- untyped

This exists because the GraphQL specification requires the client to specify all desired output fields of each
subscription, which can be quite cumbersome for CDC streams. There are tens of mutation implementations that
can be sent by the server. In a traditional GraphQL API, the client would have to specify all the fields of all
mutation implementations. This can be useful when the filtering strategy focuses only on a specific set of
mutation types; however, the client may need to support a wide range of mutations or even all of them.
Therefore, we have implemented the above-mentioned two versions of each subscription.

The typed version fully complies with the GraphQL specification and requires the client to specify all desired
output fields for each mutation type (although there are some restrictive unions).
The untyped version exposes the `body` as a generic `Object`.
This way the client receives all mutation types with all their data through a single output field. This comes
with obvious drawbacks: the client is responsible for mapping the JSON object and extracting the desired data.
Use this option only if the client really needs all the data.

---

## REST client setup

In order to consume the change capture streams, you need to set up a WebSocket client to send subscription
requests to the server using our
[custom WebSocket protocol](/documentation/user/en/use/connectors/rest-over-websocket-protocol.md) based on the
[GraphQL over WebSocket](https://github.com/enisdenjo/graphql-ws/blob/master/PROTOCOL.md) protocol.
The WebSocket URLs are the same as for the query/mutation requests.
Include an `Origin` header matching the server's HTTP(S) origin in the WebSocket handshake.

<Note type="info">

<NoteTitle toggles="true">

##### REST over WebSocket protocol

</NoteTitle>

The OpenAPI specification doesn't define any standard for real-time update APIs, nor is it possible to
document one within the base specification. Therefore, we decided to create a
[custom WebSocket protocol](/documentation/user/en/use/connectors/rest-over-websocket-protocol.md) based on the
[GraphQL over WebSocket](https://github.com/enisdenjo/graphql-ws/blob/master/PROTOCOL.md) protocol.
Although the base OpenAPI specification doesn't allow us to directly document the custom protocol, for now we
have included the CDC types in the OpenAPI specification so that there is at least a solid foundation for client
developers (e.g., mutation objects, CDC event objects, etc.).

</Note>

</LS>

<LS to="j,g,r">

## Engine change capture

<LS to="j,r">

<LS to="j">

The engine-level capture stream accepts <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeSystemCaptureRequest.java</SourceClass> 
for creating the [Java Flow Publisher](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/concurrent/Flow.Publisher.html). One or more clients may then subscribe to this publisher to receive 
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeSystemCapture.java</SourceClass> 
instances representing the changes made to the engine.

</LS>
<LS to="r">

The engine-level capture stream accepts <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeSystemCaptureRequest.java</SourceClass>
for creating the CDC stream. Clients then receive <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeSystemCapture.java</SourceClass>
instances representing the changes made to the engine.

</LS>

Request allows you to specify the following parameters:

<dl>
  <dt>long `sinceVersion` (optional)</dt>
  <dd>
    The engine version (inclusive) from which you want to start receiving changes. If not specified, the change stream will start from the next engine version (i.e. the changes made to the engine in the future). The engine version is a monotonically advancing counter tied to the evitaDB instance and incremented with every engine mutation; it is distinct from per-catalogue versions delivered by the catalogue change capture stream.
  </dd>
  <dt>int `sinceIndex` (optional)</dt>
  <dd>
    The index of the mutation within the same transaction from which you want to start receiving changes. If not specified, the change stream will start from the first mutation of the specified version. The index allows you to precisely specify the starting point in case you have already processed some mutations of the specified version.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeSystemCaptureCriteria.java</SourceClass>[] `criteria` (optional)</dt>
  <dd>
    Array of criteria that specify which areas of the system stream you are interested in. If multiple criteria are specified, matching any of them is sufficient (OR logic). Each criterion currently selects a single <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/SystemCaptureArea.java</SourceClass>:
    <ul>
        <li>`ENGINE` — durable, WAL-replicated engine mutations (carries <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/mutation/EngineMutation.java</SourceClass> bodies).</li>
        <li>`HOST` — host-local, non-replicable host events about the live view of catalogues on this host (carries <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/HostSystemEvent.java</SourceClass> bodies). See [Host system events](#host-system-events) below.</li>
    </ul>
    **Default-criteria divergence vs the catalogue stream.** When this property is omitted (or `null`), the subscription is treated as `ENGINE`-only — `HOST` events are **never** delivered without an explicit criterion opting into them. The catalogue stream defaults to all areas; the system stream defaults to engine-only because `HOST` carries semantics that legacy clients have not opted in to (host-local, live-tail-only, no historical replay).
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCaptureContent.java</SourceClass> `content`</dt>
  <dd>
    Enumeration that specifies whether the client wants detailed information about each mutation or only high-level information that a particular type of mutation occurred. The enumeration has the following values:
    <ul>
        <li>`HEADER` - only the header of the event is sent</li>
        <li>`BODY` - the entire body of the mutation triggering the event is sent</li>
    </ul>
  </dd>
</dl>

Engine capture events are represented by <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeSystemCapture.java</SourceClass> instances that contain the following information:

<LS to="j">

<dl>
  <dt>long `version`</dt>
  <dd>
    The version of the evitaDB where the mutation occurs.
  </dd>
  <dt>int `index`</dt>
  <dd>
    The index of the mutation within the same transaction. Index `0` is always infrastructure mutations of type <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/transaction/TransactionMutation.java</SourceClass>.
  </dd>
  <dt>`operation`</dt>
  <dd>
    Classification of the mutation defined by enumeration:
    <ul>
        <li>`UPSERT` - Create or update operation. If there was data with such identity before, it was updated. If not, it was created.</li>
        <li>`REMOVE` - Remove operation - i.e. there was data with such identity before, and it was removed.</li>
        <li>`TRANSACTION` - Delimiting operation signaling the beginning of a transaction.</li>
    </ul>
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/SystemCaptureBody.java</SourceClass> `body` (optional)</dt>
  <dd>
    Optional body of the event when it is requested by the requested <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCaptureContent.java</SourceClass>. The body is polymorphic — for the `ENGINE` area it carries an <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/mutation/EngineMutation.java</SourceClass>; for the `HOST` area it carries a <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/HostSystemEvent.java</SourceClass> (see [Host system events](#host-system-events) below).
  </dd>
</dl>

</LS>
<LS to="r">

<dl>
  <dt>long `version`</dt>
  <dd>
    The version of the evitaDB where the mutation occurs.
  </dd>
  <dt>int `index`</dt>
  <dd>
    The index of the mutation within the same transaction. Index `0` is always infrastructure mutations of type <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/transaction/TransactionMutation.java</SourceClass>.
  </dd>
  <dt>`operation`</dt>
  <dd>
    Classification of the mutation defined by enumeration:
    <ul>
        <li>`UPSERT` - Create or update operation. If there was data with such identity before, it was updated. If not, it was created.</li>
        <li>`REMOVE` - Remove operation - i.e. there was data with such identity before, and it was removed.</li>
        <li>`TRANSACTION` - Delimiting operation signaling the beginning of a transaction.</li>
    </ul>
  </dd>
  <dt>`SystemCaptureBodyUnion` `body` (optional)</dt>
  <dd>
    Optional body of the event when it is requested by the requested <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCaptureContent.java</SourceClass>. The body is a union — for the `ENGINE` area it carries an `EngineMutationUnion` value; for the `HOST` area it carries a `HostSystemEventUnion` value (see [Host system events](#host-system-events) below).
  </dd>
</dl>

</LS>

### How to set up a new engine change capture

<LS to="j">

Setup is quite straightforward and consists of three steps:

1. create [Java Flow Publisher](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/concurrent/Flow.Publisher.html) using <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaContract.java</SourceClass>
2. define subscriber implementing [Java Flow Subscriber](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/concurrent/Flow.Subscriber.html)
3. subscribe the subscriber to the publisher

Example of setting up the engine change capture in Java:

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java,/documentation/user/en/use/api/example/finalization-of-warmup-mode.java" langSpecificTabOnly local>

[Setting up a minimal engine change capture](/documentation/user/en/use/api/example/engine-change-capture.java)

</SourceCodeTabs>

The subscriber will start receiving change events as soon as they occur in the engine. The subscriber's `onComplete` method is never called since the change stream is infinite.

</LS>
<LS to="r">

The engine-level capture stream is available in the system API via the `/rest/system/change-captures` endpoint.

Setup is quite straightforward:
1. open the WebSocket connection but sending `GET` request with connection upgrade,
2. send `connection_init` message within the WebSocket connection
3. send a `subscribe` message within the WebSocket connection with a `ChangeSystemCaptureRequest` defining the
   filtering strategy (as specified in the
   [WebSocket specification](/documentation/user/en/use/connectors/rest-over-websocket-protocol.md)).

The CDC stream will now send `ChangeSystemCapture` objects wrapped into `next` messages to the client.

Example of setting up the engine change capture in the REST over WebSocket API:

<SourceAlternativeTabs variants="rest">

[Setting up a minimal engine change capture](/documentation/user/en/use/api/example/engine-change-capture-rest.json)

</SourceAlternativeTabs>

The subscriber will start receiving change events as soon as they occur in the engine. The subscriber's `Complete` method 
is never called since the change stream is infinite.

</LS>
</LS>
<LS to="g">

The engine-level capture stream allows clients to subscribe to `ChangeSystemCapture` (or `GenericChangeSystemCapture`,
based on the chosen subscription type) 
instances representing the changes made in the engine.

Request allows you to specify the following parameters:

<dl>
  <dt>long `sinceVersion` (optional)</dt>
  <dd>
    The engine version (inclusive) from which you want to start receiving changes. If not specified, the change stream will start from the next engine version (i.e. the changes made to the engine in the future). The engine version is a monotonically advancing counter tied to the evitaDB instance and incremented with every engine mutation; it is distinct from per-catalogue versions delivered by the catalogue change capture stream.
  </dd>
  <dt>int `sinceIndex` (optional)</dt>
  <dd>
    The index of the mutation within the same transaction from which you want to start receiving changes. If not specified, the change stream will start from the first mutation of the specified version. The index allows you to precisely specify the starting point in case you have already processed some mutations of the specified version.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeSystemCaptureCriteria.java</SourceClass>[] `criteria` (optional)</dt>
  <dd>
    Array of criteria that specify which areas of the system stream you are interested in. If multiple criteria are specified, matching any of them is sufficient (OR logic). Each criterion currently selects a single <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/SystemCaptureArea.java</SourceClass>:
    <ul>
        <li>`ENGINE` — durable, WAL-replicated engine mutations.</li>
        <li>`HOST` — host-local, non-replicable events about the live view of catalogues on this host (see [Host system events](#host-system-events) below).</li>
    </ul>
    **Default-criteria divergence vs the catalogue stream.** When this argument is omitted, the subscription is treated as `ENGINE`-only — `HOST` events are **never** delivered without an explicit criterion opting into them. The catalogue stream defaults to all areas; the system stream defaults to engine-only because `HOST` carries semantics that legacy clients have not opted in to (host-local, live-tail-only, no historical replay).
  </dd>
</dl>

Engine capture events are represented by the `ChangeSystemCapture` (or `GenericChangeSystemCapture`, based on the chosen subscription type) object which contains the following information:

<dl>
  <dt>long `version`</dt>
  <dd>
    The version of the evitaDB where the mutation occurs.
  </dd>
  <dt>int `index`</dt>
  <dd>
    The index of the mutation within the same transaction. Index `0` is always infrastructure mutations of type <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/transaction/TransactionMutation.java</SourceClass>.
  </dd>
  <dt>`operation`</dt>
  <dd>
    Classification of the mutation defined by enumeration:
    <ul>
        <li>`UPSERT` - Create or update operation. If there was data with such identity before, it was updated. If not, it was created.</li>
        <li>`REMOVE` - Remove operation - i.e. there was data with such identity before, and it was removed.</li>
        <li>`TRANSACTION` - Delimiting operation signaling the beginning of a transaction.</li>
    </ul>
  </dd>
  <dt>`SystemCaptureBodyUnion` `body`</dt>
  <dd>
    Body of the event. The body is a union — for the `ENGINE` area it carries an `EngineMutationUnion` value; for the `HOST` area it carries a `HostSystemEventUnion` value (see [Host system events](#host-system-events) below).
  </dd>
</dl>

### How to set up a new engine change capture

The engine-level capture stream is available in the system API via the following subscription types:

- `onSystemChange`
- `onSystemChangeUntyped`

The setup is quite straightforward: define one subscription with the desired parameters and subscribe to the stream
via WebSocket protocol. The WebSocket stream will then send the change events to the client based on the defined
output.

<SourceCodeTabs langSpecificTabOnly ignoreTest>

[Setting up a minimal engine change capture](/documentation/user/en/use/api/example/engine-change-capture-graphql.graphql)

</SourceCodeTabs>

The subscriber will start receiving change events as soon as they occur in the engine. The subscriber's `Complete` method is never called since the change stream is infinite.

</LS>

<Note type="info">

Currently, multiple engine mutations cannot be wrapped into a single transaction. Each engine operation is represented by a separate transaction mutation. So, you can expect that the engine mutation stream will always contain a transaction mutation, followed by a single top-level engine mutation.

</Note>

### Host system events

In addition to durable engine mutations, the system CDC stream can also deliver **host system events** — host-local, non-replicable notifications about the live view of catalogues on the host that produced them. They exist to surface transitions that an engine mutation alone cannot describe, most notably the moment a boot-time auto-upgraded catalogue actually becomes usable on this host (between the durable upgrade mutation in the WAL and the in-memory catalogue reference being installed in the live view).

Host system events are represented by <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/HostSystemEvent.java</SourceClass> and form a sealed family with two variants:

<dl>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/HostSystemEvent.java</SourceClass>`.CatalogInstalledIntoLiveView`</dt>
  <dd>
    Emitted whenever a catalogue is (re)installed into the live view on the host. Carries the catalogue name and the observed <SourceClass>evita_api/src/main/java/io/evitadb/api/CatalogState.java</SourceClass> that the catalogue settled into. Active states (`ALIVE`, `WARMING_UP`) mean the catalogue is queryable; non-active settled states (`INACTIVE`, `OUT_OF_DATE`, `CORRUPTED`, `MISSING`) mean it is not addressable through the external APIs.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/HostSystemEvent.java</SourceClass>`.CatalogRemovedFromLiveView`</dt>
  <dd>
    Emitted when a catalogue is removed from the live view on the host (deletion path, mark-missing, etc.). Carries the catalogue name. Subscribers should drop any cached endpoint or schema for the named catalogue.
  </dd>
</dl>

#### Delivery semantics

Host system events have intentionally narrower delivery guarantees than engine mutations:

- **Live-tail only.** Host events are not persisted and are **not** replayed for late subscribers via `sinceVersion`. A subscription that opens with a past `sinceVersion` receives the historical engine mutations from that version forward, but only the host events that are emitted from the moment the subscription is attached.
- **Slow subscribers.** A WebSocket subscription can buffer up to 256 events awaiting transport consumption. A subscriber that falls behind and runs out of demand misses host events emitted during that time. Engine mutations remain available for catch-up.
- **Host-local and non-replicable.** Each host produces its own host events for its own live view; they are not part of the WAL and do not propagate between replicas.
- **Opt-in.** As described in the `criteria` parameter above, host events are only delivered when the subscription explicitly includes the `HOST` area in its criteria. The default (omitted criteria) is `ENGINE`-only.
- **Correlation only — not a version cursor.** Each capture wrapping a host event reports the engine version observed at the moment of emission for correlation with the surrounding engine mutation flow, but emitting a host event does not advance the engine version counter.
- **Not ordered with engine mutations.** A host event and the engine mutations around it are delivered by separate tasks, so a host event can arrive after engine mutations that were applied later, and two host events can arrive in either order. A subscriber that drops endpoints because a catalogue was reported inactive or removed should check the catalogue's current state (`getCatalogState`) first: the name may already belong to a newer, active catalogue.

## Catalogue change capture

<LS to="j,r">

<LS to="j">

The catalogue-level capture stream accepts <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCatalogCaptureRequest.java</SourceClass>
for creating the [Java Flow Publisher](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/concurrent/Flow.Publisher.html). One or more clients may then subscribe to this publisher to receive 
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCatalogCapture.java</SourceClass> 
instances representing the changes made to the catalogue.

</LS>
<LS to="r">

The catalogue-level capture stream accepts <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCatalogCaptureRequest.java</SourceClass>
for creating the CDC stream. Clients then receive
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCatalogCapture.java</SourceClass>
instances representing the changes made to the catalogue.

</LS>

Request allows you to specify the following parameters:

<dl>
  <dt>UUID `catalogId` (optional)</dt>
  <dd>
    The identity of the catalogue incarnation the starting point was recorded on - the `catalogId` of the last processed capture. When it differs from the identity of the catalogue the subscription is opened for, the subscription is refused rather than served from an unrelated version sequence. See [resuming a catalogue subscription](#resuming-a-catalogue-subscription).
  </dd>
  <dt>long `sinceVersion` (optional)</dt>
  <dd>
    The catalogue version (inclusive) from which you want to start receiving changes. If not specified, the change stream will start from the next version of the catalogue (i.e. the changes made to the catalogue in the future). A version more than one past the current catalogue version is refused.
  </dd>
  <dt>int `sinceIndex` (optional)</dt>
  <dd>
    The index of the mutation within the same transaction from which you want to start receiving changes. If not specified, the change stream will start from the first mutation of the specified version. The index allows you to precisely specify the starting point in case you have already processed some mutations of the specified version.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCatalogCaptureCriteria.java</SourceClass>[] `criteria` (optional)</dt>
  <dd>
    Array of criteria that specify which changes you are interested in. If not specified, all changes are captured. If multiple criteria are specified, matching any of them is sufficient (OR logic). Each criterion consists of:
    <ul>
        <li>`area` - the capture area (<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/CaptureArea.java</SourceClass>)</li>
        <li>`site` - the capture site (<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/CaptureSite.java</SourceClass>) providing fine-grained filtering</li>
    </ul>
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCaptureContent.java</SourceClass> `content`</dt>
  <dd>
    Enumeration that specifies whether the client wants detailed information about each mutation or only high-level information that a particular type of mutation occurred. The enumeration has the following values:
    <ul>
        <li>`HEADER` - only the header of the event is sent</li>
        <li>`BODY` - the entire body of the mutation triggering the event is sent</li>
    </ul>
  </dd>
</dl>

Catalogue capture events are represented by <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCatalogCapture.java</SourceClass> instances that contain the following information:

<LS to="j">

<dl>
  <dt>UUID `catalogId`</dt>
  <dd>
    The identity of the catalogue incarnation that produced the capture. Store it together with `version` and `index` as the resume position - see [resuming a catalogue subscription](#resuming-a-catalogue-subscription).
  </dd>
  <dt>long `version`</dt>
  <dd>
    The version of the catalogue where the mutation occurs.
  </dd>
  <dt>int `index`</dt>
  <dd>
    The index of the mutation within the same transaction. Index `0` is always infrastructure mutations of type <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/transaction/TransactionMutation.java</SourceClass>.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/CaptureArea.java</SourceClass> `area`</dt>
  <dd>
    The area of the operation that was performed:
    <ul>
        <li>`SCHEMA` - changes in the schema are captured</li>
        <li>`DATA` - changes in the data are captured</li>
        <li>`INFRASTRUCTURE` - infrastructural mutations that are neither schema nor data</li>
    </ul>
  </dd>
  <dt>String `entityType` (optional)</dt>
  <dd>
    The name of the entity type that was affected by the operation. This field is null when the operation is executed on the catalog schema itself.
  </dd>
  <dt>Integer `entityPrimaryKey` (optional)</dt>
  <dd>
    The primary key of the entity that was affected by the operation. Only present for data area operations.
  </dd>
  <dt>`operation`</dt>
  <dd>
    Classification of the mutation defined by enumeration:
    <ul>
        <li>`UPSERT` - Create or update operation. If there was data with such identity before, it was updated. If not, it was created.</li>
        <li>`REMOVE` - Remove operation - i.e. there was data with such identity before, and it was removed.</li>
        <li>`TRANSACTION` - Delimiting operation signaling the beginning of a transaction.</li>
    </ul>
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/mutation/CatalogBoundMutation.java</SourceClass> `body` (optional)</dt>
  <dd>
    Optional body of the operation when it is requested by the requested <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCaptureContent.java</SourceClass>.
  </dd>
</dl>

</LS>
<LS to="r">

<dl>
  <dt>UUID `catalogId`</dt>
  <dd>
    The identity of the catalogue incarnation that produced the capture. Store it together with `version` and `index` as the resume position - see [resuming a catalogue subscription](#resuming-a-catalogue-subscription).
  </dd>
  <dt>long `version`</dt>
  <dd>
    The version of the catalogue where the mutation occurs.
  </dd>
  <dt>int `index`</dt>
  <dd>
    The index of the mutation within the same transaction. Index `0` is always infrastructure mutations of type <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/transaction/TransactionMutation.java</SourceClass>.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/CaptureArea.java</SourceClass> `area`</dt>
  <dd>
    The area of the operation that was performed:
    <ul>
        <li>`SCHEMA` - changes in the schema are captured</li>
        <li>`DATA` - changes in the data are captured</li>
        <li>`INFRASTRUCTURE` - infrastructural mutations that are neither schema nor data</li>
    </ul>
  </dd>
  <dt>String `entityType` (optional)</dt>
  <dd>
    The name of the entity type that was affected by the operation. This field is null when the operation is executed on the catalog schema itself.
  </dd>
  <dt>Integer `entityPrimaryKey` (optional)</dt>
  <dd>
    The primary key of the entity that was affected by the operation. Only present for data area operations.
  </dd>
  <dt>`operation`</dt>
  <dd>
    Classification of the mutation defined by enumeration:
    <ul>
        <li>`UPSERT` - Create or update operation. If there was data with such identity before, it was updated. If not, it was created.</li>
        <li>`REMOVE` - Remove operation - i.e. there was data with such identity before, and it was removed.</li>
        <li>`TRANSACTION` - Delimiting operation signaling the beginning of a transaction.</li>
    </ul>
  </dd>
  <dt>`CatalogBoundMutationUnion` `body` (optional)</dt>
  <dd>
    Optional body of the operation when it is requested by the requested <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCaptureContent.java</SourceClass>.
  </dd>
</dl>

</LS>

### Ordering guarantees

Across the whole capture stream, changes are delivered in strictly monotonic catalogue version
order — never out of order and never skipped, matching the order the transactions were committed
in.

Within one transaction (one catalogue version):

- The mutation that delimits the transaction — `operation = TRANSACTION`, always at `index = 0` —
  is always delivered first.
- `index` identifies one physical mutation record inside the transaction. A single entity or schema
  mutation can expand into several capture events — for example, an entity upsert is captured once
  as an entity-level change and again for each attribute, price, or reference change it carries —
  and all of these events share the same `(version, index)` pair. Treat `(version, index)` as
  identifying one entity-or-schema-level change together with everything it fans out into, not a
  single delivered event.
- `index` is assigned before any filtering criteria are applied, so it stays stable no matter how
  narrowly you filter — resuming from a particular `(version, index)` behaves the same whether your
  criteria match everything or a single attribute.

### Checking for completeness

Because a single `(version, index)` pair can carry several capture events, counting delivered events
does not tell you whether you have received everything a transaction or a mutation produced. Two
counters make this verifiable instead:

- `TransactionMutation.mutationCount`, carried in the body of the `operation = TRANSACTION` capture,
  is the number of top-level mutation records the transaction contains.
- the size of the local mutation list carried in the body of an entity-level capture tells you how
  many capture events share that entity's `(version, index)`.

Both require `content = BODY` — in `HEADER` mode neither counter is available.

Both are also fixed properties of the *unfiltered* transaction, not of whatever your criteria let
through. `mutationCount` is written once, at commit time, before any client subscribes — the same
value is handed to every subscriber regardless of their criteria, so it always counts every
top-level mutation record the transaction produced, never just the ones matching your filter. The
same is true of an entity mutation's local mutation list. This means the check above is only
reliable when your criteria don't filter anything out — no area narrower than all three, and no
site-level restriction such as `entityType`.

A `SCHEMA`- or `DATA`-only area filter compounds this: it also removes the `INFRASTRUCTURE`-area
header event outright, so you cannot even read `mutationCount`. Adding an explicit
`CaptureArea.INFRASTRUCTURE` criterion (with no capture site) to your criteria list gets the header
delivered again — area filtering intentionally stays literal rather than exempting it implicitly, so
this is the supported way to opt back in — but that only restores your ability to *read* the count.
The count itself still will not match a stream you are otherwise filtering down (e.g. to one entity
type or one attribute name), since it was never scoped to any one subscriber's criteria in the first
place.

### Capture areas and sites

Catalogue CDC distinguishes between three different **capture areas** that correspond to different types of operations:

#### Schema capture area

The schema capture area tracks changes to the catalogue schema and entity schemas. This includes operations like:

- Creating, updating, or removing entity schemas
- Modifying entity attributes, references, and associated data definitions
- Changing catalogue-level schema settings

The schema area uses <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/SchemaSite.java</SourceClass> for filtering, which allows you to specify:

<dl>
  <dt>String `entityType` (optional)</dt>
  <dd>
    Filter by specific entity type name. If not specified, changes to all entity types are captured.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/Operation.java</SourceClass>[] `operation` (optional)</dt>
  <dd>
    Filter by operation type. If not specified, all operations are captured. Possible values:
    <ul>
      <li>`UPSERT` - Create or update operation</li>
      <li>`REMOVE` - Remove operation</li>
    </ul>
  </dd>
  <dt><SourceClass>evita_common/src/main/java/io/evitadb/dataType/ContainerType.java</SourceClass>[] `containerType` (optional)</dt>
  <dd>
    Filter by container type. If not specified, changes to all container types are captured. Possible values:
    <ul>
      <li>`CATALOG` - Catalogue-level schema changes</li>
      <li>`ENTITY` - Entity schema changes</li>
      <li>`ATTRIBUTE` - Attribute schema changes</li>
      <li>`ASSOCIATED_DATA` - Associated data schema changes</li>
      <li>`PRICE` - Price schema changes</li>
      <li>`REFERENCE` - Reference schema changes</li>
    </ul>
  </dd>
</dl>

#### Data capture area

The data capture area tracks changes to entity data within the catalogue. This includes operations like:

- Creating, updating, or removing entities
- Modifying entity attributes, references, and associated data values
- Updating prices and hierarchical placement

The data area uses <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/DataSite.java</SourceClass> for filtering, which allows you to specify:

<dl>
  <dt>String `entityType` (optional)</dt>
  <dd>
    Filter by specific entity type name. If not specified, changes to all entity types are captured.
  </dd>
  <dt>Integer `entityPrimaryKey` (optional)</dt>
  <dd>
    Filter by specific entity primary key. If not specified, changes to all entities are captured.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/Operation.java</SourceClass>[] `operation` (optional)</dt>
  <dd>
    Filter by operation type. If not specified, all operations are captured. Possible values:
    <ul>
      <li>`UPSERT` - Create or update operation</li>
      <li>`REMOVE` - Remove operation</li>
    </ul>
  </dd>
  <dt><SourceClass>evita_common/src/main/java/io/evitadb/dataType/ContainerType.java</SourceClass>[] `containerType` (optional)</dt>
  <dd>
    Filter by container type. If not specified, changes to all container types are captured. Possible values:
    <ul>
      <li>`ENTITY` - Entity-level changes</li>
      <li>`ATTRIBUTE` - Attribute value changes</li>
      <li>`ASSOCIATED_DATA` - Associated data value changes</li>
      <li>`PRICE` - Price changes</li>
      <li>`REFERENCE` - Reference changes</li>
    </ul>
  </dd>
  <dt>String[] `containerName` (optional)</dt>
  <dd>
    Filter by specific container name (e.g., specific attribute name like `name`, `code`). If not specified, changes to all containers are captured.
  </dd>
</dl>

#### Infrastructure capture area

The infrastructure capture area tracks transaction-related and other infrastructural mutations that don't fit into schema or data categories. This includes:

- Transaction delimiting operations
- System-level operations

The infrastructure area does not use any capture site for filtering — currently, it captures all infrastructure mutations represented by <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/transaction/TransactionMutation.java</SourceClass>.

<dl>
  <dt>No filtering parameters</dt>
  <dd>
    Infrastructure area captures all transaction and system-level mutations without any filtering options. To capture infrastructure mutations, specify `CaptureArea.INFRASTRUCTURE` in your criteria without a capture site.
  </dd>
</dl>

This area exists separately because transaction boundaries and system operations are orthogonal to both schema and data changes, and clients may need to track transaction boundaries independently for proper event grouping and consistency guarantees.

### How to set up a new catalogue change capture

Setting up catalogue change capture differs from engine change capture in that it operates on the catalogue level.

<LS to="j">

The setup consists of:

1. Open a session (read-only or read-write) to the catalogue
2. Call `registerChangeCatalogCapture` with <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCatalogCaptureRequest.java</SourceClass>
3. Process the returned stream of <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCatalogCapture.java</SourceClass> events

Example of retrieving catalogue change history in Java:

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java,/documentation/user/en/use/api/example/finalization-of-warmup-mode.java" langSpecificTabOnly local>

[Setting up a minimal catalog change capture](/documentation/user/en/use/api/example/catalog-change-capture.java)

</SourceCodeTabs>

You can also find additional helpful examples below:

<Note type="info">

<NoteTitle toggles="true">

##### Retrieving transaction delimiters and changes for all entities of a specific type

</NoteTitle>

This publisher will deliver all transaction delimiters and all changes made to entities of type `Product` starting from 
the next version of the catalogue.

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java,/documentation/user/en/use/api/example/finalization-of-warmup-mode.java" langSpecificTabOnly local>

[Requesting entity level changes in transaction blocks](/documentation/user/en/use/api/example/capture-entity-mutations-with-transaction.java)

</SourceCodeTabs>

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Retrieving changes for attribute with name `quantityOnStock` of particular entity of type `Product`

</NoteTitle>

Following publisher will deliver all changes made to attribute `quantityOnStock` of entity type `Product` with primary 
key `745` starting from the next version of the catalogue.

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java,/documentation/user/en/use/api/example/finalization-of-warmup-mode.java" langSpecificTabOnly local>

[Requesting entity level changes](/documentation/user/en/use/api/example/capture-attribute-mutation.java)

</SourceCodeTabs>

</Note>

</LS>
<LS to="r">

The catalogue-level capture stream is available in the catalog API via the `/rest/{catalogName}/change-captures` endpoint.

Setup is quite straightforward:
1. open the WebSocket connection but sending `GET` request with connection upgrade
2. send `connection_init` message within the WebSocket connection
3. send a `subscribe` message within the WebSocket connection with a `ChangeCatalogCaptureRequest` defining the
   filtering strategy (as specified in the
   [WebSocket specification](/documentation/user/en/use/connectors/rest-over-websocket-protocol.md)).

The CDC stream will now send `ChangeCatalogCapture` objects wrapped into `next` messages to the client.
A capture includes `entityType` when the operation concerns entity data or an entity schema. It includes
`entityPrimaryKey` when the operation concerns an individual entity. A transaction delimiter omits both fields.

Example of retrieving catalogue change history in the WebSocket protocol for REST:

<SourceAlternativeTabs variants="rest">

[Setting up a minimal catalog change capture](/documentation/user/en/use/api/example/catalog-change-capture-rest.json)

</SourceAlternativeTabs>

You can also find additional helpful examples below:

<Note type="info">

<NoteTitle toggles="true">

##### Retrieving transaction delimiters and changes for all entities of a specific type

</NoteTitle>

This subscription will deliver all transaction delimiters and all changes made to entities of type `Product` starting from
the next version of the catalogue.

<SourceAlternativeTabs variants="rest">

[Requesting entity level changes in transaction blocks](/documentation/user/en/use/api/example/capture-entity-mutations-with-transaction-rest.json)

</SourceAlternativeTabs>

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Retrieving changes for attribute with name `quantityOnStock` of particular entity of type `Product`

</NoteTitle>

Following subscription will deliver all changes made to attribute `quantityOnStock` of entity type `Product` with primary
key `745` starting from the next version of the catalogue.

<SourceAlternativeTabs variants="rest">

[Requesting entity level changes](/documentation/user/en/use/api/example/capture-attribute-mutation-rest.json)

</SourceAlternativeTabs>

</Note>

</LS>

<LS to="j">

### Retrieving mutation history

Besides subscribing to a live stream of future changes, a session can also request a bounded,
one-shot view of the mutations already recorded in the catalogue's write-ahead log, via
<SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass>:

<dl>
  <dt>`getMutationsHistoryForward`</dt>
  <dd>
    Returns a `Stream<ChangeCatalogCapture>` in forward chronological order. `sinceVersion` is
    an inclusive lower bound; if unset, the stream starts at the oldest version known to the
    catalogue's mutation history.
  </dd>
  <dt>`getMutationsHistoryReversed`</dt>
  <dd>
    Returns the same kind of stream in reverse chronological order. `sinceVersion` is an inclusive
    upper bound this time; if unset, the stream starts at the most recently committed version.
  </dd>
</dl>

Both accept the same <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCatalogCaptureRequest.java</SourceClass>
used to open a live subscription, and both return a closeable stream — always consume it inside a
try-with-resources block, since it holds an open file handle onto the write-ahead log for as long as
it stays open.

The `catalogId` of the request is honoured here too: a request stating the identity of another catalogue incarnation than the one the session is bound to fails with <SourceClass>evita_api/src/main/java/io/evitadb/api/exception/ChangeCaptureResumePositionInvalidException.java</SourceClass> and the `DIFFERENT_INCARNATION` reason, and every returned capture carries the session's `catalogId`. A version ahead of the catalogue isn't refused: a forward `sinceVersion` past the newest version simply yields an empty stream.

This capability is reachable only through the Java driver — there is no GraphQL or REST equivalent.

Direction changes more than iteration order:

- The transaction header (`operation = TRANSACTION`, `index = 0`) is delivered first regardless of
  direction.
- `index` is a direction-stable physical position — the same mutation record gets the same index
  whichever direction you read in — but it is not monotonic within a transaction in reverse: a
  reverse stream visits `index = 0`, then `mutationCount` counting down to `1`.
- The nesting order of an entity mutation and the local mutations sharing its `(version, index)`
  also flips: forward delivers the entity-level capture first, then its locals; reverse delivers the
  locals first, then the entity-level capture.

<Note type="warning">

Stopping partway through a transaction's captures — for example after a fixed batch size — can leave
you with the header but none of its payload, or the payload without ever having seen the header. The
[completeness check](#checking-for-completeness) above only tells you something once you have
actually seen the transaction's header capture.

</Note>

### Frequently asked questions regarding a change capture mechanism

<Note type="question">

<NoteTitle toggles="true">

##### Do I need to keep the publisher instance?

</NoteTitle>

No — you can let it be garbage collected. The publisher is just a factory for creating subscribers. Once the subscriber is created and subscribed, it maintains its own state and connection to the engine. A reference to the subscriber is kept in the evitaDB (client) instance, which prevents it from being garbage collected as long as the instance is alive.

You only need to keep the reference to the publisher if you plan to subscribe multiple subscribers to it.

</Note>

<Note type="question">

<NoteTitle toggles="true">

##### Do I need a valid session to subscribe to the catalogue change capture?

</NoteTitle>

No, you only need a session to create the publisher. Once the publisher is created, subscribers can subscribe to it without an active session. The publisher opens up a dedicated session for each subscriber internally if the subscription is not created within an active session.

</Note>

<Note type="question">

<NoteTitle toggles="true">

##### What if I subscribe to the publisher later — from which point will I receive changes?

</NoteTitle>

The publisher freezes the CDC request parameters (including the starting version) at the moment of its creation. If the request contains a starting catalogue version, each subscriber will receive changes starting from the version specified in the CDC request used to create the publisher, regardless of when the subscriber subscribes to the publisher. If the request does not contain a starting version, each subscriber will receive changes starting from the next version of the catalogue at the moment of its subscription.

</Note>

<Note type="question">

<NoteTitle toggles="true">

##### Can I subscribe to changes starting at a future catalogue version?

</NoteTitle>

Only to the next one. A subscription can start at most one version past the current catalogue version - the version the next change will carry. A `sinceVersion` further ahead is refused with the `AHEAD_OF_CATALOG` reason, because it can't be told apart from a position recorded on a catalogue that has been replaced since - see [resuming a catalogue subscription](#resuming-a-catalogue-subscription).

</Note>

<Note type="question">

<NoteTitle toggles="true">

##### How to properly close and release resources?

</NoteTitle>

If your subscriber class implements the [AutoCloseable](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/AutoCloseable.html) interface, you can rely on the evitaDB (client) instance to automatically close it when the client instance is closed. Close will be automatically called when the subscription is cancelled or when the client instance is closed.

</Note>

</LS>
</LS>

<LS to="g">

The catalogue-level capture stream provides access to
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCatalogCapture.java</SourceClass>
instances representing the changes made to the catalogue.

Catalogue capture events are represented by <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCatalogCapture.java</SourceClass> instances that contain the following information:

<dl>
  <dt>UUID `catalogId`</dt>
  <dd>
    The identity of the catalogue incarnation that produced the capture. Store it together with `version` and `index` as the resume position - see [resuming a catalogue subscription](#resuming-a-catalogue-subscription).
  </dd>
  <dt>long `version`</dt>
  <dd>
    The version of the catalogue where the mutation occurs.
  </dd>
  <dt>int `index`</dt>
  <dd>
    The index of the mutation within the same transaction. Index `0` is always infrastructure mutations of type <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/transaction/TransactionMutation.java</SourceClass>.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/CaptureArea.java</SourceClass> `area`</dt>
  <dd>
    The area of the operation that was performed:
    <ul>
        <li>`SCHEMA` - changes in the schema are captured</li>
        <li>`DATA` - changes in the data are captured</li>
        <li>`INFRASTRUCTURE` - infrastructural mutations that are neither schema nor data</li>
    </ul>
  </dd>
  <dt>String `entityType` (optional)</dt>
  <dd>
    The name of the entity type that was affected by the operation. This field is null when the operation is executed on the catalog schema itself.
  </dd>
  <dt>Integer `entityPrimaryKey` (optional)</dt>
  <dd>
    The primary key of the entity that was affected by the operation. Only present for data area operations.
  </dd>
  <dt>`operation`</dt>
  <dd>
    Classification of the mutation defined by enumeration:
    <ul>
        <li>`UPSERT` - Create or update operation. If there was data with such identity before, it was updated. If not, it was created.</li>
        <li>`REMOVE` - Remove operation - i.e. there was data with such identity before, and it was removed.</li>
        <li>`TRANSACTION` - Delimiting operation signaling the beginning of a transaction.</li>
    </ul>
  </dd>
  <dt>`CatalogBoundMutationUnion` `body` (optional)</dt>
  <dd>
    Optional body of the operation when it is requested by the requested <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCaptureContent.java</SourceClass>.
  </dd>
</dl>

There are several ways to access the catalogue change capture stream, each with a slightly different purpose:

### System API

The GraphQL system API exposes the `onCatalogChange`/`onCatalogChangeUntyped` subscription, which allows you to subscribe
to the catalogue change capture stream of any catalogue with fully custom filtering criteria.

This is useful if you need to react to **all** the changes (transactional, data, schema) in a catalogue.

The subscription accepts the following parameters:

<dl>
  <dt>String `catalogName`</dt>
  <dd>
    The name of the catalogue to subscribe to.
  </dd>
  <dt>UUID `catalogId` (optional)</dt>
  <dd>
    The identity of the catalogue incarnation the starting point was recorded on - the `catalogId` of the last processed capture. When it differs from the identity of the catalogue the subscription is opened for, the subscription is refused rather than served from an unrelated version sequence. See [resuming a catalogue subscription](#resuming-a-catalogue-subscription).
  </dd>
  <dt>long `sinceVersion` (optional)</dt>
  <dd>
    The catalogue version (inclusive) from which you want to start receiving changes. If not specified, the change stream will start from the next version of the catalogue (i.e. the changes made to the catalogue in the future). A version more than one past the current catalogue version is refused.
  </dd>
  <dt>int `sinceIndex` (optional)</dt>
  <dd>
    The index of the mutation within the same transaction from which you want to start receiving changes. If not specified, the change stream will start from the first mutation of the specified version. The index allows you to precisely specify the starting point in case you have already processed some mutations of the specified version.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCatalogCaptureCriteria.java</SourceClass>[] `criteria` (optional)</dt>
  <dd>
    Array of criteria that specify which changes you are interested in. If not specified, all changes are captured. If multiple criteria are specified, matching any of them is sufficient (OR logic). Each criterion consists of:
    <ul>
        <li>`area` - the capture area (<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/CaptureArea.java</SourceClass>)</li>
        <li>`site` - the capture site (<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/CaptureSite.java</SourceClass>) providing fine-grained filtering</li>
    </ul>
  </dd>
</dl>

#### Capture areas and sites

Catalogue CDC distinguishes between three different **capture areas** that correspond to different types of operations:

##### Schema capture area

The schema capture area tracks changes to the catalogue schema and entity schemas. This includes operations like:

- Creating, updating, or removing entity schemas
- Modifying entity attributes, references, and associated data definitions
- Changing catalogue-level schema settings

The schema area uses <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/SchemaSite.java</SourceClass> for filtering, which allows you to specify:

<dl>
  <dt>String `entityType` (optional)</dt>
  <dd>
    Filter by specific entity type name. If not specified, changes to all entity types are captured.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/Operation.java</SourceClass>[] `operation` (optional)</dt>
  <dd>
    Filter by operation type. If not specified, all operations are captured. Possible values:
    <ul>
      <li>`UPSERT` - Create or update operation</li>
      <li>`REMOVE` - Remove operation</li>
    </ul>
  </dd>
  <dt><SourceClass>evita_common/src/main/java/io/evitadb/dataType/ContainerType.java</SourceClass>[] `containerType` (optional)</dt>
  <dd>
    Filter by container type. If not specified, changes to all container types are captured. Possible values:
    <ul>
      <li>`CATALOG` - Catalogue-level schema changes</li>
      <li>`ENTITY` - Entity schema changes</li>
      <li>`ATTRIBUTE` - Attribute schema changes</li>
      <li>`ASSOCIATED_DATA` - Associated data schema changes</li>
      <li>`PRICE` - Price schema changes</li>
      <li>`REFERENCE` - Reference schema changes</li>
    </ul>
  </dd>
</dl>

##### Data capture area

The data capture area tracks changes to entity data within the catalogue. This includes operations like:

- Creating, updating, or removing entities
- Modifying entity attributes, references, and associated data values
- Updating prices and hierarchical placement

The data area uses <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/DataSite.java</SourceClass> for filtering, which allows you to specify:

<dl>
  <dt>String `entityType` (optional)</dt>
  <dd>
    Filter by specific entity type name. If not specified, changes to all entity types are captured.
  </dd>
  <dt>Integer `entityPrimaryKey` (optional)</dt>
  <dd>
    Filter by specific entity primary key. If not specified, changes to all entities are captured.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/Operation.java</SourceClass>[] `operation` (optional)</dt>
  <dd>
    Filter by operation type. If not specified, all operations are captured. Possible values:
    <ul>
      <li>`UPSERT` - Create or update operation</li>
      <li>`REMOVE` - Remove operation</li>
    </ul>
  </dd>
  <dt><SourceClass>evita_common/src/main/java/io/evitadb/dataType/ContainerType.java</SourceClass>[] `containerType` (optional)</dt>
  <dd>
    Filter by container type. If not specified, changes to all container types are captured. Possible values:
    <ul>
      <li>`ENTITY` - Entity-level changes</li>
      <li>`ATTRIBUTE` - Attribute value changes</li>
      <li>`ASSOCIATED_DATA` - Associated data value changes</li>
      <li>`PRICE` - Price changes</li>
      <li>`REFERENCE` - Reference changes</li>
    </ul>
  </dd>
  <dt>String[] `containerName` (optional)</dt>
  <dd>
    Filter by specific container name (e.g., specific attribute name like `name`, `code`). If not specified, changes to all containers are captured.
  </dd>
</dl>

##### Infrastructure capture area

The infrastructure capture area tracks transaction-related and other infrastructural mutations that don't fit into schema or data categories. This includes:

- Transaction delimiting operations
- System-level operations

The infrastructure area does not use any capture site for filtering — currently, it captures all infrastructure mutations represented by <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/transaction/TransactionMutation.java</SourceClass>.

<dl>
  <dt>No filtering parameters</dt>
  <dd>
    Infrastructure area captures all transaction and system-level mutations without any filtering options. To capture infrastructure mutations, specify `CaptureArea.INFRASTRUCTURE` in your criteria without a capture site.
  </dd>
</dl>

This area exists separately because transaction boundaries and system operations are orthogonal to both schema and data changes, and clients may need to track transaction boundaries independently for proper event grouping and consistency guarantees.

#### How to set up a new catalogue change capture in system API

The setup is quite straightforward: define one subscription with the desired parameters and subscribe to the stream
via the WebSocket protocol. The WebSocket stream will then send the change events to the client based on the defined
output.

Example of retrieving catalogue change history in the GraphQL system API:

<SourceCodeTabs langSpecificTabOnly ignoreTest>

[Setting up a minimal catalog change capture](/documentation/user/en/use/api/example/catalog-change-capture-graphql.graphql)

</SourceCodeTabs>

You can also find additional helpful examples below:

<Note type="info">

<NoteTitle toggles="true">

##### Retrieving transaction delimiters and changes for all entities of a specific type

</NoteTitle>

This subscription will deliver all transaction delimiters and all changes made to entities of type `Product` starting from
the next version of the catalogue.

<SourceCodeTabs langSpecificTabOnly ignoreTest>

[Requesting entity level changes in transaction blocks](/documentation/user/en/use/api/example/capture-entity-mutations-with-transaction-graphql.graphql)

</SourceCodeTabs>

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Retrieving changes for attribute with name `quantityOnStock` of particular entity of type `Product`

</NoteTitle>

Following subscription will deliver all changes made to attribute `quantityOnStock` of entity type `Product` with primary
key `745` starting from the next version of the catalogue.

<SourceCodeTabs langSpecificTabOnly ignoreTest>

[Requesting entity level changes](/documentation/user/en/use/api/example/capture-attribute-mutation-graphql.graphql)

</SourceCodeTabs>

</Note>

### Catalogue data API

If you don't need the fully-featured system API's catalogue CDC subscriptions, the GraphQL data API exposes two simplified subscriptions:

The first is the `onDataChange`/`onDataChangeUntyped` subscription that allows you to subscribe to the _data_ change capture stream
of the entire API-specified catalogue (with all entity collections).

This is useful if you only need to react to data changes and _nothing more_. If so, this subscription provides a simpler interface
with a smaller set of mutations to worry about.

The subscription accepts the following parameters:

<dl>
  <dt>UUID `catalogId` (optional)</dt>
  <dd>
    The identity of the catalogue incarnation the starting point was recorded on - the `catalogId` of the last processed capture. When it differs from the identity of the catalogue the subscription is opened for, the subscription is refused rather than served from an unrelated version sequence. See [resuming a catalogue subscription](#resuming-a-catalogue-subscription).
  </dd>
  <dt>long `sinceVersion` (optional)</dt>
  <dd>
    The catalogue version (inclusive) from which you want to start receiving changes. If not specified, the change stream will start from the next version of the catalogue (i.e. the changes made to the catalogue in the future). A version more than one past the current catalogue version is refused.
  </dd>
  <dt>int `sinceIndex` (optional)</dt>
  <dd>
    The index of the mutation within the same transaction from which you want to start receiving changes. If not specified, the change stream will start from the first mutation of the specified version. The index allows you to precisely specify the starting point in case you have already processed some mutations of the specified version.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/Operation.java</SourceClass>[] `operation` (optional)</dt>
  <dd>
    Filter by operation type. If not specified, all operations are captured. Possible values:
    <ul>
      <li>`UPSERT` - Create or update operation</li>
      <li>`REMOVE` - Remove operation</li>
    </ul>
  </dd>
  <dt><SourceClass>evita_common/src/main/java/io/evitadb/dataType/ContainerType.java</SourceClass>[] `containerType` (optional)</dt>
  <dd>
    Filter by container type. If not specified, changes to all container types are captured. Possible values:
    <ul>
      <li>`CATALOG` - Catalogue-level schema changes</li>
      <li>`ENTITY` - Entity schema changes</li>
      <li>`ATTRIBUTE` - Attribute schema changes</li>
      <li>`ASSOCIATED_DATA` - Associated data schema changes</li>
      <li>`PRICE` - Price schema changes</li>
      <li>`REFERENCE` - Reference schema changes</li>
    </ul>
  </dd>
  <dt>String[] `containerName` (optional)</dt>
  <dd>
    Filter by specific container name (e.g., specific attribute name like `name`, `code`). If not specified, changes to all containers are captured.
  </dd>
</dl>

The second is the `on{entityType}DataChange`/`on{entityType}DataChangeUntyped` subscription that allows you to subscribe 
to the _data_ change capture stream of a _specific_ entity collection within the API-specified catalogue.

This is useful if you need to react to data changes of a _specific entity collection_ only and _nothing more_. If so, 
this subscription provides a simpler interface with a smaller set of mutations to worry about.

The subscription accepts the following parameters:

<dl>
  <dt>Integer `entityPrimaryKey` (optional)</dt>
  <dd>
    Filter by specific entity primary key. If not specified, changes to all entities are captured.
  </dd>
  <dt>UUID `catalogId` (optional)</dt>
  <dd>
    The identity of the catalogue incarnation the starting point was recorded on - the `catalogId` of the last processed capture. When it differs from the identity of the catalogue the subscription is opened for, the subscription is refused rather than served from an unrelated version sequence. See [resuming a catalogue subscription](#resuming-a-catalogue-subscription).
  </dd>
  <dt>long `sinceVersion` (optional)</dt>
  <dd>
    The catalogue version (inclusive) from which you want to start receiving changes. If not specified, the change stream will start from the next version of the catalogue (i.e. the changes made to the catalogue in the future). A version more than one past the current catalogue version is refused.
  </dd>
  <dt>int `sinceIndex` (optional)</dt>
  <dd>
    The index of the mutation within the same transaction from which you want to start receiving changes. If not specified, the change stream will start from the first mutation of the specified version. The index allows you to precisely specify the starting point in case you have already processed some mutations of the specified version.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/Operation.java</SourceClass>[] `operation` (optional)</dt>
  <dd>
    Filter by operation type. If not specified, all operations are captured. Possible values:
    <ul>
      <li>`UPSERT` - Create or update operation</li>
      <li>`REMOVE` - Remove operation</li>
    </ul>
  </dd>
  <dt><SourceClass>evita_common/src/main/java/io/evitadb/dataType/ContainerType.java</SourceClass>[] `containerType` (optional)</dt>
  <dd>
    Filter by container type. If not specified, changes to all container types are captured. Possible values:
    <ul>
      <li>`CATALOG` - Catalogue-level schema changes</li>
      <li>`ENTITY` - Entity schema changes</li>
      <li>`ATTRIBUTE` - Attribute schema changes</li>
      <li>`ASSOCIATED_DATA` - Associated data schema changes</li>
      <li>`PRICE` - Price schema changes</li>
      <li>`REFERENCE` - Reference schema changes</li>
    </ul>
  </dd>
  <dt>String[] `containerName` (optional)</dt>
  <dd>
    Filter by specific container name (e.g., specific attribute name like `name`, `code`). If not specified, changes to all containers are captured.
  </dd>
</dl>

#### How to set up a new catalogue change capture in catalogue data API

The setup is quite straightforward: define one subscription with the desired parameters and subscribe to the stream
via the WebSocket protocol. The WebSocket stream will then send the change events to the client based on the defined
output.

Example of retrieving catalogue change history in the GraphQL catalogue data API:

<SourceCodeTabs langSpecificTabOnly ignoreTest>

[Setting up a minimal catalog change capture](/documentation/user/en/use/api/example/catalog-change-capture-data-api.graphql)

</SourceCodeTabs>

You can also find additional helpful examples below:

<Note type="info">

<NoteTitle toggles="true">

##### Retrieving changes for attribute with name `quantityOnStock` of particular entity of type `Product`

</NoteTitle>

Following subscription will deliver all changes made to attribute `quantityOnStock` of entity type `Product` with primary
key `745` starting from the next version of the catalogue.

<SourceCodeTabs langSpecificTabOnly ignoreTest>

[Requesting entity level changes](/documentation/user/en/use/api/example/capture-attribute-mutation-data-api.graphql)

</SourceCodeTabs>

</Note>

### Catalogue schema API

If you don't need the fully-featured system API's catalogue CDC subscriptions, the GraphQL schema API exposes two simplified subscriptions:

The first is the `onSchemaChange`/`onSchemaChangeUntyped` subscription that allows you to subscribe to the _schema_ change capture stream
of the entire API-specified catalogue (with all entity collections).

This is useful if you only need to react to schema changes and _nothing more_. If so, this subscription provides a simpler interface
with a smaller set of mutations to worry about.

The subscription accepts the following parameters:

<dl>
  <dt>UUID `catalogId` (optional)</dt>
  <dd>
    The identity of the catalogue incarnation the starting point was recorded on - the `catalogId` of the last processed capture. When it differs from the identity of the catalogue the subscription is opened for, the subscription is refused rather than served from an unrelated version sequence. See [resuming a catalogue subscription](#resuming-a-catalogue-subscription).
  </dd>
  <dt>long `sinceVersion` (optional)</dt>
  <dd>
    The catalogue version (inclusive) from which you want to start receiving changes. If not specified, the change stream will start from the next version of the catalogue (i.e. the changes made to the catalogue in the future). A version more than one past the current catalogue version is refused.
  </dd>
  <dt>int `sinceIndex` (optional)</dt>
  <dd>
    The index of the mutation within the same transaction from which you want to start receiving changes. If not specified, the change stream will start from the first mutation of the specified version. The index allows you to precisely specify the starting point in case you have already processed some mutations of the specified version.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/Operation.java</SourceClass>[] `operation` (optional)</dt>
  <dd>
    Filter by operation type. If not specified, all operations are captured. Possible values:
    <ul>
      <li>`UPSERT` - Create or update operation</li>
      <li>`REMOVE` - Remove operation</li>
    </ul>
  </dd>
  <dt><SourceClass>evita_common/src/main/java/io/evitadb/dataType/ContainerType.java</SourceClass>[] `containerType` (optional)</dt>
  <dd>
    Filter by container type. If not specified, changes to all container types are captured. Possible values:
    <ul>
      <li>`CATALOG` - Catalogue-level schema changes</li>
      <li>`ENTITY` - Entity schema changes</li>
      <li>`ATTRIBUTE` - Attribute schema changes</li>
      <li>`ASSOCIATED_DATA` - Associated data schema changes</li>
      <li>`PRICE` - Price schema changes</li>
      <li>`REFERENCE` - Reference schema changes</li>
    </ul>
  </dd>
</dl>


The second is the `on{entityType}SchemaChange`/`on{entityType}SchemaChangeUntyped` subscription that allows you to subscribe
to the _schema_ change capture stream of a _specific_ entity collection within the API-specified catalogue.

This is useful if you need to react to schema changes of a _specific entity collection_ only and _nothing more_. If so,
this subscription provides a simpler interface with a smaller set of mutations to worry about.

The subscription accepts the following parameters:

<dl>
  <dt>UUID `catalogId` (optional)</dt>
  <dd>
    The identity of the catalogue incarnation the starting point was recorded on - the `catalogId` of the last processed capture. When it differs from the identity of the catalogue the subscription is opened for, the subscription is refused rather than served from an unrelated version sequence. See [resuming a catalogue subscription](#resuming-a-catalogue-subscription).
  </dd>
  <dt>long `sinceVersion` (optional)</dt>
  <dd>
    The catalogue version (inclusive) from which you want to start receiving changes. If not specified, the change stream will start from the next version of the catalogue (i.e. the changes made to the catalogue in the future). A version more than one past the current catalogue version is refused.
  </dd>
  <dt>int `sinceIndex` (optional)</dt>
  <dd>
    The index of the mutation within the same transaction from which you want to start receiving changes. If not specified, the change stream will start from the first mutation of the specified version. The index allows you to precisely specify the starting point in case you have already processed some mutations of the specified version.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/Operation.java</SourceClass>[] `operation` (optional)</dt>
  <dd>
    Filter by operation type. If not specified, all operations are captured. Possible values:
    <ul>
      <li>`UPSERT` - Create or update operation</li>
      <li>`REMOVE` - Remove operation</li>
    </ul>
  </dd>
  <dt><SourceClass>evita_common/src/main/java/io/evitadb/dataType/ContainerType.java</SourceClass>[] `containerType` (optional)</dt>
  <dd>
    Filter by container type. If not specified, changes to all container types are captured. Possible values:
    <ul>
      <li>`CATALOG` - Catalogue-level schema changes</li>
      <li>`ENTITY` - Entity schema changes</li>
      <li>`ATTRIBUTE` - Attribute schema changes</li>
      <li>`ASSOCIATED_DATA` - Associated data schema changes</li>
      <li>`PRICE` - Price schema changes</li>
      <li>`REFERENCE` - Reference schema changes</li>
    </ul>
  </dd>
</dl>

#### How to set up a new catalogue change capture in catalogue schema API

The setup is quite straightforward: define one subscription with the desired parameters and subscribe to the stream
via the WebSocket protocol. The WebSocket stream will then send the change events to the client based on the defined
output.

Example of retrieving catalogue change history in the GraphQL catalogue schema API:

<SourceCodeTabs langSpecificTabOnly ignoreTest>

[Setting up a minimal catalog change capture](/documentation/user/en/use/api/example/catalog-change-capture-schema-api.graphql)

</SourceCodeTabs>

You can also find additional helpful examples below:

<Note type="info">

<NoteTitle toggles="true">

##### Retrieving changes for attributes of particular entity of type `Product`

</NoteTitle>

Following subscription will deliver all schema changes made to attributes of entity type `Product` starting from the
next version of the catalogue.

<SourceCodeTabs langSpecificTabOnly ignoreTest>

[Requesting entity level changes](/documentation/user/en/use/api/example/capture-attribute-mutation-schema-api.graphql)

</SourceCodeTabs>

</Note>

</LS>

</LS>

<LS to="c">
Subscribing to CDC is not supported in C# client yet.
</LS>