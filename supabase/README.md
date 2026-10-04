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

> **Custom SMTP is required to edit templates on new free-tier projects.** Since 3 June 2026, free-tier
> projects created after that date that send through Supabase's default email provider cannot modify
> auth email templates; the default (link-only) templates are used as-is. Configure custom SMTP first
> (see below), then the templates become editable. Projects created before that date and paid plans
> are not affected.

For real users, configure a custom SMTP server (Authentication > Emails > SMTP Settings);
the built-in sender is heavily rate-limited, only delivers to members of your Supabase organization,
and meant for testing only. Example with [Resend](https://resend.com):

| Field | Value |
|---|---|
| Host | `smtp.resend.com` |
| Port | `465` |
| Username | `resend` |
| Password | A Resend API key |
| Sender email | An address on a domain verified in Resend |
| Sender name | `MetoChat` |

After saving, raise the email limit under Authentication > Rate Limits and paste the templates.

**Free option without a domain: Gmail SMTP.** Requires 2-Step Verification on the Google account and an
[App Password](https://support.google.com/accounts/answer/185833) (never the normal account password).

| Field | Value |
|---|---|
| Host | `smtp.gmail.com` |
| Port | `587` (465 often fails for personal Gmail accounts) |
| Username | Your Gmail address |
| Password | The 16-character App Password |
| Sender email | The same Gmail address |
| Sender name | `MetoChat` |

Gmail has a daily sending limit and is fine for development and small tests, not for production.
The App Password only goes into the Supabase dashboard, never into the app or this repository.

**Development without email:** turning off *Confirm email* (Authentication > Sign In / Providers > Email)
lets sign-up return a session immediately; the app handles this and opens the main screen. Password reset
and email verification still need working email delivery.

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

## 6. Troubleshooting

| Symptom | Cause | Fix |
|---|---|---|
| The sign-up email contains a **link instead of a code** | The "Confirm signup" template still uses the default `{{ .ConfirmationURL }}`. On free-tier projects created after 3 June 2026 the template cannot be edited without custom SMTP. | Set up custom SMTP (section 2), then Authentication > Emails > **Confirm signup**: replace the body with `templates/confirmation.html` (must contain `{{ .Token }}`). Do the same for **Reset password** with `templates/recovery.html`. |
| Clicking the link confirms the account, but the page does not open | Verification happens on Supabase before the redirect. The redirect to `metochat://auth-callback` only opens on a phone with the app installed, not in a desktop browser. | Nothing is broken: the account is confirmed and sign-in works. Switch to codes as described above. |
| The email link opens `http://localhost:3000/...` | Site URL is still the default, and `metochat://auth-callback` is not an allowed redirect URL, so Supabase falls back to the Site URL | Authentication > URL Configuration: Site URL `metochat://auth-callback`; add the redirect URLs from section 2. |
| `error_code=otp_expired` on a link | The link was already used, replaced by a newer email, or opened by an email security scanner | Use the 6-digit code instead (fix the template above). Unconfirmed users can sign in again to get to the code screen, then tap **Resend code**. |
| "Resend code" shows *We cannot send another email right now* | Email quota reached: the built-in mail service allows **2 emails per hour per project**, shared by sign-ups, resends and password resets. A per-user 60 s window also applies. | Wait, or set up custom SMTP (Authentication > Emails > SMTP Settings) and raise the limit under Authentication > Rate Limits. |
| Sign-up fails with *We could not send the email* (`unexpected_failure: Error sending confirmation email` in Logcat) | Supabase could not deliver through the custom SMTP server. Most often the sender domain is still **pending** verification at the provider, or the SMTP host/port/password is wrong. | Wait until the domain is verified (DNS records can take minutes to hours), or for testing use the provider's test sender (Resend: `onboarding@resend.dev`, which only delivers to your own Resend account address). Check Logs > Auth in the Supabase dashboard for the exact SMTP error. |
| No email arrives at all | The built-in mail service only delivers to members of your Supabase organization | Use an address of a team member for testing, or set up custom SMTP. |

An unconfirmed user who signed up via the app shows as *Waiting for verification* under Authentication > Users.
That is expected. Once the template contains `{{ .Token }}`, sign in with that account: the app opens the
code screen, and **Resend code** sends a new code.
