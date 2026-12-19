# Lineup curation and research

Research date: 12 December 2026. First pass; the full catalogue has not yet been
reviewed throw by throw in the current game.

## Selection policy

Primary audience: Competitive/Premier and FACEIT pugs, while retaining important
coordinated team executes. Prefer a small useful set over collecting every variant.

- Keep throws where learning a reproducible position, aim, bounce or release timing
  adds value: execute smokes, support/pop flashes, clearing mollies and purposeful HEs.
- Keep essential simple utility when it completes an important execute or defensive
  response. Ease alone is not a reason to remove a useful throw.
- Prefer one practical default for the same purpose from the same corner. Keep an
  alternative if it offers a different route, spawn, timing, smoke seal or team setup.
- Do not add a difficult throw just because it is difficult. Reliability, safe setup
  and tactical benefit matter more than precision requirements alone.
- A lineup's age does not establish whether it works today. Do not call a throw broken without testing or direct evidence.

## Inventory

Audited all seven JSON catalogues before this pass: 566 recorded entries and 26
Dust II placeholders. No exact duplicate throw rows were found when comparing
grenade, side, position/height, target, stance, movement, click and aim. This does
not establish that their tactical purposes are distinct. Target markers are fitted
approximations; identical markers do not prove identical coverage.

Recorded counts below exclude placeholders; grenade counts are after this pass.

| Map | Before | After | Smoke | Flash | Molotov | HE |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Dust II | 89 | 88 | 48 | 19 | 15 | 6 |
| Mirage | 114 | 113 | 67 | 18 | 19 | 9 |
| Inferno | 81 | 81 | 50 | 9 | 15 | 7 |
| Nuke | 70 | 70 | 36 | 11 | 17 | 6 |
| Ancient | 92 | 92 | 60 | 14 | 11 | 7 |
| Anubis | 84 | 84 | 49 | 10 | 18 | 7 |
| Cache | 36 | 36 | 26 | 1 | 8 | 1 |
| Total | 566 | 564 | 336 | 82 | 103 | 43 |

## Applied cleanup

### Mirage: retire Tetris ticket smoke; use the existing Ramp throw

Removed `mi-t-smoke-ticket-booth-from-tetris`, the user's explicit example of
unnecessary utility. This removal reflects catalogue selection, not a finding that
the smoke fails.

`mi-t-a-smoke-cover` now uses `mi-t-smoke-ticket-booth-from-a-ramp-b` for the CT
role, starting at A Ramp. This jump-throw already belongs to the app's
`mi-t-a-ramp-triple`. It keeps CT coverage available before a player reaches Tetris.
Its existing setup is (907.59, -1036.03, -194.62), pitch -12.09, yaw -142.7,
standing, left-click jump-throw. No coordinates or surviving IDs were changed.

Removed `mi-t-tetris-smoke-molly`, which depended on the retired smoke. Kept its
Triple Box molly as an individual lineup. Five Mirage executes remain, including
the Ramp triple, B team take, Back Alley pair and mid take.

The A-cover notes now describe release times as rehearsal offsets. The previous
claim of simultaneous bloom was unsupported: flight times differ
(Connector 6.2s, Ramp Jungle 8.1s, Stairs 5.4s). Flight times
alone also do not validate a coordinated execute in practice.

### Dust II: retire the slower outside-tunnels B Doors alternative

Removed `d2-t-smoke-b-doors-from-outside-b-tunnels-b`; retained
`d2-t-smoke-b-doors-from-outside-b-tunnels`.

Both recorded entries use the same corner within 0.02 world units in XY, the same
target marker and standing left-click jump throws. The retired variant is very
precise, with 9.9s flight time. The retained variant is precise, with 8.3s flight
time, and belongs to a Window + Doors
combination. This is a curation preference for a less demanding, faster default;
neither variant has been proven broken or to have identical smoke edges.

No built-in execute referenced the retired Dust II ID. Generated placeholders and
their generator are unchanged; this was a recorded entry, not a placeholder.

## Overlap requiring comparison before further removals

| Entries | Evidence | Decision / next check |
| --- | --- | --- |
| Mirage `mi-t-smoke-market-window-from-back-alley` and `mi-t-smoke-window-from-back-alley-b` | Same XY/target, almost identical height, both jump throws, different pitch. Market variant: 8.3s; combo variant: 7.6s and is part of a smoke combination. | Keep both for now. Compare window seal, entry timing and forgiving aim area. The combo variant is also referenced by the app's Back Alley pair. |
| Ancient `an-ct-smoke-bottom-mid-from-ct-spawn-5` and its `-b` variant | Same spawn and target, both walking jump throws. Original: 7.8s; alternative: 7.4s, with a different aim. | Compare walking distance, gaps and margin of error. Both are very precise. |
| Mirage ticket `from-a-ramp`, `from-a-ramp-b` and `top-of-ticket-booth-from-a-ramp` | Nearby positions and one approximate target marker, but the high smoke is explicitly a different target and `-b` supports the Ramp triple. | Compare ticket-top visibility and CT gap. Preserve the triple setup. Do not collapse high and low ticket coverage by marker proximity. |

## Prioritized research queue

These are candidates or revalidation tasks, **not newly verified app lineups**.
No new throw has been promoted into `data/maps` in this pass.
Tactical benefits below are selection hypotheses to test, not measured outcomes.

### P1: Cache support utility missing from this catalogue

Cache currently has only the A Main flash and Sun Room backsite HE. These leads
would broaden useful coverage instead of adding another smoke variant.

