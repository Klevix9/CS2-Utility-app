# Bundled lineup sources

## Curation after the original import

The 12 December 2026 first pass retains **564 recorded lineups** (Dust II 88,
Mirage 113; other maps unchanged), plus 26 Dust II placeholders. The counts below
describe the original import. See [the curation and research log](LINEUP_RESEARCH.md)
for removals, retained alternatives, and replacement candidates awaiting validation.

## Original import

The real (non-placeholder) lineups in `data/maps/*.json` were collected on 8 December 2026 from
[csnades.gg](https://csnades.gg), a community site of CS2 grenade lineups. Each lineup's `notes`
end with a `Source:` line pointing at its page there, which has a video of the throw.

**What was taken:** facts only — the throw position and view angle (`setpos`/`setang`, stored as
`from`, `fromZ`, `aim.pitch`, `aim.yaw`), the landing spot, side, grenade, stance, movement and
click, and the short position/aim cues. No images or videos are bundled.

**Landing spots** (`target`) are converted from the source's radar marker positions with a
per-map fit against the exact throw positions (typical error 10–30 world units), so they are
accurate to roughly a player's width.

**Coverage:** every lineup the source lists for these maps that has an exact position: 566 in
total (Dust II 89, Mirage 114, Inferno 81, Nuke 70 including 4 on the lower level, Ancient 92,
Anubis 84, Cache 36). Five source entries without a `setpos` were skipped. Cache has few flashes
and HEs because the source has few. Dust II keeps 26 *unrecorded* placeholder spots that no real
lineup covers.

**Wording:** the position and aim cues are the source's own short instructions (markup removed).

**Not verified in-game by this project.** Valve map updates can break lineups. If one is off,
stand at its `setpos`, line it up, and record it again with **Record this lineup**.
