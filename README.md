# HyperIcons

One-screen Android app that turns an icon pack (Arcticons or any CandyBar-based
pack) into a HyperOS/MIUI `.mtz` theme and applies its icons.

## Why

Applying an icon pack on HyperOS today means two extra apps: **Peafowl** to
build the theme, **MTZ Tester** to apply it. HyperIcons collapses that into a
single step — pick icons, tap **Apply**, done.

## How it works

1. Discovers installed icon packs and parses their `appfilter.xml`.
2. Lists launchable apps and share-sheet targets, auto-matches by component.
3. Unmatched apps get a **Pick** button that opens the icon pack's own picker —
   search/browse, tap the icon you want.
4. Choices persist in a local Room DB, so on the next run only *new* apps need
   attention.
5. **Apply** builds an icons-only `.mtz` (activity-qualified PNGs plus a
   per-package fallback so Quick Share / Print / Xiaomi Share resolve). Older
   Themes builds use `ApplyThemeForScreenshot`. When that entry point is absent,
   supported HyperOS builds can apply through the always-on-display renderer.
6. **Wallpaper** FAB deep-links to HyperOS's super wallpaper list
   (`theme://zhuti.xiaomi.com/superwallpaperlist`) so you can pick Saturn /
   Faraway Rings / etc. right after applying.

## Build

JDK 17 or 21, Gradle 8.9, and the Android SDK with platform 34.

```bash
# one-time: generate the gradle wrapper (needs a system gradle 8.x)
gradle wrapper --gradle-version 8.9

# build + install debug
./gradlew installDebug
```

Or open the project in Android Studio and hit Run.

## Install + run

1. Install an icon pack on the device (Arcticons from F-Droid or Play).
2. `adb install -r app/build/outputs/apk/debug/app-debug.apk`
3. Launch **HyperIcons**, tap **Pick** for any app marked *unmatched*, then tap
   **Apply**.

## HyperOS 4 setup

Themes 3.4.1.25-global removed the legacy apply activity. HyperIcons has an
experimental alternative using Xiaomi's existing AOD renderer. It requires an
enabled **Always-on display** and this one-time permission from a computer:

```bash
adb shell pm grant de.bitbin.iconpacker android.permission.WRITE_SECURE_SETTINGS
```

Tap **Apply**, turn the screen off for about five seconds, then unlock and return
to HyperIcons. Success is reported only after the active icon archive matches
the prepared archive. No root, replacement Themes APK, or launcher data reset is
required. The renderer restores the previous AOD settings after its transaction.

This path saves the current archive before changing anything, preserves existing
icons that the selected pack does not cover, verifies the staged bytes, and
replaces the active file by an atomic rename. **Menu → Restore previous icons**
uses the same screen-off flow to restore the exact previous archive. **Cancel
pending apply** restores AOD settings if you have not turned the screen off yet.
If an apply has not completed within two minutes, reopening HyperIcons cancels
it and reports the result.
Skipped apps also keep their currently applied icons.

Device validation targets Xiaomi 17 Ultra, OS4.0.3.0.XPAMIXM, Android 17, Themes
3.4.1.25-global, and AOD 22455101. Other firmware versions can change this private
renderer interface. The app leaves the existing icons in place if staging or
integrity checks fail. The ordinary Themes store apply path and its rights
checks are not used by this route.

On-device checks verified a test app changing from its original icon to a themed
icon and back, exact restoration of the original archive, cancellation, and
rejection of a deliberately corrupted staged archive. All 571 existing icon
entries remained unchanged during the isolated test.

## Known rough edges

- A handful of share-sheet targets declare their own `android:icon` and bypass
  MIUI's theme hook — those stay unthemed regardless of `.mtz` content.
- No preview thumbnails in the `.mtz`. Theme manager will show a blank tile.
- The per-wallpaper detail activity is non-exported, so the Wallpaper FAB lands
  on the list — one more tap to pick a specific super wallpaper.
