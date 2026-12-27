# Authentication

Google/Apple sign-in setup and the app's auth flows. Moved verbatim from the
former `supabase/README.md` §§3 and 6 in the 2026-12-27 split; numbering kept because
`PROJECT_RULES.md` and older notes cite it.

## 3. Google and Apple sign-in

The app uses the **native** sign-in UI of each platform and exchanges the returned ID token for a
Supabase session (`id_token` grant, with a hashed nonce). The browser OAuth flow (PKCE) is only a
fallback where no native option exists or a native provider is not configured:

| Platform | Google | Apple |
| --- | --- | --- |
| Android | Native (Credential Manager bottom sheet) | Browser (Custom Tabs), Apple has no Android SDK |
| iOS | Native (GoogleSignIn SDK) | Native (Sign in with Apple sheet) |
| Desktop | System browser, redirect to `http://localhost:<port>` | Same |

Every native provider is optional: with an empty client ID the app silently uses the browser flow.

### 3.1 Google (free)

Google Cloud Console > **Google Auth Platform** (APIs & Services > OAuth consent screen):
configure the app name and support email. With only the default scopes (`openid`, `email`,
`profile`) no verification is needed; click **Publish app**, otherwise only listed test users can sign in.

Then create three OAuth clients under **Clients** (APIs & Services > Credentials):

1. **Web application**: authorized redirect URI `https://<project-ref>.supabase.co/auth/v1/callback`.
   Used by Supabase for the browser flow *and* as the audience of Android ID tokens.
   Put its ID into `local.properties` as `GOOGLE_WEB_CLIENT_ID`.
2. **Android**: package name `com.metoly.metochat` and the **SHA-1** of your signing key. For the debug key:
   `keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android`
   (or `./gradlew :androidApp:signingReport`). Add the release / Play App Signing SHA-1 later as well.
   This client is not referenced in code; Google uses it to verify the app that asks for a token.
3. **iOS**: the exact iOS app bundle ID, `com.metoly.metochat` (the default
   `METO_IOS_BUNDLE_ID`, independent of the signing `TEAM_ID`). Only override this in
   `Local.xcconfig` if intentionally using a different registered App ID. Copy
   `iosApp/Configuration/Local.xcconfig.example` to `Local.xcconfig` and set
   `GOOGLE_IOS_CLIENT_ID_PREFIX` to the part of the client ID before `.apps.googleusercontent.com`.
   This also registers the reversed client ID URL scheme in Info.plist.

Supabase > Authentication > Sign In / Providers > **Google**:
- enable, paste the **Web** client ID and secret,
- **Client IDs** (authorized client IDs): `<web client id>,<ios client id>`. Native tokens are rejected
  with *Unacceptable audience* if their client ID is missing here,
- leave **Skip nonce checks** off (the app always sends a nonce).

### 3.2 Apple (requires the paid Apple Developer Program)

Apple does not offer Sign in with Apple to free / personal teams, neither natively nor on the web.
Until a paid membership is available, keep the provider disabled; the button then reports
"This sign-in method is not available right now."

With a membership:
1. Certificates, Identifiers & Profiles > Identifiers > the app's **exact bundle ID**: enable
   **Sign in with Apple** for the same paid team used to sign the app. The native auth log's
   `AKClientBundleID` is the bundle ID actually requesting authorization. For example,
   `com.metoly.metochat.MetoChatVWF4AZ4734` is **not** the registered
   `com.metoly.metochat`. The default is now exactly `com.metoly.metochat`; `TEAM_ID` selects
   the signing team, not part of the App ID. If an older build used a suffixed identifier, the
   corrected build is a separate installation, with a different native token audience and APNs
   topic. Provision `com.metoly.metochat` and its Share/Widget extension IDs for this team.
2. In `Local.xcconfig` set `TEAM_ID`, `METO_NATIVE_APPLE_SIGN_IN=YES` and
   `METO_APPLE_CAPABILITIES=YES` (Debug uses `Configuration/MetoChat.entitlements`; Release uses
   `MetoChatProduction.entitlements`). Both flags must be YES for the native sheet. Enable the
   capability on the exact App ID in the portal and refresh the provisioning profile; a local
   entitlement file alone does not grant authorization.
3. For the browser flow on Android / desktop: create a **Services ID** with return URL
   `https://<project-ref>.supabase.co/auth/v1/callback`, a Sign in with Apple **key**, and generate the
   client secret (JWT) as described in the [Supabase Apple guide](https://supabase.com/docs/guides/auth/social-login/auth-apple).
   The secret expires every 6 months; set a reminder to rotate it.
4. Supabase > Authentication > Sign In / Providers > **Apple**: enable; **Client IDs**:
   `<services id>,com.metoly.metochat` (the **built** bundle ID is the audience of native iOS tokens);
   secret from step 3. Supabase is reached only **after** Apple returns a credential. A native
   `AKAuthenticationError -7003` with `ASAuthorizationError 1001` at the Apple sheet is not fixed by
   changing Supabase provider settings: first compare the built bundle ID, paid signing team,
   portal App ID/capability, embedded profile and signed entitlements. Apple DTS notes this pair
   can also reflect a propagation delay after enabling the capability or regenerating a profile.
   A `1001` callback is not proof that the person intentionally cancelled.

On the Mac, inspect the **installed build**, not just the source `.entitlements` file:

```bash
xcodebuild -project iosApp/iosApp.xcodeproj -target iosApp -configuration Debug -showBuildSettings \
  | grep -E ' (DEVELOPMENT_TEAM|PRODUCT_BUNDLE_IDENTIFIER|CODE_SIGN_ENTITLEMENTS) = '
codesign -d --entitlements :- /path/to/MetoChat.app
# On a provisioned device build (not a Simulator build):
security cms -D -i /path/to/MetoChat.app/embedded.mobileprovision \
  | plutil -extract Entitlements xml1 -o - -
```

The bundle ID must match the explicit Apple Developer App ID; both the signed app **and** its
provisioning profile must include `com.apple.developer.applesignin = [Default]`. Refresh the profile
and rebuild after changing portal capabilities. A Simulator does not supply a device provisioning
profile and cannot establish whether the Apple service accepts that App ID on a signed device.
Do not enter an Apple ID password into the app, this repository or a support chat.

Apple shares the user's name only on the first authorization; the app stores it in
`user_metadata.display_name` immediately.

If a provider is not enabled in Supabase, the app shows "This sign-in method is not available right now."


## 6. Auth flows implemented in the app

| Flow | Supabase calls |
| --- | --- |
| Email sign-up | `signUpWith(Email)` with `display_name` metadata, then `verifyEmailOtp(SIGNUP)`; resend with `resendEmail(SIGNUP)` |
| Email sign-in | `signInWith(Email)`; an unconfirmed account is sent to the code screen |
| Forgot password | `resetPasswordForEmail`, then `verifyEmailOtp(RECOVERY)` + `updateUser { password }` |
| Google / Apple (native) | Platform SDK returns an ID token, then `signInWith(IDToken) { provider; idToken; nonce; accessToken }` |
| Google / Apple (browser fallback) | `signInWith(Google/Apple)`, callback handled by `exchangeCodeForSession` |
| Sign out | `signOut()`, falling back to clearing the local session when offline; also clears native provider state |
| Delete account | `reauthenticate()` sends a one-time code to the signed-in user's email, then `postgrest.rpc("delete_account", { p_email, p_code })` verifies the code and erases all server data and `auth.users`, followed by local `signOut()` and `LocalDataEraser.eraseAll()` ([ADR 0036](../docs/adr/0036-account-deletion.md)) |

