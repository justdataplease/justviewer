# Google Cloud setup

JustViewer reads Google Drive with the restricted `https://www.googleapis.com/auth/drive.readonly` scope, plus `email`
and `profile`. Google Play services issues the token; Google finds the app's OAuth client by package name and SHA-1, so
no client id is compiled into the app.

## Current setup (30 October 2026)

- **Project:** `justviewer` (number 787853905112), owned by hey@justdataplease.com.
- **Google Drive API:** enabled.
- **Audience:** External, publishing status Testing. Only the accounts listed under Audience → Test users can sign in,
  and Google shows an "unverified app" notice that they confirm once.
- **Android OAuth clients** (files in [`app/oauth`](../app/oauth)), both for `com.justdataplease.justviewer`:

| Build | Certificate | SHA-1 |
|---|---|---|
| Release (GitHub APKs) | `artifacts/suite/signing/justviewer/release.jks`, alias `justviewer` | `07:14:88:DB:D2:66:ED:EA:16:3D:9E:A5:F0:F2:64:76:60:10:BF:62` |
| Debug | `artifacts/suite/signing/debug.keystore` (suite debug key) | `9C:21:22:2A:74:88:AC:10:5A:22:DF:7E:21:C4:EC:B6:FF:B3:21:4E` |

The release key's SHA-256 is `6B:38:33:C9:2A:AB:E6:89:63:72:60:06:BC:C9:52:72:79:4A:CC:DB:29:9B:B4:C8:B9:88:AC:52:D1:01:A4:3A`.
Its password is in `artifacts/suite/signing/justviewer/private-signing.json` (local, git-ignored).

A Firebase project `justviewer-app` (number 453508239687) was also created while setting this up. It is not used.

## Adding someone

Google Auth Platform → Audience → Test users → add their Google account. Up to 100 test users.

## Troubleshooting

| What the app says | Cause |
|---|---|
| "isn't registered with Google yet (error 10)" | No Android client matches the package and the APK's SHA-1 (`apksigner verify --print-certs`). |
| Google's "Access blocked" page | The account isn't a test user. |
| "The Google Drive API isn't switched on" | Drive API disabled in project `justviewer`. |
| "Reconnect Google Drive" banner | Google wants consent again (revoked access or a password change). |

## Before Google Play

`drive.readonly` is a restricted scope. Publishing to more than 100 users needs Google's OAuth verification, including
a security assessment. Once the app is on Play, add a third Android client with the SHA-1 of Play's app-signing key
(Play Console → Test and release → App integrity).
