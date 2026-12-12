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
- A source's age or the catalogue's December import date does not establish whether
  a throw works today. Do not call a throw broken without testing or direct evidence.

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
unnecessary utility. Its [source](https://csnades.gg/mirage/smokes/ticket-booth-from-tetris)
still lists the throw; this removal reflects catalogue selection, not a finding that
the smoke fails.

`mi-t-a-smoke-cover` now uses `mi-t-smoke-ticket-booth-from-a-ramp-b` for the CT
role, starting at A Ramp. This [jump-throw](https://csnades.gg/mirage/smokes/ticket-booth-from-a-ramp-b)
already belongs to the source's Ramp triple-smoke combination and the app's
`mi-t-a-ramp-triple`. It keeps CT coverage available before a player reaches Tetris.
Its existing setup is (907.59, -1036.03, -194.62), pitch -12.09, yaw -142.7,
standing, left-click jump-throw. No coordinates or surviving IDs were changed.

Removed `mi-t-tetris-smoke-molly`, which depended on the retired smoke. Kept its
Triple Box molly as an individual lineup. Five Mirage executes remain, including
the Ramp triple, B team take, Back Alley pair and mid take.

The A-cover notes now describe release times as rehearsal offsets. The previous
claim of simultaneous bloom was unsupported: source flight times differ
([Connector 6.2s](https://csnades.gg/mirage/smokes/connector-from-t-spawn-b),
[Ramp Jungle 8.1s](https://csnades.gg/mirage/smokes/jungle-from-a-ramp),
[Stairs 5.4s](https://csnades.gg/mirage/smokes/stairs-from-a-ramp)). Flight times
alone also do not validate a coordinated execute in practice.

### Dust II: retire the slower outside-tunnels B Doors alternative

Removed `d2-t-smoke-b-doors-from-outside-b-tunnels-b`; retained
`d2-t-smoke-b-doors-from-outside-b-tunnels`.

Both recorded entries use the same corner within 0.02 world units in XY, the same
target marker and standing left-click jump throws. The
[retired variant](https://csnades.gg/dust2/smokes/b-doors-from-outside-b-tunnels-b)
is labelled very precise, with 9.9s flight time. The
[retained variant](https://csnades.gg/dust2/smokes/b-doors-from-outside-b-tunnels)
is labelled precise, with 8.3s flight time, and belongs to a Window + Doors
combination. This is a curation preference for a less demanding, faster default;
neither variant has been proven broken or to have identical smoke edges.

No built-in execute referenced the retired Dust II ID. Generated placeholders and
their generator are unchanged; this was a recorded entry, not a placeholder.

## Overlap requiring comparison before further removals

| Entries | Evidence | Decision / next check |
| --- | --- | --- |
| Mirage `mi-t-smoke-market-window-from-back-alley` and `mi-t-smoke-window-from-back-alley-b` | Same XY/target, almost identical height, both jump throws, different pitch. [Market variant](https://csnades.gg/mirage/smokes/market-window-from-back-alley) lists 8.3s; [combo variant](https://csnades.gg/mirage/smokes/window-from-back-alley-b) lists 7.6s and is part of a source combination. | Keep both for now. Compare window seal, entry timing and forgiving aim area. The combo variant is also referenced by the app's Back Alley pair. |
| Ancient `an-ct-smoke-bottom-mid-from-ct-spawn-5` and its `-b` variant | Same spawn and target, both walking jump throws. [Original](https://csnades.gg/ancient/smokes/bottom-mid-from-ct-spawn-5) lists 7.8s; [alternative](https://csnades.gg/ancient/smokes/bottom-mid-from-ct-spawn-5-b) lists 7.4s, with a different aim. | Compare walking distance, gaps and margin of error. Both are labelled very precise; newer publication alone is insufficient to choose. |
| Mirage ticket `from-a-ramp`, `from-a-ramp-b` and `top-of-ticket-booth-from-a-ramp` | Nearby positions and one approximate target marker, but the high smoke is explicitly a different target and `-b` supports the Ramp triple. | Compare ticket-top visibility and CT gap. Preserve the source-backed triple setup. Do not collapse high and low ticket coverage by marker proximity. |

## Prioritized research queue

These are candidates or revalidation tasks, **not newly verified app lineups**.
Source pages and indexed descriptions were read; source videos were not watched
through here. No new throw has been promoted into `data/maps` in this pass.
Tactical benefits below are selection hypotheses to test, not measured outcomes.

### P1: Cache support utility missing from this catalogue

Cache currently has only the A Main flash and Sun Room backsite HE. These leads
would broaden useful coverage instead of adding another smoke variant.

| Candidate | Source evidence | What to gather / prove |
| --- | --- | --- |
| T A-site support flash from A Long | [A Long jump-throw](https://nades.ai/cache/flashbangs) is listed separately from the catalogue's A Main flash. | Open the individual guide; capture exact starting position/angles, aim cue, click and release. Test defenders blinded and entry players' exposure. |
| T B-site/Headshot flash from Sun Room | [Cache flash catalogue](https://nades.ai/cache/flashbangs) lists a jump-throw to this area. [CS2Tricks](https://www.cs2tricks.com/nades/cache/flashbangs/list) supplies independent Sun Room/B-site discovery leads. | Compare with current Headshot/Newbox mollies as a B take; choose one reproducible flash. Check team-blind timing before adding it. |
| CT Sun Room HE from Headshot | [Individual guide](https://nades.ai/cache/he/sun-room-from-headshot) specifies a running left-click throw and 1.6s flight time. | Obtain exact run start, aim and release distance. Establish whether the setup meaningfully improves over a throw by eye, and whether damage/anti-rush utility warrants inclusion. Position/angles were not exposed in the readable page. |
| CT B retake flash from Heaven or Tree | [Cache flash catalogue](https://nades.ai/cache/flashbangs) lists Heaven/Tree retake options. | Open and compare individual guides. Prefer a safe precise pop that supports entry; exclude an ordinary obvious toss if it adds little. No exact mechanics accepted yet. |

Rejected for automatic addition: [B Main flash from Headshot](https://nades.ai/cache/flash/b-main-from-headshot)
is explicitly described as loose, standing and left-click. It does not yet justify
another precision lineup entry; reconsider only if essential defensive coverage is
demonstrated. Pro usage alone does not override the user's filter.

### P1: Anubis mid and A/B execute revalidation

The [January 2026 update guide](https://www.youtube.com/watch?v=YiiypSiuFkE)
has indexed chapters for a revised T-spawn mid smoke (01:48), mid-window molly/HE
(02:05), Dark molly (02:59), A-site camera-smoke packages (04:44 onward), and
B CT/Plateau smokes (07:24) followed by a full B execute (08:17).

Use those timestamps to locate alternatives, not as verified instructions. Compare
against `au-t-smoke-top-mid-from-t-spawn` and the numbered spawn variants,
`au-t-molotov-top-mid-from-street`, and existing site utility before adding anything.
The [current source page for the original mid smoke](https://csnades.gg/anubis/smokes/top-mid-from-t-spawn)
lists a February 2025 update; that is a reason to recheck geometry, not proof of failure.
Collect exact commands, aiming screenshots, movement and end coverage on the
installed map. Keep at least one practical spawn-independent mid option.

### P2: Important team executes and essential coverage

| Map | Research target | Existing coverage / next action |
| --- | --- | --- |
| Mirage | Ramp CT + Jungle + Stairs, and B Market Window + Door with a support flash | [Source Ramp combination](https://csnades.gg/mirage/smokes/ticket-booth-from-a-ramp-b) supports retaining `-b`; [Mirage guide](https://csnades.gg/guides/mirage) covers core site utility. Rehearse team entry timing and resolve Back Alley alternatives before adding more. |
| Dust II | Outside-tunnels Window + Doors; safe long support flash | [Retained Doors source](https://csnades.gg/dust2/smokes/b-doors-from-outside-b-tunnels) already links the pair. Record both smoke seals and gaps together; retain essential simple coverage. No new lineup gap established yet. |
| Nuke | Two-smoke Main-to-Garage outside wall usable with one teammate's smoke drop | [Author's paired-wall guide](https://www.reddit.com/r/LearnCSGO/comments/1vs39e0/most_popular_smoke_wall_on_nuke_by_professional/) gives same-corner jump-throw cues and explicitly leaves a Heaven sightline. Compare against `nu-t-smoke-outside-main-from-outside-t-spawn` and `nu-t-smoke-outside-garage-from-outside-t-spawn`. Capture exact commands and inspect the full crossing; do not describe it as complete Heaven protection or duplicate the existing pair. |
| Ancient | A CT/Donut/Temple package; B site-entry flash plus clearing molly | [Ancient guide](https://csnades.gg/guides/ancient) already groups those purposes. Start with `an-t-smoke-donut-tunnel-from-outside-a` and B Doors pillar utility. Test smoke gaps and safe flash timing; add only a meaningful improvement. Keep distinct spawn throws when they save opening-round time. |
| Inferno | Updated A entry support and practical B Coffins/CT + New Box package | [2026 utility video](https://www.youtube.com/watch?v=1HpSjkEZK38) is a discovery lead with indexed New Box molly and A-site flash chapters. Compare `in-t-molotov-new-box-from-car`, current Coffins throws and `in-t-flash-balcony-from-apts`. [Front Graveyard source](https://csnades.gg/inferno/smokes/front-graveyard-from-arch) was last updated in 2024: prioritize geometry/coverage revalidation, without assuming the named target makes it obsolete. |

## Promotion checklist for the next recording batch

For each candidate, record its map/build, direct source and source date, exact
`getpos`/view angles, stance/click, movement direction/duration and release cue.
Capture position, aim, throw and result. Test repeated throws plus small realistic
setup errors. For smokes inspect both sides and elevation for gaps; for flashes
check intended defenders and teammates; for mollies/HEs verify useful coverage.

For executes, test the full sequence with actual carry limits, drops, travel and
entry timing. Record why a candidate replaces an existing ID or deserves a distinct
role. Preserve stable IDs for unchanged throws, and update every built-in execute
reference when retiring an entry. Run `./gradlew :core:test -PcoreOnly` after data edits.

The existing local recording desk can collect these checks. This research pass did
not run CS2 or establish that any surviving or proposed throw works on today's build.
