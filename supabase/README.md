# Supabase backend

MetoChat uses Supabase for authentication and (later) the whole backend. Everything here is versioned;
changing the schema through the dashboard is forbidden (see `PROJECT_RULES.md` §8.3).

```
supabase/
├── config.toml                # Auth settings (redirect URLs, OTP length, password policy, providers)
├── templates/                 # Email templates (verification + password reset codes)
└── migrations/                # SQL migrations, applied in file-name order
```

## 1. Connect the app

1. Create a project at <https://supabase.com/dashboard>.
2. Copy `local.properties.example` to `local.properties` in the repository root and fill in:
   - `SUPABASE_URL`: Project Settings > API > Project URL
   - `SUPABASE_PUBLISHABLE_KEY`: Project Settings > API Keys > **publishable** (or legacy `anon`) key
3. Rebuild. Without these values the app still starts, but every auth request fails with a network error.

> **Never** use the `service_role` / secret key in the app. It bypasses Row Level Security.

## 2. Apply the configuration

With the [Supabase CLI](https://supabase.com/docs/guides/cli):

```bash
supabase login
supabase link --project-ref <your-project-ref>
supabase db push        # applies supabase/migrations
supabase config push    # applies the auth settings from config.toml
```

If you prefer the dashboard, apply the same values by hand:

| Setting | Where | Value |
|---|---|---|
| Site URL | Authentication > URL Configuration | `metochat://auth-callback` |
| Redirect URLs | Authentication > URL Configuration | `metochat://auth-callback`, `http://localhost:*`, `http://localhost:*/**` |
| Email provider | Authentication > Sign In / Providers > Email | Enabled, **Confirm email** on |
| Password policy | Authentication > Sign In / Providers > Email | Minimum 8, letters and digits |
| Email OTP length | Authentication > Sign In / Providers > Email | 6 (the app accepts 6 to 10 digits) |
| "Confirm signup" template | Authentication > Emails | Must contain `{{ .Token }}` (see `templates/confirmation.html`) |
| "Reset password" template | Authentication > Emails | Must contain `{{ .Token }}` (see `templates/recovery.html`) |

The app verifies **codes**, not magic links: if a template only contains `{{ .ConfirmationURL }}`,
users receive a link the app cannot complete. Always include `{{ .Token }}`.

For real users, configure a custom SMTP server (Authentication > Emails > SMTP Settings);
the built-in sender is heavily rate-limited and meant for testing only.

## 3. Google and Apple sign-in

Both providers use the browser OAuth flow with PKCE. The provider redirects to Supabase, and
Supabase redirects to `metochat://auth-callback` (mobile) or `http://localhost:<port>` (desktop).

**Google**
1. Google Cloud Console > APIs & Services > Credentials > Create OAuth client ID > **Web application**.
2. Authorized redirect URI: `https://<project-ref>.supabase.co/auth/v1/callback`.
3. Supabase > Authentication > Sign In / Providers > Google: enable, paste the client ID and secret.

**Apple**
1. Apple Developer > Certificates, Identifiers & Profiles: create a **Services ID** with
   "Sign in with Apple", return URL `https://<project-ref>.supabase.co/auth/v1/callback`.
2. Create a Sign in with Apple **key** and generate the client secret (JWT) as described in the
   [Supabase Apple guide](https://supabase.com/docs/guides/auth/social-login/auth-apple).
   The secret expires every 6 months; set a reminder to rotate it.
3. Supabase > Authentication > Sign In / Providers > Apple: enable, paste the Services ID and secret.

If a provider is not enabled, the app shows "This sign-in method is not available right now."

## 4. Schema

| Table | Purpose | RLS |
|---|---|---|
| `profiles` | Public profile per user (`display_name`, `avatar_url`). Created by the `on_auth_user_created` trigger from the sign-up metadata (`display_name`, or `full_name` / `name` from OAuth). | Select: signed-in users. Update: own row only. No client inserts/deletes. |

## 5. Auth flows implemented in the app

| Flow | Supabase calls |
|---|---|
| Email sign-up | `signUpWith(Email)` with `display_name` metadata, then `verifyEmailOtp(SIGNUP)`; resend with `resendEmail(SIGNUP)` |
| Email sign-in | `signInWith(Email)`; an unconfirmed account is sent to the code screen |
| Forgot password | `resetPasswordForEmail`, then `verifyEmailOtp(RECOVERY)` + `updateUser { password }` |
| Google / Apple | `signInWith(Google/Apple)`, callback handled by `exchangeCodeForSession` |
| Sign out | `signOut()`, falling back to clearing the local session when offline |
