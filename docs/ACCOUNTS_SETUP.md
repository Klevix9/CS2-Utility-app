# Accounts setup (Supabase)

Accounts are optional. A build without Supabase keys is guest-only and shows no account screens, so local builds and CI keep working without any of this.

Players sign in with an emailed 6-digit code (no password). Guests have no server account at all. When a guest signs in, the lineups and favourites already on the device are merged into the account.

## ⚠ Before real players can sign in: email

Supabase's built-in email **only sends to members of your Supabase project's team, at about 2 emails an hour**. That's fine for testing with your own address. For anyone else to get codes you must set up **custom SMTP**: Authentication → Emails → SMTP Settings. Any provider works, e.g. Resend, Brevo or Postmark; several have free tiers.

## 1. Create the project

1. Create a project at supabase.com (the free plan is enough to start). Note that free projects are paused after about a week without activity.
2. **SQL Editor → New query**: paste all of [`supabase/schema.sql`](../supabase/schema.sql) and run it. It creates the `map_data` table, the private `screenshots` bucket, the security rules (each player can only reach their own data) and the `delete_account` function.

## 1b. Team groups

1. **SQL Editor → New query**: paste all of [`supabase/groups.sql`](../supabase/groups.sql) and run it (after `schema.sql`; safe to run again). It creates `groups` and `group_members`, their security rules, the join/leave/call functions, and adds `groups` to Realtime.
2. **Authentication → Sign In / Providers → "Allow anonymous sign-ins": turn it on.** Players who aren't signed in get an anonymous account when they open Team, so friends can join with just the code, no email. Without it, only email-signed-in players can use groups.
3. Optional, recommended before a public release: turn on CAPTCHA (Authentication → Attack Protection), since anonymous sign-in makes accounts cheap to create.

How it works: a group has a 6-character code and up to 5 players. The leader picks an execute (from the map file's `executes`) and assigns roles; the server bumps `call_seq`, Realtime tells every member's app, and each phone buzzes and shows that player's role and throws. Apps also re-check every 20 seconds while open, in case the live connection drops. Nothing runs while the app is in the background (no push notifications yet).

Team timer: once a call is out, the leader can tap **Start timer**. GO is 5 seconds later on the server clock (`start_timer`), and each phone counts down to its own throws using the `at` seconds in the execute, then buzzes and shows THROW NOW. Phones line their clocks up with `server_time()`.

## 2. Make sign-in send a code, not a link

Authentication → Emails → Templates. In **both** "Magic Link" and "Confirm signup", replace the link with the code, for example:

```html
<h2>Your CS2 Utility code</h2>
<p>Enter this code in the app: <strong>{{ .Token }}</strong></p>
```

Authentication → Sign In / Providers → Email: keep it enabled. Anonymous sign-ins are not needed.

## 3. Give the app the keys

Project Settings → API (or "API Keys"): copy the **Project URL** and the **anon / publishable** key. That key is meant to be in the app; the security rules protect the data. **Never use the `service_role` / secret key in the app.**

Local builds: add to `local.properties` (not committed):

```
SUPABASE_URL=https://xxxx.supabase.co
SUPABASE_KEY=your-anon-or-publishable-key
```

Release builds: add GitHub secrets `SUPABASE_URL` and `SUPABASE_KEY`. The release workflow already passes them through.

## 4. Store forms

- **Google Play → Data safety:** declare that, for players who sign in, the app collects their email address (account management) and user-generated content (lineups and photos: app functionality), encrypted in transit, and that users can request deletion in the app. Guests: nothing is collected.
- Link the updated [privacy policy](PRIVACY.md) in the store listing.
- iOS later: email codes don't trigger Apple's "Sign in with Apple" rule. Adding Google sign-in would.

## How sync works

- Each map stores your lineups and favourites together with per-item revisions (`sync_state`) and a monotonic row `version`; screenshots go to `screenshots/<user id>/`.
- Unrelated edits on separate devices (adding/editing different lineups, deleting one lineup while adding another, or starring/unstarring different lineups) merge cleanly without overwriting each other.
- Deletions propagate via tombstones so deleted lineups do not reappear from an offline device.
- Editing the same lineup differently on two offline devices (or editing a lineup deleted elsewhere) surfaces an explicit conflict (`Keep mine`, `Use cloud`, or `Keep both`) rather than silently discarding either side.
- Sync state shows `Pending`, `Syncing`, `Synced`, `Sync failed` (with **Retry**), or `Conflict`.

## Database migration & deployment order (conflict-safe sync)

For existing Supabase projects created before `sync_state` and `version` were added:

1. **Apply the database migration first (manual step):** open Supabase **SQL Editor → New query**, paste [`supabase/migrations/001_conflict_safe_sync.sql`](../supabase/migrations/001_conflict_safe_sync.sql), and run it. The migration is additive and idempotent: existing `map_data` rows get `version = 1` and `sync_state = '{}'`, and older clients continue working via `touch_updated_at()`.
2. **Deploy updated Web and Android clients second:** updated clients use `sync_save_map` for optimistic-concurrency merges when present and automatically fall back to legacy `map_data` columns if the migration has not been run yet.
3. **Verify:** sign in on two devices, edit separate lineups offline, reconnect, and confirm both edits survive and `sync_state` / `version` advance in `public.map_data`.
