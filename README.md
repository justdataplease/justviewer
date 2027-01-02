# DriveViewer

Your Google Drive and Google Cloud Storage photos in a fast, Google Photos-style gallery. Pick any Drive folder or Cloud
Storage path; its photos and videos fill a timeline, and its subfolders become albums. DriveViewer only reads. It never
uploads, changes, moves or deletes anything in Drive or Cloud Storage.

**Music** plays a separate folder from the device, Google Drive or Cloud Storage. The music folder and the photo
gallery can be changed independently. When the music folder lies inside the gallery's folder, its album covers (`cover.jpg`,
`folder.png`, `front.webp` or a picture named after its folder) stay out of the timeline and the albums. A folder that also
holds other pictures, such as covers named after a track, keeps all of them.

Called JustViewer until 0.3.0 and JustPhotoViewer until 0.6.1. The package (`com.justdataplease.justviewer`), this folder
and the GitHub repository keep the first name so Google sign-in and updates keep working.

Part of the justdataplease Android suite (graphite and coral, Albert Sans).

## What it does

Two buttons, **Images** and **Music**, stay at the bottom of the screen (at the side when the phone is turned). Each
section stays where you left it, and the app opens on the one used last. Images holds Photos, Albums and Search; Music
holds Folders, Albums and Search. In both, the folder's name at the top opens the recent folders, and pulling down checks
for changes.

- **Timeline** of every photo and video in the chosen folder and its subfolders, newest first, with Today / Yesterday / day
  headers. Pinch to switch between 2, 3, 4, 6 and 9 columns (6 and 9 group by month).
- **Fast scroll** thumb with a month label, **On this day** cards from earlier years, pull to refresh.
- **Viewer**: swipe between photos, pinch and double-tap zoom (the original loads for deep zoom), swipe down to close,
  slideshow, video playback (streamed from Drive), animated GIFs.
- **Info**: date taken, size and megapixels, camera, ƒ-number, shutter, focal length and ISO, location (opens Maps), folder.
- **Albums** from subfolders, plus Favorites, Videos, Screenshots and Archive.
- **Search** by file name, folder, camera, month, year or kind, plus Google Drive's own full-text search.
- **Select** with a long press, drag to extend, or tap a day to take it all; then share, save to the phone, favorite or
  archive. Favorites and Archive are kept on the phone only.
- **Folders**: browse My Drive, Shared with me and shared drives, search folder names, and switch between recent folders.
- **Cloud Storage**: browse your Google Cloud projects, then a project's buckets and their prefixes as folders, or type
  a bucket, `gs://bucket/folder/` path or Console link. Open any of them as the library. Public buckets work without
  signing in.

The date taken comes from the camera's EXIF time, then from file names such as `IMG_20190714_152133.jpg`, then from
Drive's created/modified dates.

Cloud Storage keeps no photo metadata or thumbnails, so DriveViewer makes its own:

- Grid previews come from the JPEG's embedded EXIF thumbnail (one 96 KB range read), otherwise from the original shrunk
  on the phone; videos show a frame a tenth of the way in. Previews stay in the image cache.
- On Wi-Fi, a background pass reads each JPEG's first 96 KB once for its camera date, camera, settings and place
  (Settings → Read photo details). Until then dates come from file names, the upload's preserved file time
  (`goog-reserved-file-mtime`) or the upload time.

## What a check loads

The library stays on the phone and opens from there. The first read lists the whole folder. After that:

- **Your own Drive folders and shared drives:** DriveViewer asks Drive only for the changes since the last check, one
  small request when there are none. It does so when a folder is opened or you come back to the app, at most once a
  minute. A folder that was moved in is listed by itself. The whole folder is listed again when you choose the open
  folder once more in the picker, and once after the phone's time zone changes, as camera dates have no zone. When a
  check for changes finds none, nothing is redrawn and only the time of the check is saved.
- **Folders that others shared, shared links and Cloud Storage:** these have no dependable list of changes, so the folder
  is listed again after an hour or on pull to refresh. Previews and details already on the phone stay.
- Drive's thumbnail links last a few hours. A new one is fetched only for a picture that isn't on the phone yet.

## Music folders

Tap **Music** at the bottom of the screen. Choose **This device**, **Google Drive**,
**Cloud Storage** or **Shared link**. The device option uses Android's folder picker and needs no Google account.
The last six folders are in the menu under the folder's name. Each keeps its list on the phone, so going back to one
shows it at once and only checks for changes.
When browsing cloud folders from the gallery, **Use this folder for music** works directly from the picker.

- **Folders**: tap a folder to see its immediate subfolders and tracks. Use **Back** to return or tap a folder in the
  path to go up to it. Tap a track to play from that point in the current folder.
- **Albums**: every folder that holds tracks, with its cover.
- **Play all** and **Shuffle** include every track in the current folder and its subfolders. **Search** checks filenames,
  folder names and saved titles, artists and albums in all of the music; every word has to match. Playback from search
  uses only the matching tracks.
- **Next** skips a track. **Pause** keeps your place. **Stop** ends playback and clears the queue. These controls
  are available in both the mini player and **Now playing**. Tap the mini player for seeking, repeat, lyrics and
  the queue. Playback continues with the screen locked. The app periodically saves your position and restores
  the queue paused after a restart.
