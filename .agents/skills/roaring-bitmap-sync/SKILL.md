---
name: roaring-bitmap-sync
description: "Replay upstream RoaringBitmap changes onto the vendored evita_roaring_bitmap module. Walks upstream/master since the recorded base, triages each commit against the vendored subset, incorporates relevant fixes, and updates the sync ledger. Invoke when checking for or applying upstream RoaringBitmap updates."
---

Open the [project runbook](../../../.claude/skills/roaring-bitmap-sync/SKILL.md) before starting.
Follow its procedure and resolve its references relative to the runbook.
