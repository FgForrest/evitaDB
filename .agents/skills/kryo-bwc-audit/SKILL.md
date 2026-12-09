---
name: kryo-bwc-audit
description: "Audit Kryo persistence backward compatibility before releasing a SNAPSHOT. Finds every class serialized through SerialVersionBasedSerializer whose on-disk format changed since the previous released version, and verifies each has its serialVersionUID bumped exactly once with a matching backward-compatible (BWC) reader registered in every Kryo configurer that registers it. Invoke when preparing a release, after adding/removing a persisted field, or when asked to check that stored catalogs / WAL data will still load."
---

Open the [project runbook](../../../.claude/skills/kryo-bwc-audit/SKILL.md) before starting.
Follow its procedure and resolve its references relative to the runbook.
