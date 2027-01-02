---
title: Bound the shutdown wait and retain storage until workers terminate
date: 2027-01-02
updated: 2027-01-02 14:16
status: proposed
kind: feature
issues: []
prs: []
areas: [evita_engine, evita_server, evita_api]
supersedes: []
superseded-by: []
relates: [2026-11-06-catalog-handover-waits-for-commit-pipeline]
---

# Bound the shutdown wait and retain storage until workers terminate

An embedded engine reports one shutdown outcome within its configured budget. Cleanup can outlive a timeout.
A caller can wait separately for successful cleanup before reopening storage.

## Why

Previously, only the last executor waits had a timeout. Lock acquisition, accepted handovers, session callbacks
and catalog termination could consume unlimited time before those waits began. The engine released its folder
lock before worker termination and never checked that forced interruption had worked.

## Options considered

- Giving each step a timeout makes local waits simple, but the delays accumulate. A synchronous callback can
  still block before any timed wait begins.
- Releasing the folder lock at expiry lets another instance open the same directory while a worker can still
  write to it. Java interruption cannot establish exclusive ownership.
- An independent observer can report the missed deadline even if cleanup cannot progress. It costs two temporary
  platform threads and requires callers to distinguish timeout from actual termination.

## Decision

Use an independent observer and coordinator. Both the observer and the initiating synchronous caller measure
one budget with the monotonic clock. The observer publishes a stable result including the phase reached.
A separate completion signal tracks eventual cleanup. Repeated close calls and calls from termination callbacks
return immediately so a callback can unwind before the coordinator waits for it.

Preserve accepted handovers and catalog publication boundaries. Clear the catalog state before waiting for
remaining operators to compensate. Once those operations drain, workers have until three quarters of the budget
to finish voluntarily. Interrupt remaining workers and verify termination before releasing the storage lock.
The standalone hook limits external API shutdown to half its budget and waits only the remaining time for
the engine and logging.

## Verification

The engine hook tests hold a session callback, queue a rename behind occupied workers and keep a worker alive
through interruption. They check the phase reported at expiry, storage ownership and eventual reopening.

## Consequences & open follow-ups

A permanently blocked writer can retain the folder lock indefinitely. Hosts needing a hard process exit deadline
must supervise the JVM externally. A successful engine shutdown describes cleanup and does not change catalog
publication guarantees. JVM pauses and thread scheduling can delay delivery of any in-process signal.
