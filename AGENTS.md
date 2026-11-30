# CS2 Utility: notes for coding agents

Android app (Kotlin, Jetpack Compose) that shows CS2 grenade lineups on a radar. Read `README.md` for the full description and the lineup JSON format.

## Layout

- `core/`: plain Kotlin (no Android). Lineup model, JSON parsing/validation, world-to-radar conversion, nearest-lineup search, `getpos` parser. Has the unit tests.
- `app/`: Android UI (Compose). Depends on `core`.
- `data/maps/<map>.json`: lineups and radar parameters for one map. Images in `data/images/`, radars in `data/radars/`.
- `tools/build_dust2.py`: regenerates the drawn Dust II map and placeholder lineups. Do not hand-edit generated placeholders.

## Commands

Prefer the core-only build. It needs no Android SDK and is fast:

```
./gradlew :core:test -PcoreOnly
```

`./gradlew :app:assembleDebug` needs the Android SDK; only run it if the SDK is installed.

After changing anything in `data/maps/*.json`, run the core tests. They check that every lineup is inside the radar and that ids are unique.

## Conventions

- Keep Android code out of `core/`.
- Positions are CS2 world units as printed by `getpos`.
- Valid enums: grenade `smoke|flash|he|molotov`, side `t|ct|both`, stance `stand|crouch`, movement `still|jump|run|walk|run_jump`, click `left|right|both`.
- Lineup ids are unique and stable. Do not rename existing ones.
- Make small, focused changes. Do not touch `.github/workflows/`, signing config or `docs/RELEASING.md` unless asked.
- Never commit `local.properties`, keystores or secrets.
- Do not run `git push`. Leave changes for the user to review.
