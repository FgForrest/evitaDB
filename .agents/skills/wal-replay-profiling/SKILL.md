---
name: wal-replay-profiling
description: "Measure evitaDB write-path (commit/transaction) performance by replaying a real production catalog's Write-Ahead Log against an embedded instance via the WalReplayBenchmark JMH harness, with async-profiler (alloc/cpu) or JMH `-prof gc`. Invoke when profiling commit latency, allocation, or GC behavior on the write path, when a production WAL export needs re-measuring, or when a profiling run produced a suspicious/empty/inconsistent result (zero-byte collapsed dump, contended-box numbers, cross-round contradiction)."
---

Use this workflow only when the user explicitly requests it.

Open the [project runbook](../../../.claude/skills/wal-replay-profiling/SKILL.md) before starting.
Follow its procedure and resolve its references relative to the runbook.
