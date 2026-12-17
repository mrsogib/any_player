# Any Player

Android video / audio player. **Kotlin**, pure Android framework UI (no AndroidX UI libraries).
The only library family is AndroidX Media3 (ExoPlayer), exactly as before. Nothing was added for Kotlin
(no core-ktx, no coroutines, no appcompat). `kotlin-stdlib` comes automatically with the Kotlin compiler plugin.
Version numbers are unchanged (versionCode 2, versionName 2.0): treat this as the initial Kotlin version.

## Build
Same as before: push to GitHub, the Actions workflow builds the APK. Local: `./gradlew assembleDebug`.
Gradle changes: Kotlin plugin added, `jvmTarget 17`, and the compiler flag
`-opt-in=androidx.media3.common.util.UnstableApi` (Java only warned about Media3's unstable API, Kotlin refuses without it).

### Build tools update (old / outdated Gradle notice)
GitHub Actions showed a notice that Gradle 8.4 was out of date. The three build tools were updated together, because
they must match each other:

| Tool | Before | Now | Where |
|---|---|---|---|
| Gradle | 8.4 | 8.13 | `.github/workflows/build.yml` |
| Android Gradle Plugin | 8.2.0 | 8.13.2 | `build.gradle.kts` |
| Kotlin plugin | 1.9.22 | 2.0.21 | `build.gradle.kts` |

Also changed: `kotlinOptions { }` (deprecated in Kotlin 2.x) became `kotlin { compilerOptions { } }` in
`app/build.gradle.kts`; same settings (JVM 17, Media3 opt-in). The app's own code, `compileSdk 34`, `targetSdk 34`,
`minSdk 24` and the Media3 version are untouched. App version numbers are untouched (versionCode 2, versionName 2.0).
AGP / Gradle **9.x** was not used on purpose: it changes how Kotlin is built in (project structure change), so it needs
its own careful step. If a "newer Gradle available" notice still shows, that is why; it is only a notice.
If this first build after the update fails, the error text tells which of the three tools to adjust.

## Source map (`app/src/main/java/com/example/unifiedplayer`)
| File | Job |
|---|---|
| MainActivity | Media list (tree / folder view), search, selection, link play |
| PlayerActivity, PlaybackService | Player screen and the service that owns ExoPlayer |
| SettingsActivity | Settings |
| **FoldersActivity** (new) | Folders page: tick boxes, strike-through, Add / Remove / Show / Hide |
| **FolderPickerActivity** (new) | Visual folder browser used by Add |
| **FolderRules** (new) | Rules storage and "what is visible" logic |
| **Library** (new) | MediaStore scan + file-system scan of chosen folders |
| Prefs, Util, MediaFile, PlayQueue, ThumbLoader, PullRefreshLayout, SpeedSlider | helpers |

## Folder management
Open it from the view menu (top bar) -> **Manage folders**, or Settings -> List -> Manage folders.

The Folders page is **your own list**. It starts empty and does **not** list every normal folder of the phone.
It holds only: folders you **Add** with the folder browser, and folders that have a Show / Hide setting
(for example a folder you hid with a long press in the main list: it appears here with a strike-through).
Its purpose: pick folders (especially ones that contain a `.nomedia` file but have videos) and decide Show or Hide.

**Bottom menu, 4 buttons:** Add, Remove, Show, Hide. Remove / Show / Hide act on the ticked rows (dimmed when
nothing is ticked). Every row has a tick box; "Select all" is above the list.

* **Add** opens a visual browser: tap through storage -> folders, then **Add this folder**. Folders with a
  `.nomedia` file are marked. Add only puts the folder in the list; it does not change what the main list shows.
* **Show**: the folder is always shown, **even with a `.nomedia` file**, even when the `.nomedia` switch is off.
  Pressing Show again later never removes the folder from the list.
* **Hide**: the folder is not shown. Its name is **struck through** in the list.
* **Remove**: only takes the folder out of the list and clears its Show / Hide setting, so it behaves normally again.
  Files on the phone are never touched.
* A setting covers the folder and everything below it; the most specific one wins.
* **Show .nomedia folders (switch):** only in Settings -> List (one place). Off (default): folders with a `.nomedia`
  file are skipped. On: the whole storage is scanned for them (slower refresh). A folder set to Show ignores the switch.
* Old settings kept: long-press a folder -> "Hide folder" (same as Hide), and "Show hidden folders" in
  Settings -> List (peek at hidden folders, default off).
* Needs "All files access" (already requested by the app) to browse and scan arbitrary folders.
* Limits: files found only by the folder scan have no `content://` address, so Share skips them.

## Other new options
* **Theme:** follows the phone's light / dark mode by default (dark = Black AMOLED). Settings -> Appearance can
  force one theme.
* **Online link button:** not in the top bar by default. Settings -> List -> "Show online link button in top bar".

## App files
The app saves nothing but its private settings, so no `AnyApps` folder is created. Subtitles are added by hand:
put the file next to the video with the same name, or pick it in the player (Subtitle button -> Open subtitle file).
If the app ever saves files, they go to `AnyApps/AnyPlayer/`.

## Look and speed
* Play button (bottom right): blue circle, white triangle drawn 2x bigger than before (`ic_fab_play.xml`, 48dp inside the 64dp button).
* Popup menu (view menu): its width is calculated from the longest label (an automatic width came out about 3x too wide), short labels ("Sort: title", "Ascending"),
  smaller text and padding.
* Settings lists have divider lines between rows, on the main page and inside each section.

### How refresh / start works, and why it is fast now
1. **Start:** the last complete list (MediaStore files + files of added / Show folders, incl. `.nomedia` ones) is read from
   `files/library_cache.bin` and shown at once. Before, the list lived in memory only, so after closing the app the
   added folders showed nothing until a refresh (the folder scan had to run again from zero).
2. **Background scan** (low priority thread): MediaStore query, then, only if needed, the file-system scan of added / Show
   folders (and of the whole storage when the .nomedia switch is on). The result replaces the saved list and is saved again.
3. **Incremental folder scan:** for added / Show folders the app remembers each folder's "last changed" time. A folder whose
   time is unchanged is not listed again and none of its files are touched; its files come from the previous result.
   Only changed folders are read (a folder's time changes when a file or sub-folder is added, removed or renamed in it).
   Limit: replacing a file by another with the same name does not change the folder's time, so such a file shows its old
   duration until its folder changes for another reason.
4. **Remembered per-file details:** duration / resolution of folder-scanned files are read once (slow call) and kept in the
   saved list, so the next scans only read NEW or changed files. Fewer storage calls per file and per folder; `.nomedia`
   is checked only where needed.
5. **Thumbnails** of files MediaStore does not know are kept as small JPEGs in the app's cache folder (`cache/thumbs`).
   Android may clear that folder when space is low; they are then made again.
* A deleted file can stay in the list until the background scan of that start finishes (a second or so).
* The Folders page no longer rescans every time it opens (each change on it rescans).

## Navigation bar buttons in the light theme (fix)
Problem: in the light theme the phone's bottom navigation buttons (back / home / recent) stayed white on a white bar,
so they could not be seen. Cause: the light theme asked for dark *status bar* icons only; nothing asked for dark
*navigation bar* icons.
Fix: `Util.applySystemBars()` tells the phone to use dark icons in the light theme and white icons in Dark / AMOLED. It runs
right after `setContentView` in MainActivity, SettingsActivity, FoldersActivity and FolderPickerActivity, so it follows
the chosen theme (system / forced) and also after the theme is changed in Settings.
* Android 11+: `WindowInsetsController` appearance flags. Android 8.0-10: `SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR`.
* Android 6 - 7.x cannot draw dark navigation icons at all, so there the light theme uses a black bar (white icons stay visible).
* The player screen is always dark (transparent bars, white icons), so it needs no change.

## Pull to refresh (release to refresh)
`PullRefreshLayout.kt`: the refresh starts only when the finger is lifted while the list is pulled down past the
threshold. Holding the pull does not start it; pulling down and then moving back up cancels it (also when lifted while
still slightly pulled); a cancelled touch never refreshes. Threshold, pull distance and spinner are unchanged.

## Android versions (6 to 16)
`minSdk 23` (Android 6.0; was 24), `targetSdk 34`, `compileSdk 34`. Found and fixed while checking every version:
| Android | Problem | Fix |
|---|---|---|
| 6 | App would not install (minimum was 7.0); icon used a gradient inside a vector, which Android 6 cannot draw | `minSdk 23`; solid-blue icon in `mipmap-anydpi`, gradient icon moved to `mipmap-anydpi-v24` |
| 6 - 7.x | Dark navigation icons do not exist | Light theme uses a black navigation bar there |
| 10 | Rename and the folder scan failed (scoped storage, no "All files access" yet) | `android:requestLegacyExternalStorage="true"` (ignored by Android 11+) |
| 12+ | Starting the foreground service from the background can be refused and crash | `startForeground` wrapped in try / catch in `PlaybackService`; playback goes on |
| 13+ | Notification permission was never asked if media permission was already granted | Asked once on its own (`needNotifPerm` in MainActivity) |
Checked and fine (no change): runtime storage permission (6-12), media permissions (13+), PiP (guarded for 8.0+),
display cutout (guarded for 9+), foreground service type + permission (14+), system broadcast receiver (14+),
back button (`onBackPressed` still works because targetSdk is 34, so Android 15/16 do not force the new edge-to-edge
layout or predictive back). Not tested on real phones: please try one Android 6-7, one 8-10 and one 11+ phone.

## Tap animation fix
Cause: the ListView's own selector kept its press highlight on screen after the list content changed, so the
colour of the tapped row stayed visible inside the folder you opened.
Fix: the selector is switched off; every row has its own ripple (`foreground` in `row_item.xml`, or created in code
for the new pages). The press state of rows is also cleared whenever the list content changes (`Util.clearListPress`),
when a row is recycled, and when a toolbar button is hidden (`setVis` in MainActivity).

## Other bugs fixed during the conversion
* Scans that finished out of order (pull-to-refresh + permission result + rename) could show old data: stale scans are dropped.
* Opening a folder kept the old scroll offset: a folder now opens at the top and going back restores the old position.
* After granting "All files access" in system settings the list was not rescanned: it is now.
* Share of non-MediaStore files could crash (see Limits).
* A refresh that ended could hide the spinner of a refresh that had just started.
* The link dialog's text field had no text input class.
* Navigation inside a folder that was just hidden / removed returns to the top instead of showing an empty list.

## Icon
Adaptive icon: the launcher fills its whole shape with the blue gradient (no white plate around it). The play + pause
symbol is centred, 90% of its previous size (about 47% of the visible width), and the gap between the triangle and the
bar is as wide as the bar. Files: `res/drawable/ic_launcher_background.xml`, `ic_launcher_foreground.xml`,
`res/mipmap-anydpi-v26/ic_launcher.xml`; `res/mipmap-anydpi-v24/ic_launcher.xml` is the plain gradient version for Android 7.0-7.1, and `res/mipmap-anydpi/ic_launcher.xml` is a solid-blue version for Android 6 (vector gradients need Android 7.0).
