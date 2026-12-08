# Accounts setup (Supabase)

Accounts are optional. A build without Supabase keys is guest-only and shows no account screens, so local builds and CI keep working without any of this.

Players sign in with an emailed 6-digit code (no password). Guests have no server account at all. When a guest signs in, the lineups and favourites already on the device are merged into the account.

## ⚠ Before real players can sign in: email

Supabase's built-in email **only sends to members of your Supabase project's team, at about 2 emails an hour**. That's fine for testing with your own address. For anyone else to get codes you must set up **custom SMTP**: Authentication → Emails → SMTP Settings. Any provider works, e.g. Resend, Brevo or Postmark; several have free tiers.

## 1. Create the project

1. Create a project at supabase.com (the free plan is enough to start). Note that free projects are paused after about a week without activity.
2. **SQL Editor → New query**: paste all of [`supabase/schema.sql`](../supabase/schema.sql) and run it. It creates the `map_data` table, the private `screenshots` bucket, the security rules (each player can only reach their own data) and the `delete_account` function.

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

- Each map's own lineups and favourites are one row; screenshots go to `screenshots/<user id>/`.
- Changes upload right after you make them. On app start the app downloads anything newer.
- If the same map is edited offline on two devices, the device that syncs first loses its edits for that map (whole-map last write wins). Settings → Account → Sync now forces a sync.
