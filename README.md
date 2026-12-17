# Any Player

Android video / audio player. **Kotlin**, pure Android framework UI (no AndroidX UI libraries).
The only library family is AndroidX Media3 (ExoPlayer), exactly as before. Nothing was added for Kotlin
(no core-ktx, no coroutines, no appcompat). `kotlin-stdlib` comes automatically with the Kotlin compiler plugin.
Version numbers are unchanged (versionCode 2, versionName 2.0): treat this as the initial Kotlin version.

## Build
Same as before: push to GitHub, the Actions workflow builds the APK. Local: `./gradlew assembleDebug`.
Gradle changes: Kotlin plugin 1.9.22 added (matches AGP 8.2.0), `jvmTarget 17`, and the compiler flag
`-opt-in=androidx.media3.common.util.UnstableApi` (Java only warned about Media3's unstable API, Kotlin refuses without it).

> The Kotlin files were converted and written without a compiler available. If the first build shows an error,
> send the log and it will be fixed.

## Source map (`app/src/main/java/com/example/unifiedplayer`)
| File | Job |
|---|---|
| MainActivity | Media list (tree / folder view), search, selection, link play |
| PlayerActivity, PlaybackService | Player screen and the service that owns ExoPlayer |
| SettingsActivity | Settings |
| **FoldersActivity** (new) | Folders page: tick boxes, strike-through, switch, Add / Remove / Show / Hide |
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
* Play button (bottom right): blue circle with a white symbol, visible on light and dark themes.
* Popup menu (view menu): tighter rows and narrower, less empty space.
* Settings lists have divider lines between rows, on the main page and inside each section.
* Refresh speed: `.nomedia` is now checked only for folders that need it (each check is a slow storage call). With the
  .nomedia switch on, refresh also walks the whole storage, which takes longer.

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
Adaptive icon (symbol size: 52.5% of the visible width): the launcher fills its whole shape with the blue gradient (no white plate around it) and the
play + pause symbol is centred, 52.5% of the visible icon width (75% of the earlier size). Files: `res/drawable/ic_launcher_background.xml`,
`ic_launcher_foreground.xml`, `res/mipmap-anydpi-v26/ic_launcher.xml`; `res/mipmap-anydpi/ic_launcher.xml` is the
plain version for Android 7.0-7.1.
