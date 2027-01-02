# Changelog

## 0.9.1 (versionCode 15), 2 January 2027

- Lyrics use a translation that is beside the song: `01 Song.en.lrc` or `01 Song.el.lrc`, the same file as `01 Song.lrc`
  with only the words translated. It shows instead of Google's and needs no download. The format is in
  `docs/LYRICS-TRANSLATIONS.md`.

## 0.9.0 (versionCode 14), 2 January 2027

Music looks and works like Images:

- The folder's name at the top opens the last six music folders. Each keeps its list on the phone, so going back to one
  shows it at once and only asks for changes.
- Folders, Albums and Search are tabs. Albums shows every folder that holds tracks, with its cover. Search covers all of the
  music, folder names included, and suggests artists and folders.
- Pull down to check for new music. Errors show in the same banner as in Images, with the list still there.
- Every folder is a screen of its own: Back returns to where you were, with its scrolling.
- Settings open from Music too, also without an account, and have the music folder and its check.

Lyrics in English or Greek:

- **Translate with Google** in the player puts the translation under each line, starting from the one being sung.
- It is free and made on the phone by Google's ML Kit: the lyrics are sent nowhere, and it works offline once a language is
  downloaded (about 35 MB each, after asking). Settings has the same choice, and removes the languages.
- Greek lyrics with σ at the end of their words are corrected before they are translated.
- The translator makes the download larger: 21 MB, from 6 MB.

Also:

- The `.thumbnails` folder that Android makes no longer shows in Music.

## 0.8.0 (versionCode 13), 2 January 2027

Two buttons at the bottom, **Images** and **Music**:

- They stay in place in both sections, also inside an album or a music folder. With the phone turned they're at the side.
  A photo, the player, Settings and the folder pickers still use the whole screen.
- The app opens on the section used last, and Images on the tab used last. Back at the top of either section leaves the app.
- Each section stays where it was left: the open album, the music folder, a music search and the scrolling. Tapping the
  button of the open section goes to its top.
- Photos, Albums and Search are tabs inside Images.

Fixes:

- The player's notification followed by the app icon no longer opens a second copy of the app.
- After a look at the music, an open photo is the one you were at, not the one you started from.
- Switching the Google account and closing the app before choosing a folder no longer shows the last account's photos.
- A quick check for new songs no longer pushes the list down for a moment.

## 0.7.0 (versionCode 12), 1 January 2027

The app is called **DriveViewer** now. Saved photos and videos go to Pictures/DriveViewer and Movies/DriveViewer; what was
saved before stays where it is. Package, folder and repository keep `justviewer`.

Only the changes are loaded:

- After the first read, a check of your own Drive folders and shared drives asks Google only for what changed: one small
  request when there is nothing new, instead of listing the whole folder. This goes for photos and music.
- New photos and songs show up sooner: the check runs on opening the app or coming back to it, at most once a minute.
- When such a check finds nothing new, nothing is redrawn or saved again. Starring or sharing a song no longer loads it again.

Lyrics:

- Now playing opens with the lyrics when a track has them, and the button at the top switches to the cover. Settings has
  a switch, **Always show lyrics**: turned off, the player opens with the cover.
- Timed lyrics keep the screen on while the song plays. Scrolling to read ahead holds the page for ten seconds.
- Plain lyrics keep the gaps between verses. Lyrics added next to a playing track appear after a refresh.

Photos and music kept apart:

- Album covers in the music folder (`cover.jpg`, `folder.png` or named after the folder) no longer fill Photos, Albums and
  On this day when that folder is inside the gallery's.
- The music folder picker doesn't list the gallery's recent folders, and switching the Google account keeps music on the device.
- A music folder that Drive can't read in part shows the rest, as the gallery does.

Music:

- Playlist folders keep their own order. Track numbers from tags count only when the whole folder is one album.
- FLAC files in Drive and Cloud Storage show their title, artist and length without being played first.
- A cover shared by an album is loaded once, tags are saved together, and playing from the device no longer keeps the Wi-Fi awake.

Photos:

- Grey thumbnails and black pages after a few hours are gone: a thumbnail link that ran out is replaced for that picture.
- Shared links, folders that others shared and Cloud Storage are checked again on coming back to the app after an hour.
- Opening another folder stops the read of the one before and keeps what it found. Photo details already read stay.
- Photo details stop at once when the phone leaves Wi-Fi.
- Videos pause when the app is left. The screen stays on during a slideshow or a video.
- Big libraries need less memory and fewer writes. Sharing a photo already opened in full doesn't download it again.
- 75 unit tests (22 new).

