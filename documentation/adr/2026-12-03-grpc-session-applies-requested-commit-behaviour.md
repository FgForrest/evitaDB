---
title: A gRPC session applies the commit behaviour it requests; a warming-up session echoes the default
date: 2026-12-03
updated: 2026-12-03 10:57
status: accepted
kind: fix
issues: [2132, 2153]
prs: [2141, 2156]
areas:
  - evita_external_api/evita_external_api_grpc/server/src/main/java/io/evitadb/externalApi/grpc/services
  - evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver
  - evita_external_api/evita_external_api_grpc/shared/src/main/resources/META-INF/io/evitadb/externalApi/grpc
supersedes: []
superseded-by: []
relates:
  - 2026-09-06-go-live-session-drain
---

# A gRPC session applies the commit behaviour it requests; a warming-up session echoes the default

The commit behaviour a gRPC client requests when it opens a session (`GrpcEvitaSessionRequest.commitBehavior`) is now
applied by the server, and the Java client keeps the behaviour it requested. The field has proto3 presence
(`optional`), so an explicit `WAIT_FOR_CONFLICT_RESOLUTION` - the enum's zero value - is told apart from an absent
field, which gets the server default `WAIT_FOR_CHANGES_VISIBLE`. The session response echoes the applied behaviour,
except for a session of a warming-up catalog: that one is always answered with `WAIT_FOR_CHANGES_VISIBLE`, while the
server still applies what was requested.

## Why

Before, the server ignored the field and created every session with the engine default, and the Java client adopted
the echo. Every implicit `close()` and every synchronous `EvitaClient#updateCatalog(..., commitBehaviour, ...)` waited
for visibility whatever the caller asked for.

Two constraints made the warming-up case non-obvious:

- **Released clients adopt the echo.** A 2026.2 Java client that opened a session with `WAIT_FOR_WAL_PERSISTENCE` and
  received that echo would wait forever after `goLiveAndClose()`: its go-live handling completes only the visibility
  milestone, and the implicit close then waits for the WAL milestone. Released clients cannot be changed, so the echo
  for a warming-up session has to stay `WAIT_FOR_CHANGES_VISIBLE`.
- **The applied behaviour decides when the warm-up slot is freed.** A warming-up catalog admits a single session. The
  termination callback that frees that slot runs at the session's commit behaviour, before that milestone completes
  (`CommitProgressRecord#complete`). If the server applied the default while the client waited for an earlier
  milestone, the client's close could return while the slot was still held, and its next import session failed with
  `ConcurrentInitializationException`.

### Previous state

