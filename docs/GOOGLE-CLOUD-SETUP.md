# Google Cloud setup

JustAPhotoViewer reads Google Drive with the restricted `https://www.googleapis.com/auth/drive.readonly` scope and Cloud
Storage with `https://www.googleapis.com/auth/devstorage.read_only`, plus `email` and `profile`. Since 0.3.0 it also asks,
together with Cloud Storage, for `https://www.googleapis.com/auth/cloudplatformprojects.readonly` to list the account's
projects. Each storage scope is
requested only when the user first opens that source. Google Play services issues the token; Google finds the app's OAuth client by package name and SHA-1, so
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

## Cloud Storage

- The **Cloud Storage API** is on by default in Google Cloud projects; if the app says it isn't switched on, enable
  "Cloud Storage JSON API" in project `justviewer`.
- **Cloud Resource Manager API** must be enabled in project `justviewer` for the project list
  (APIs & Services → Library → "Cloud Resource Manager API"). Without it the app says so and offers a project ID field.
- Optional, for the consent screen's list: Google Auth Platform → Data Access → add `.../auth/devstorage.read_only` and
  `.../auth/cloudplatformprojects.readonly`.
- Nothing else is configured for buckets: JustAPhotoViewer reads them as the signed-in Google account. That account needs
  read access to the bucket (Storage Object Viewer, or owning the project). Listing a project's buckets also needs
  `storage.buckets.list` there (for example the project Viewer role).
- Public buckets open without signing in (`allUsers` with Storage Object Viewer).
- Requester-pays buckets aren't supported.

## Adding someone

Google Auth Platform → Audience → Test users → add their Google account. Up to 100 test users.

## Troubleshooting

| What the app says | Cause |
|---|---|
| "isn't registered with Google yet (error 10)" | No Android client matches the package and the APK's SHA-1 (`apksigner verify --print-certs`). |
| Google's "Access blocked" page | The account isn't a test user. |
| "The Google Drive API isn't switched on" | Drive API disabled in project `justviewer`. |
| "Reconnect Google Drive" banner | Google wants consent again (revoked access or a password change). |
| "Your Google account can't read this bucket" | The account lacks Storage Object Viewer on the bucket. |
| "This bucket isn't public. Allow Cloud Storage access…" | Cloud Storage access hasn't been allowed in the app yet. |
| "The Cloud Resource Manager API isn't switched on" | Enable Cloud Resource Manager API in project `justviewer`. |
| "List your projects" card after allowing access | The project-list permission was unticked on Google's screen, or the grant is from 0.2.0. Tap Show my projects. |
| "can't list this project's buckets" | The account lacks `storage.buckets.list` in that project (project Viewer has it). |

## Before Google Play

`drive.readonly` is a restricted scope. Publishing to more than 100 users needs Google's OAuth verification, including
a security assessment. Once the app is on Play, add a third Android client with the SHA-1 of Play's app-signing key
(Play Console → Test and release → App integrity).
