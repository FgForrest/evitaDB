---
paths:
  - "documentation/user/**"
---

# Documentation Workflow

## Document the feature, not every edge case

User documentation explains what a feature does and how to use it. It is not a list of every case the
implementation guards against: each such note makes the page longer and hides the few warnings a reader really
needs.

- **Leave out what the API refuses.** A name conflict, an invalid combination or a forbidden type that the API
  rejects with a self-explaining error teaches the reader at the moment it matters. Repeating it in prose adds
  nothing.
- **Leave out rare corner cases** - operations few users perform, on a state they rarely have. They belong in the
  JavaDoc, the error message or the server log warning, where the reader who actually hits them sees them.
- **Document a limitation only when it silently gives a wrong or surprising result in a common workflow.** State
  it once, with the workaround. Renaming an attribute that already holds data is such a case: the rename is
  accepted, but the stored values stay under the old name.
- **A bug fix usually changes no documentation.** The documentation already describes the correct behaviour.
  Describe the current state only, never how it behaved before the fix.

The note blocks follow the same line:

- `<Note type="info">` carries important side information or education - background that helps the reader
  understand the feature, not a list of its guards.
- `<Note type="warning">` describes a caveat or an expected, common pitfall the developer or user should be aware
  of. A rare corner case or a refusal the API reports itself is not a warning.

This applies to what you write; it is not a mandate to rewrite existing pages.

## Maintain the Czech translation

English user documentation in `documentation/user/en/` is the source of truth. The Czech translation in
`documentation/user/cs/` combines machine translation with editorial review. Preserve reviewed wording when
making small corrections. A later translation can replace edits in a changed section.

- For new pages and substantial rewrites, commit the English source first. Run `tools/translate.sh` from the
  repository root when a Czech sync is wanted. It uses [Comenius](https://github.com/FgForrest/comenius-maven-plugin)
  and requires `OPENAI_API_KEY`. It processes all stale pages. Review the complete diff, including changes
  outside the page you started with.
- For a small English change, update the corresponding Czech passages by hand. Compare the English file at
  the Czech front matter's `commit` with the full current English file. Only after accounting for every
  change, set `commit` to the latest committed revision of that English file, obtained with
  `git log -1 --format=%H -- documentation/user/en/<path>.md`. Leave it unchanged for a partial sync.
- For Czech-only corrections to meaning, grammar, terminology, links or markup, edit the affected passages
  directly and keep `commit` unchanged. Report recurring translation defects to Comenius with a reproducer.

### Verify links and markup

Run `mvn -N comenius:run -Dcomenius.action=check` after committing documentation changes. Comenius checks
both languages, including anchors, and reports uncommitted documentation files. Review any proposed link
repairs against the intended headings, especially after renaming or moving sections.

Prefer relative Markdown links between documentation pages. In Czech, use the fragment of the Czech heading.
An absolute link to `/documentation/user/en/…` can pass the check against the English file while the website
opens the Czech page with the original fragment. For localized routes and HTML links, verify the destination
on the rendered site. After translation, check that `<Term>` definitions and `<LS>` language selectors still
work. Use the `name` attribute to map inflected Czech terms to their dictionary forms.

### A rejected file is a tool bug, not a hand-fix case

Comenius validates each translation against the structure of its source and **throws away** one whose
blank-line or heading count drifted, reporting `Translation failed for <file>: blank line count changed
(N -> M)`. This is a different situation from the mistranslation above, and it has a different answer.

The cause observed so far is the model normalizing blank lines the source carries — dropping the trailing
blank line of a chunk, or collapsing a doubled blank line. Both are deterministic: the same file fails
with byte-identical numbers on every run, and the plugin's own repair pass (`after-repair.md`) leaves
blank lines untouched. **Do not spend a second run on it, and do not edit the English source to appease
the validator** — a blank line the source legitimately carries is not a defect, and the file is the
source of truth for every other consumer.

A hand-fix is usually not even possible: for a chunked file only the failed unit is preserved under
`target/comenius-failures/<locale>/<file>/<unit>/`, so the rest of the translation is gone and the Czech
page cannot be assembled. The correct response is to leave that page one revision behind, say so
explicitly in the commit message, and report the plugin bug — the mojo exposes no strictness or
tolerance parameter to work around it.

`tools/translate.sh` exits non-zero and names the rejected files when this happens; the plugin itself
ends the build successfully, so never read a green Maven run as a complete sync.