## 0.6.1 (versionCode 11), 29 December 2026

- Open music folders one level at a time. Tap a track to play files in that folder, or use Play all and Shuffle to include subfolders.
- Show filenames immediately and read missing tags as tracks come into view. Slow Drive requests time out independently of playback.
- Use Next and Stop side by side in the mini player and on Now playing. Stop clears the queue and keeps the music folder and cache.

## 0.6.0 (versionCode 10), 29 December 2026

- Choose a separate music folder on a device, in Drive or in Cloud Storage. Every parent playlist includes its subfolders.
- Play or shuffle the folder, search by title, artist or album, and resume the queue. Android media controls work in the background.
- Read track tags, folder pictures, embedded artwork and matching LRC, SRT, VTT or TXT files. Cache streamed audio on the phone.

## 0.5.3 (versionCode 9), 12 December 2026

- The app has no ads any more, and no Remove ads purchase: the timeline, the albums, the viewer and Settings show only the
  app itself. Google's ads, consent and billing libraries are gone, and with them the advertising ID and billing permissions.

## 0.5.2 (versionCode 8), 2 November 2026

Big Drive folders no longer end with "Internal Error":

- **Smaller requests when Drive fails:** Drive answers some big requests (25 folders at once, pages of 1,000 files)
  with "Internal Error", or not in time, however often they're asked. Such a request is now asked twice, then split
  into a quarter of the folders and a quarter of the page (down to one folder in pages of 100), and the rest of the
  read stays that small.
- **One bad folder doesn't stop the read:** a folder Drive still fails on alone is left out, the rest is read, and the
  banner says "Read N photos and videos. Google Drive couldn't read 1 folder (error 500). Retry later." with Retry.
- Drive's 500 errors read "Google Drive had a problem on its side (error 500)…" instead of "Internal Error".
- 40 unit tests (3 new for the smaller requests and the folder left out).

## 0.5.1 (versionCode 7), 2 November 2026

Opening a folder no longer blocks the app or ends on one slow answer:

- **Reads in the background:** a new folder shows a progress bar with "N photos and videos found so far" under the top
  bar, and its photos and albums fill in as they're found (every 1.5 s, less often for big libraries). Tabs, Settings
  and the folder menu work meanwhile; until the first photo, the screen offers "Choose another folder".
- **Retries instead of failing:** each page Google is slow or busy with (timeouts, dropped connections, 429, 5xx,
  Drive's 403 rate limits) is asked again after about 1, 2, 4, 8 and 16 s, so a read rides out half a minute of
  trouble; screens like the folder picker try three times.
- **Keeps what it found:** a read that still fails keeps its photos on screen with "Stopped after N photos and videos"
  and Retry, and caches them. Leaving a half-read folder for another, or closing the app, caches the part read too;
  the folder opens with it next time and reads on. Settings says "Only part of the folder was read" for such a library.
- **Faster Drive reads:** each level of subfolders is read four requests at a time instead of one.
- The shared-link screen hides the keyboard when it opens the folder.
- Connecting again right after Disconnect no longer fails with "access has expired": a Connect tap drops the token
  Google Play services cached before the Disconnect and asks Google again, so the consent screen shows.
- 37 unit tests (5 new for retries and the parallel Drive read).

## 0.5.0 (versionCode 6), 31 October 2026

Two ways in that give JustPhotoViewer's Google Cloud project no access:

- **Open a shared link, no sign-in:** paste a Google Drive folder link shared with "Anyone with the link", or a public
  `gs://` path. The app opens it without a Google account. Drive requests carry the app's API key, which Google only
  accepts for the Drive API and this app's signing certificates; the key lives in the git-ignored `local.properties`
  (`drive.apiKey`). A short guide on the screen says how to share a folder or make a bucket public, with links.
  Settings shows "Shared link · No Google sign-in" with Sign in and Leave link, and "Change folder" goes back to the link screen.
- **Your own Google Cloud project:** five steps with direct links to the Cloud Console (project, Drive API, Google Auth
  Platform, Publish app, Desktop app client), then paste the client ID and secret. Sign-in runs Google's installed-app
  OAuth flow in the browser (PKCE, a one-time server on 127.0.0.1), so Google gives access to the person's own project.
  Tokens refresh with the stored refresh token; Disconnect revokes it, and the client stays for the next sign-in.
- The welcome screen groups both under "Rather not give JustPhotoViewer access?"; Settings › Google access has both rows.
- 32 unit tests (3 new for folder links and client IDs).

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
