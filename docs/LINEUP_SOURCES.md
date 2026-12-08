# Bundled lineup sources

The real (non-placeholder) lineups in `data/maps/*.json` were collected on 8 December 2026 from
[csnades.gg](https://csnades.gg), a community site of CS2 grenade lineups. Each lineup's `notes`
end with a `Source:` line pointing at its page there, which has a video of the throw.

**What was taken:** facts only — the throw position and view angle (`setpos`/`setang`, stored as
`from`, `fromZ`, `aim.pitch`, `aim.yaw`), the landing spot, side, grenade, stance, movement and
click, and the short position/aim cues. No images or videos are bundled.

**Landing spots** (`target`) are converted from the source's radar marker positions with a
per-map fit against the exact throw positions (typical error 10–30 world units), so they are
accurate to roughly a player's width.

**Selection:** per map up to 16 smokes, 5 flashes, 6 molotovs and 3 HEs: the most-covered landing
spots first (the spots the community has the most lineups for), preferring lineups marked for
beginners, precise ones and standing throws, with both sides represented. Cache has fewer
flashes and HEs because the source has few.

**Not verified in-game by this project.** Valve map updates can break lineups. If one is off,
stand at its `setpos`, line it up, and record it again with **Record this lineup**.