| Candidate | What to gather / prove |
| --- | --- |
| T A-site support flash from A Long | A jump-throw, separate from the catalogue's A Main flash. Capture exact starting position/angles, aim cue, click and release. Test defenders blinded and entry players' exposure. |
| T B-site/Headshot flash from Sun Room | A jump-throw. Compare with current Headshot/Newbox mollies as a B take; choose one reproducible flash. Check team-blind timing before adding it. |
| CT Sun Room HE from Headshot | A running left-click throw, about 1.6s flight time. Obtain exact run start, aim and release distance. Establish whether the setup meaningfully improves over a throw by eye, and whether damage/anti-rush utility warrants inclusion. |
| CT B retake flash from Heaven or Tree | Compare both options. Prefer a safe precise pop that supports entry; exclude an ordinary obvious toss if it adds little. No exact mechanics accepted yet. |

Rejected for automatic addition: B Main flash from Headshot
is loose, standing and left-click. It does not yet justify
another precision lineup entry; reconsider only if essential defensive coverage is
demonstrated. Pro usage alone does not override the user's filter.

### P1: Anubis mid and A/B execute revalidation

Look for a revised T-spawn mid smoke, mid-window molly/HE, Dark molly, A-site
camera-smoke packages, and B CT/Plateau smokes with a full B execute. Compare
against `au-t-smoke-top-mid-from-t-spawn` and the numbered spawn variants,
`au-t-molotov-top-mid-from-street`, and existing site utility before adding anything.
Recheck the geometry of the original mid smoke.
Collect exact commands, aiming screenshots, movement and end coverage on the
installed map. Keep at least one practical spawn-independent mid option.

### P2: Important team executes and essential coverage

| Map | Research target | Existing coverage / next action |
| --- | --- | --- |
| Mirage | Ramp CT + Jungle + Stairs, and B Market Window + Door with a support flash | The Ramp triple supports retaining `-b`. Rehearse team entry timing and resolve Back Alley alternatives before adding more. |
| Dust II | Outside-tunnels Window + Doors; safe long support flash | The retained Doors smoke already pairs with Window. Record both smoke seals and gaps together; retain essential simple coverage. No new lineup gap established yet. |
| Nuke | Two-smoke Main-to-Garage outside wall usable with one teammate's smoke drop | A same-corner jump-throw pair may leave a Heaven sightline. Compare against `nu-t-smoke-outside-main-from-outside-t-spawn` and `nu-t-smoke-outside-garage-from-outside-t-spawn`. Capture exact commands and inspect the full crossing; do not describe it as complete Heaven protection or duplicate the existing pair. |
| Ancient | A CT/Donut/Temple package; B site-entry flash plus clearing molly | Start with `an-t-smoke-donut-tunnel-from-outside-a` and B Doors pillar utility. Test smoke gaps and safe flash timing; add only a meaningful improvement. Keep distinct spawn throws when they save opening-round time. |
| Inferno | Updated A entry support and practical B Coffins/CT + New Box package | Compare `in-t-molotov-new-box-from-car`, current Coffins throws and `in-t-flash-balcony-from-apts`. Recheck the Front Graveyard smoke's geometry and coverage. |

## Promotion checklist for the next recording batch

For each candidate, record its map/build, exact `getpos`/view angles, stance/click, movement direction/duration and release cue.
Capture position, aim, throw and result. Test repeated throws plus small realistic
setup errors. For smokes inspect both sides and elevation for gaps; for flashes
check intended defenders and teammates; for mollies/HEs verify useful coverage.

For executes, test the full sequence with actual carry limits, drops, travel and
entry timing. Record why a candidate replaces an existing ID or deserves a distinct
role. Preserve stable IDs for unchanged throws, and update every built-in execute
reference when retiring an entry. Run `./gradlew :core:test -PcoreOnly` after data edits.

The existing local recording desk can collect these checks. This research pass did
not run CS2 or establish that any surviving or proposed throw works on today's build.

## Not verified in game

None of the bundled lineups has been tested in game by this project, and Valve map
updates can break them. Landing spots (`target`) are approximate, to roughly a
player's width. If a lineup is off, stand at its `setpos`, line it up, and record it
again with **Record this lineup**.

`positionHint` and `aim.description` were written by AI. Check these first, because
the exact spot or aim mark was unclear:
`an-ct-smoke-b-ramp-from-ct-spawn`,
`au-ct-he-water-stairs-from-plat`,
`au-t-he-backsite-from-ebox`,
`au-t-molotov-b-pillar-from-ruins-b`,
`au-t-molotov-backsite-from-ebox`,
`ca-ct-molotov-boost-from-connector-b`,
`d2-ct-molotov-short-from-goose`,
`d2-t-flash-short-from-catwalk`,
`d2-t-smoke-xbox-from-top-mid`,
`in-ct-he-car-from-dark`,
`in-ct-he-ramp-from-mid`,
`in-ct-molotov-pit-from-arch-side`,
`in-ct-smoke-bottom-mid-from-ct-spawn-5`,
`in-t-molotov-new-box-from-car`,
`in-t-molotov-pit-from-short`,
`in-t-smoke-b-site-from-banana`,
`in-t-smoke-coffins-from-banana-b`,
`in-t-smoke-hay-from-alt-mid-3`,
`in-t-smoke-library-from-t-spawn`,
`in-t-smoke-moto-from-alt-mid-b`,
`mi-ct-he-tetris-from-jungle`,
`mi-t-flash-balcony-from-palace`,
`mi-t-smoke-right-arch-from-outside-t-apts`.
