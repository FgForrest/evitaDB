---
name: warmup-reindex-benchmark
description: "Measure how long a full catalog reindex-and-publish takes — re-upsert every entity of a real production catalog into a fresh catalog in WARM_UP mode through the gRPC driver, then transition it to ALIVE via goLive. Reports load wall-clock, per-collection and per-upsert latency distributions, and the goLive transition separately. Invoke when asked how long publishing a dataset takes, when verifying a full reindex still completes after write-path or driver changes, when comparing ingestion throughput between two builds, or when profiling the server-side write path under a realistic bulk load."
---

Use this workflow only when the user explicitly requests it.

Open the [project runbook](../../../.claude/skills/warmup-reindex-benchmark/SKILL.md) before starting.
Follow its procedure and resolve its references relative to the runbook.