- Save a picture with the same base name as a track, or use `cover.jpg`, `folder.png` or `front.webp` for an album.
  Subfolders can inherit a parent cover. The player also reads embedded album art.
- Put UTF-8 lyrics next to a track with the same base name, such as `01 Song.mp3` and `01 Song.lrc`.
  LRC, SRT, WebVTT and plain TXT work. **Now playing** opens with the lyrics, and the button at the top switches
  between lyrics and cover. To open with the cover, turn off **Always show lyrics** in Settings. Timed lyrics follow the
  song and keep the screen on. Scroll to read ahead, and they follow again after ten seconds. Tap a timed line to seek.
- **Translate with Google**, beside the lyrics button and in Settings, puts an English or Greek translation under each
  line (see *Translated lyrics*).
- Refresh checks for changed files, in Drive only for the changes (see *What a check loads*). A song keeps its tags and
  its cached sound until the sound itself changes. Tracks show filenames immediately. The app reads missing tags for visible tracks
  in the background. A slow or unreadable track keeps its filename. For Drive and Cloud Storage, **Read track details**
  uses up to 256 KiB of audio per visible track on unmetered connections. Turn it off in Settings
  to read cloud tags only during playback.
- The app saves the index and tags. A 128 MiB image cache holds covers and a separate 512 MiB cache holds recently
  streamed audio and lyrics.
  Android can reclaim cache space, and an uncached part of a track still needs a connection.
  **Choose another folder → Forget all folders and clear the music cache** stops playback, releases device access and clears
  the lists, queue, tags, covers and cached audio. Disconnect also clears the gallery and photo cache.

## Translated lyrics

A translation beside the song goes first: `01 Song.en.lrc` or `01 Song.el.lrc` next to `01 Song.lrc`, the same file with
only the words translated. The app shows it when English or Greek is chosen, and Google's translator isn't used for that
song. [docs/LYRICS-TRANSLATIONS.md](docs/LYRICS-TRANSLATIONS.md) has the format.

For every other song, Google Translate powers the translation, through
[ML Kit](https://developers.google.com/ml-kit/language/translation), Google's free translator for apps
([Cloud Translation](https://cloud.google.com/translate) is its online sister). It is a machine translation made for simple
texts, so expect the meaning of a line, not poetry.

- It runs on the phone: the lyrics are sent nowhere, there is no key or account, and it works offline. ML Kit does send
  Google usage figures, such as the languages and how long it took.
- Each language needs one download of about 35 MB (45 MB on the phone), and the player asks first. English is built in.
  Translating between two other languages, such as Spanish to Greek, goes through English and needs both.
  Settings → On this phone removes them.
- The language of the lyrics is recognised. In a song with Greek and other lines, only the lines not in your language are
  translated. Greek written in Latin letters can't be translated.
- ML Kit starts with the first translation, not with the app. Translations of the last 50 songs stay in memory until the app
  closes. They aren't saved, as Google's terms are against keeping copies.

Chrome's own Translator API isn't open to apps: Android's WebView has it switched off. The addresses that Chrome and other
tools use behind the scenes are closed to apps by Google's terms.

## Google sign-in

Access uses Google Play services' authorization client with `drive.readonly` and, once Cloud Storage is opened,
`devstorage.read_only` plus `cloudplatformprojects.readonly` for the project list; each is asked for the first time it is
needed. No client id or secret is compiled in: Google matches the app by package name and signing certificate to an Android OAuth client. The setup
(project, clients, consent screen, test users) is in [docs/GOOGLE-CLOUD-SETUP.md](docs/GOOGLE-CLOUD-SETUP.md).

## Building

JDK 17+ and the Android SDK (compile SDK 36).

```
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Debug builds use the suite's shared debug key when `../artifacts/suite/signing/debug.keystore` exists (or
`-Pjustviewer.debugKeystore=<path>`); that certificate is registered with Google, so Drive sign-in works in debug builds.

Release signing reads `ANDROID_KEYSTORE_PATH`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` and
`ANDROID_KEY_PASSWORD`, or a git-ignored `signing.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`).

```
./gradlew :app:assembleRelease :app:bundleRelease
```

The translation library takes most of the APK. The app is built for the two phone processors only (`arm64-v8a`,
`armeabi-v7a`); an x86 emulator needs an image that runs ARM apps, as Google's do since Android 11.

### Sample library

Without a Google account, the debug build's welcome screen offers **Try with sample photos**: about 300 generated
pictures in folders, drawn on the phone. Any build opens it with
`adb shell am start -n com.justdataplease.justviewer/.MainActivity --ez demo true`.

## Layout

| Path | What |
|---|---|
| `app/src/main/java/.../drive` | Drive REST client, authorization, folder scan |
| `app/src/main/java/.../gcs` | Cloud Storage JSON API client, paths, previews and EXIF reading |
| `app/src/main/java/.../data` | Model, date-taken rules, grouping, albums, search, on-phone cache |
| `app/src/main/java/.../music` | Folder playlists, track metadata, lyrics and their translation, saved queue and Media3 playback service |
| `app/src/main/java/.../ui` | Compose screens: grid, viewer, albums, search, folder picker, settings |
| `app/src/main/java/.../demo` | The generated sample library |
| `app/oauth` | The Android OAuth client files from Google Cloud (ids only, no secrets; nothing reads them) |