The first fix (#2141) applied the requested behaviour only for a catalog that was not warming up; a warming-up session
got and echoed the default. That kept released clients safe but left the slot window above for the current client,
which keeps its requested behaviour locally.

## Options considered

### Option A - apply the requested behaviour, echo the default for a warming-up session (chosen)

`EvitaService#createSessionAndBuildResponse` always applies the request and decides the echo from the created
session's catalog state.

- **Pros:** the termination callback runs at the milestone the client waits for, exactly as for an embedded close; no
  engine change; released clients see the same echo as before.
- **Cons:** for a warming-up session the echo and the applied behaviour differ, which a raw gRPC client has to know
  (documented in the proto).

### Option B - apply and echo the default for a warming-up session (declined, shipped first in #2141)

- **Pros:** the echo always matches the applied behaviour.
- **Cons:** the current client waiting for an earlier milestone could see its close finish while the warm-up slot
  was still held.
- **Rejected because:** it reproduced the `ConcurrentInitializationException` window
  (`EvitaClientCommitBehaviorTest$SessionClose#shouldReleaseWarmUpSlotBeforeWalMilestone`, red on that version).

### Option C - free the warm-up slot in the engine right after the flush, before any milestone (declined)

Two variants were implemented and reviewed: moving the session's termination stage to the first milestone, and
deregistering the session from its `SessionRegistry` right after a successful flush.

- **Pros:** the slot is free at every milestone, for every client and for embedded observers of an earlier milestone.
- **Cons:** the termination callback does more than free the slot.
- **Rejected because:** moving the termination stage runs the lifecycle hook, traffic finalization and schema
  notification before every milestone, so a hook waiting for a later milestone of the same session deadlocks.
  Deregistering early lets a catalog rename or replace see the session gone while its close bookkeeping, schema
  notification and traffic finalization have not run yet: a successfully flushed close could report failure, announce
  a later session's schema change, or lose its traffic record. Revisit only together with a redesign that separates
  the warm-up admission slot from session registration.

## Decision

**Chosen: Option A.** It frees the slot at the milestone each client actually waits for, by the same ordering the
engine already uses for embedded closes, and it leaves the released-client echo untouched. Option C would win only if
the warm-up slot became independent of the session's registry entry.

## Key technical details

- `EvitaService#createSessionAndBuildResponse` - applies `request.hasCommitBehavior()`, echoes the default for a
  warming-up session; an unrecognized enum number is refused with `INVALID_ARGUMENT`.
- `EvitaClient#createSession` keeps the requested behaviour instead of the echo, also against older servers.
- `EvitaClientSession#goLiveAndCloseWithProgress` completes all three milestones with the go-live versions, so the
  implicit close of a session created with an early behaviour does not wait after go-live.
- A close of a session the server closed itself (go-live, rename, replace, close drain) answers `UNAUTHENTICATED` on
  both close RPCs; the client fails the close with `InstanceTerminatedException`.
- The server close RPCs take the termination stage from the session's own behaviour
  (`EvitaSession#closeNowWithProgress`); the request's behaviour only selects which milestone the RPC answers.

## Verification

- `EvitaClientCommitBehaviorTest` (20 tests): explicit conflict-resolution and WAL behaviours honoured and echoed, the
  wire encoding of an explicit versus absent field, refusal of an unknown value, the per-phase implicit close, the
  implicit close after go-live for both early behaviours, the warming-up echo
  (`shouldApplyRequestedBehaviorButEchoChangesVisibleWhenCatalogIsWarmingUp`) and the slot ordering
  (`shouldReleaseWarmUpSlotBeforeWalMilestone`, a dedicated server with one transaction worker that holds the flush
  until the service has attached its progress listeners).
- Neighbouring tests of the follow-up: 47 functional classes, 663 tests, and 5 long-running classes (go-live and
  session drain timeouts, warm-up admission), 8 tests, all green.

## Consequences & open follow-ups

- An explicit early close (`closeNow(WAIT_FOR_WAL_PERSISTENCE)`) of a session created with the default behaviour still
  frees the warm-up slot only at visibility, because the close RPC uses the session's behaviour as the termination
  stage. Ask for the early behaviour when creating the session.
- An embedded observer of a milestone earlier than the one the close waits for can still see the slot held.
- Client close-path cases left open by #2141 are tracked in #2145 (eviction through the same client, an old server's
  empty response, progress after `closeNow`, cancelling `closeNow`'s future).
- A client shutdown drain (closing open sessions on `EvitaClient#close()` with visibility) was implemented and
  reverted in #2141: it introduced competing close RPCs, a termination callback waiting on its own stream, and
  `closeNow(WAIT_FOR_WAL_PERSISTENCE)` waiting for the RPC end. Client shutdown therefore closes each session with its
  own behaviour, and a session created with an early behaviour may lose later progress events.

## Related work

- [2026-09-06-go-live-session-drain](2026-09-06-go-live-session-drain.md) - the go-live drain that force-closes
  warming-up sessions; its forced closes are what the `UNAUTHENTICATED` close answer reports.

## Timeline

- **2026-12-01** - #2132 reported; #2141 opened
- **2026-12-02** - #2141 merged; the warm-up slot follow-up found in its last review and fixed in PR #2156
