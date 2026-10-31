# Changelog

## 0.4.0 (versionCode 5), 31 October 2026

First Google Play build (internal testing).

- The app is called **JustPhotoViewer** again (launcher, start screen, settings, messages); saves go to Pictures/JustPhotoViewer and
  Movies/JustPhotoViewer. Package, folder and repository keep `justviewer`.
- Ads in the free version, as in Just a Toolbox: Google's consent form where the law asks for one, one native card above the
  timeline and the albums, and a full-screen ad at most every five minutes, only after closing a photo or leaving an album.
- **Remove ads**: a one-time Google Play purchase (`remove_ads`) that switches every ad off, restores on any phone with the
  same Google account, with Restore purchase. Settings › Ads opens it and shows Ad choices where consent can be changed.
- Settings › Privacy links the privacy policy and says what AdMob receives.
- Dark theme: the start screen's title and feature headings were black on black; every screen now inherits the theme's text colour.
- "Last checked just now" instead of "0 minutes ago"; the folder menu's "Choose another folder…" has a folder icon.
- Network failures read as such ("No internet connection…", "Google didn't answer in time…") instead of Java exception text.
- 29 unit tests (1 new for the network messages).

## 0.3.1 (versionCode 4), 30 October 2026

- The app is now called **JustAPhotoViewer** (launcher, start screen, settings, messages). The package name stays
  `com.justdataplease.justviewer`, so it installs over 0.3.0 and Google sign-in is unchanged. New saves go to
  Pictures/JustAPhotoViewer and Movies/JustAPhotoViewer.
- Remove a Drive folder or Cloud Storage path you opened before: each recent entry has an × in the folder picker's
  Recent tab, the Cloud Storage tab's Recent list and the home screen's folder menu. Its cached library is deleted from
  the phone too; the open folder only leaves the list. Opening a path again brings it back.
- The Disconnect dialog now says it covers both Google Drive and Cloud Storage access.

## 0.3.0 (versionCode 3), 30 October 2026

- Cloud Storage tab redesigned: one bucket-or-path field, then your Google Cloud projects. Tap a project for its buckets,
  a bucket for its folders, with breadcrumbs back up (project › bucket › folder). Recent buckets and folders are listed
  below with their full `gs://` path.
- Project names come from the Cloud Resource Manager API (`cloudplatformprojects.readonly`, asked for together with
  Cloud Storage access). Without it, or if listing fails, a project ID field of the same size lists that project's buckets.
- Fields, buttons and breadcrumbs share one width and left edge; the error buttons are equal halves.
- Lists already read stay in memory while the picker is open, so going back is instant.
- Clearer messages when a project's buckets can't be listed or a project ID doesn't exist.
- 28 unit tests (project IDs and the new error messages).

## 0.2.0 (versionCode 2), 30 October 2026

- Google Cloud Storage as a second source: "Open Google Cloud Storage" on the start screen and a Cloud Storage tab in the
  folder picker. Enter a bucket or `gs://` path or list a project's buckets, browse prefixes, open one as the library.
- Read-only Cloud Storage access is asked for only when first needed; public buckets work without it. Settings shows and
  grants Drive and Cloud Storage access separately.
- Previews made on the phone: embedded EXIF thumbnails via one range read, shrunk originals, and video frames.
- Photo details (camera date, camera, settings, place) read from each Cloud Storage JPEG on Wi-Fi, kept across rescans.
- Videos stream from Cloud Storage; share and save work as for Drive.
- 27 unit tests (9 new for Cloud Storage paths, listings, folders and errors).

## 0.1.0 (versionCode 1), 30 October 2026

First release.

- Connect Google Drive read-only and pick any folder in My Drive, Shared with me or a shared drive.
- Timeline grid with day and month headers, pinch to change columns, fast scroll, On this day, pull to refresh.
- Viewer with swipe, pinch and double-tap zoom, swipe down to close, slideshow, video playback, GIFs and photo details.
- Albums from subfolders; Favorites, Videos, Screenshots and Archive.
- Search by name, folder, camera, date and kind, plus Google Drive's full-text search.
- Multi-select with drag; share, save to the phone, favorite, archive.
- Sample library for trying the app without an account.
- 18 unit tests: date-taken rules, Drive parsing, grouping, albums, search, cache.
