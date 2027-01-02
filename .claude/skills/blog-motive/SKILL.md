---
name: blog-motive
description: Use when an evitaDB blog post under documentation/blog needs its header image - the `motive:` front-matter image, a cover, hero or teaser picture - or when someone asks for motive alternatives, "motiv k článku" or a new pixel-art illustration for a post.
---

# Blog motive

## Overview

Every post in `documentation/blog/en/` carries a `motive:` image. They form one series: detailed 16-bit pixel art,
night or dim light, navy/indigo/violet with a few warm amber accents, one funny visual metaphor for the post's
topic. New motives come from Codex's built-in `image_gen` tool, four alternatives at once, and the post author
picks one.

## What a motive is on disk

| File | What |
|---|---|
| `en/assets/images/<name>.full.png` | the original, as generated (2172x724 by default, 3:1) |
| `en/assets/images/<name>.png` | thumbnail, **286x160 centre crop** of the full image |
| `en/<NN>-<slug>.md` front matter | `motive: assets/images/<name>.png` |
| `cs/<NN>-<slug>.md` (if it exists) | `motive: ../en/assets/images/<name>.png` |

`<name>` comes from the post's existing `motive:` line when it has one, even if that file is missing; a few older
posts use a name that differs from the post's file name. Otherwise use `<NN>-<slug>` of the post.

## Workflow

`M` below is the work folder: `specifications/<folder>/motives/`, where `<folder>` is the post's existing
specifications folder if it has one, else `blog-<NN>-<slug>`. `specifications/` is git-ignored.

1. **Read the post** - title, perex, the one theme a reader should remember. No customer names in any prompt.
2. **Pick 4 metaphors**, each a different idea, not four takes on one. A good one is a physical scene a
   non-programmer gets at once (memory diet = elephant on a scale; debugger = miner shooting bugs; CDC = angler
   catching fish one by one). For a release post make one of the four the version-number-in-lights variant -
   2026.2 had the number in marquee bulbs at a beach party, 2026.3 in a snowy village.
3. **Write the briefs** into `$M/briefs/`:
   - `_intro.md` - starts with the exact line `You are generating ONE candidate header image ("motive") for an
     evitaDB blog post.`, then two or three sentences on evitaDB and the post's theme;
   - `<variant>.md` - `## Scene`, a line `Output path: $M/<variant>.png` (absolute), the scene in concrete nouns
     (who - described concretely: age, gender, hair, clothes - doing what, where, what lies around) and a line
     `Text: none` or the exact literal text.
   The shared "How to work" and "Style" sections are [style-brief.md](style-brief.md); do not retype them.
   When the scene features the evitaDB mascot (white ball robot, cyan eyes, "e" emblem; also called "our
   persona"), also append [mascot-brief.md](mascot-brief.md) and write "the mascot" in the scene, nothing more.
4. **Launch all four in parallel** with the command below in a `run_in_background` Bash. Each run takes 1-3
   minutes and generates at most twice.
5. **Verify each run** - `$M/<variant>.png` exists and is newer than `logs/launch.stamp`, `logs/<variant>.last.md`
   is not empty, `logs/exits.txt` shows `EXIT=0`, the log has no `usage limit` / `Turn failed`.
6. **Look at every candidate yourself** (`preview` into `$M/preview/`, then Read). Drop or fix any that breaks the
   style: misspelled or extra text, a logo or watermark, not pixel art, subject off-centre, or a character that
   resembles a famous game or cartoon figure. To fix one figure in an otherwise good scene, run an edit brief
   (see Common mistakes) and save it as `<variant>-v2.png`; to fix the idea, rewrite the brief and rerun it.
7. **Show the author** a contact sheet (send it with SendUserFile, list the files in the order you describe them)
   plus one line per variant: the metaphor and how it maps to the post. Wait for their pick.
   When they ask to change a pick (another season, a different person, the mascot), run in parallel one edit brief
   of the pick that keeps its composition and one or two fresh briefs that recompose the same idea, and show those.
8. **Install the pick** - only after the author chose: stop if `<name>.full.png` already exists and they did not
   ask to replace it; copy the pick there, `thumb` it, check the `motive:` lines in `en/` and `cs/`. Never commit.

## Commands

```bash
R=$(git rev-parse --show-toplevel); M=$R/specifications/<folder>/motives; S=$R/.claude/skills/blog-motive
SOL=$(python3 -c "import json;ms=[m for m in json.load(open('$HOME/.codex/models_cache.json'))['models'] if m['slug'].endswith('-sol') and m.get('visibility')!='hide'];print(min(ms,key=lambda m:m['priority'])['slug'])")
cd "$M" && mkdir -p logs preview && touch logs/launch.stamp && : > logs/exits.txt && for v in <v1> <v2> <v3> <v4>; do
  ( codex --ask-for-approval never exec -c approval_policy='"never"' --sandbox danger-full-access -m "$SOL" \
      -C "$R" -o "logs/$v.last.md" "$(cat briefs/_intro.md $S/style-brief.md briefs/$v.md)" \
      < /dev/null > "logs/$v.log" 2>&1; echo "$v EXIT=$?" >> logs/exits.txt ) &
done; wait; cat logs/exits.txt
```

- `-C "$R"` (the repo root) resolves the relative reference paths in `style-brief.md`. `< /dev/null` is mandatory:
  without it `codex exec` can park on stdin. Reasoning effort follows `~/.codex/config.toml`.
- To rerun one variant, use the same loop with just that name; it resets `exits.txt` and the stamp.
- A mascot scene puts `$S/mascot-brief.md` between `style-brief.md` and the variant brief. An edit brief is
  self-contained: pass `"$(cat briefs/<edit>.md)"` alone, and let it `view_image` both the edit target and any
  reference (for the mascot, `$S/evita-mascot.png`).

## Tools

The sandbox has no Pillow and no ImageMagick, and PyPI is blocked. [MotiveImages.java](MotiveImages.java) does the
image chores with the JDK alone; use absolute paths:

```bash
J="java $S/MotiveImages.java"; IMG=$R/documentation/blog/en/assets/images
$J preview "$M/<v1>.png" "$M/preview/<v1>.jpg" 1000      # small copy you can Read
$J sheet "$M/candidates.jpg" "$M/<v1>.png" "$M/<v2>.png" "$M/<v3>.png" "$M/<v4>.png"   # numbered in this order
cp -n "$M/<pick>.png" "$IMG/<name>.full.png" && $J thumb "$IMG/<name>.full.png" "$IMG/<name>.png"
```

## Common mistakes

| Mistake | Instead |
|---|---|
| Four variants of the same idea | four unrelated metaphors; the author chooses between ideas, not crops |
| Abstract scenes ("data flowing through memory") | a physical, funny situation with one central character |
| Text in the image beyond a version number | `Text: none`; image text misspells and dates the picture |
| "A stocky worker/coach" without detail | the model draws cap + moustache + overalls, a famous game plumber; describe the person |
| Regenerating a good scene to fix one figure | an edit brief: `view_image` the candidate, "replace ONLY ..., keep everything else unchanged", save as `-v2` |
| The CLI fallback or OPENAI_API_KEY | built-in `image_gen` only; no key is needed and none is set |
| Reading the 2-8 MB originals directly | `preview` them to about 1000 px first |
| Thumbnail scaled without cropping | `thumb` - the series uses a 286x160 centre crop |
| A customer or dataset name in a prompt | describe the workload generically; prompts leave the machine |
