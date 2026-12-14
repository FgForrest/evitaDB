## How to work

1. Use your built-in `image_gen` tool (the imagegen skill in its default built-in mode). Do NOT use the CLI
   fallback, `scripts/image_gen.py` or OPENAI_API_KEY. If the built-in tool is unavailable, stop and say so.
2. First load these two existing motives of the same blog with `view_image`. They are STYLE references only -
   pixel density, palette, lighting, level of detail, humour. Do not copy their subjects or composition, and
   ignore their flaws: the signs with words in the first and the small sparkle mark in a corner of the second are
   exactly what the Style section forbids.
   - documentation/blog/en/assets/images/25-write-performance-focused-release.full.png
   - documentation/blog/en/assets/images/22-auditing-in-evitalab.full.png
3. Generate exactly one image from the "Scene" section plus the "Style" section below. Request a landscape canvas,
   the widest landscape size the tool offers (e.g. 1536x1024 or wider).
4. Look at the result. If it breaks a "Style" rule (not pixel art, misspelled or extra text, a watermark or logo,
   the focal subject off-centre), generate ONE more time with a targeted fix. Never more than two generations.
5. Copy the better image from $CODEX_HOME/generated_images/... to the output path given in the "Scene" section.
6. Do not modify any other file. No git commands at all.
7. Final message: the output path, the source path under generated_images, the exact final prompt you sent to
   image_gen, and one line on how well the result meets the Style rules.

## Style (all must hold)

- Detailed 16-bit-era pixel art illustration with crisp, visible square pixels; no painterly blur, no 3D render
  look, no photorealism.
- Night or dim interior lighting. Dominant palette: deep navy, indigo, blue and violet/purple, with cyan glows and
  only a few warm accents (amber, orange, warm yellow lights).
- A cozy, slightly humorous story scene with ONE clear focal subject in the centre and rich environmental detail
  around it.
- Keep everything important inside the central area, so the picture still works when cropped to 16:9 and to a
  wide 3:1 banner.
- No logos, no brand names, no watermark or signature, no UI frame or border. No text anywhere unless the Scene
  asks for it, and then exactly that text and nothing more.
- Original characters only: nobody may resemble a famous game, cartoon or film character. A stocky man with a
  cap, a big moustache and overalls reads as a well-known video-game plumber - avoid that combination entirely.
