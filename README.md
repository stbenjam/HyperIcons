# HyperIcons

One-screen Android app that turns an icon pack (Arcticons or any CandyBar-based
pack) into a HyperOS/MIUI `.mtz` theme and applies its icons.

## Why

HyperIcons combines icon selection, theme generation, and icon application in
one app. On supported HyperOS 4 devices, applying icons requires a one-time ADB
setup and briefly turning the screen off after tapping **Apply**.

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
# one-time: generate the gradle wrapper (needs Gradle 8.9)
gradle wrapper --gradle-version 8.9

# build + install debug
./gradlew installDebug
```

Or open the project in Android Studio and hit Run.

## Install + run

1. Install an icon pack on the device (Arcticons from F-Droid or Play).
2. `adb install -r app/build/outputs/apk/debug/HyperIcons.apk`
3. On HyperOS 4, complete the one-time setup below before applying icons.
4. Launch **HyperIcons**, tap **Pick** for any app marked *unmatched*, then tap
   **Apply**.

## HyperOS 4 setup

Themes 3.4.1.25-global removed the legacy apply activity. HyperIcons has an
experimental alternative using Xiaomi's existing always-on-display (AOD)
renderer. Installing the APK alone is not enough to use this route.

### One-time setup

1. Install HyperIcons on the phone.
2. On the phone, enable **Developer options**, then **USB debugging**. Menu
   locations vary by device; see the [Android setup instructions](https://developer.android.com/tools/adb#Enabling).
3. Install [Android SDK Platform Tools](https://developer.android.com/tools/releases/platform-tools)
   on a computer to get `adb`, then connect the phone by USB. Unlock the phone
   and accept the debugging authorization prompt for that computer.
4. Run the following command on the computer to grant HyperIcons permission to
   temporarily change the AOD settings:

```bash
adb shell pm grant de.bitbin.iconpacker android.permission.WRITE_SECURE_SETTINGS
```

After the grant succeeds, you can disconnect the computer and turn **USB
debugging off**. HyperIcons uses the granted permission directly; an active ADB
connection is not needed for subsequent applies. If you uninstall and reinstall
HyperIcons, grant the permission again.

### Apply and restore

Enable **Always-on display** in the phone's Settings before applying icons.
Tap **Apply**, turn the screen off for about five seconds, then unlock and return
to HyperIcons. Success is reported only after the active icon archive matches
the prepared archive. No root, bootloader unlock, replacement Themes APK, or
launcher data reset is required. The renderer restores the previous AOD settings
after its transaction.

This path saves the current archive before changing anything, preserves existing
icons that the selected pack does not cover, verifies the staged bytes, and
replaces the active file by an atomic rename. **Menu → Restore previous icons**
uses the same screen-off flow to restore the exact previous archive. **Cancel
pending apply** restores AOD settings if you have not turned the screen off yet.
If an apply has not completed within two minutes, reopening HyperIcons cancels
it and reports the result.
Skipped apps also keep their currently applied icons.

If no custom icons are active (`/data/system/theme/icons` is missing, for example
after a firmware update or after applying the default theme), the renderer installs
the prepared archive directly, still guarded by the staged-hash check. There is no
previous archive to back up in that case; to return to stock icons, apply the
default theme in Themes.

### Compatibility

This route has been verified on these devices and builds:

| Device | HyperOS Global | Themes | AOD | |
| --- | --- | --- | --- | --- |
| Xiaomi 17 Ultra, Android 17 | `OS4.0.3.0.XPAMIXM` | `3.4.1.25-global` | `22455101` | original route |
| Xiaomi 17 Ultra, Android 17 | `OS4.0.6.0.XPAMIXM` | `3.4.1.34-global` | `22461101` | updated route (see below) |
| REDMI Note 15 Pro+ 5G, Android 17 | `OS4.0.9.0.XPREUXM` | `3.4.1.31-global` | `22458301` | updated route, from stock icons |

AOD 22461101 added a reflection deny-list to Xiaomi's MAML engine
(`ActionCommand.isReflectionClassDenied`): `java.io.*`, `java.nio.file.*`,
`java.net.*`, `java.lang.reflect.*`, `javax.crypto.*`, `sun.misc.*`, plus exact
classes such as `java.lang.Runtime` and `android.os.Process`. The original
manifest hashed files through `java.io.File` objects, so it logged
`reflection access denied` and never committed. The updated manifest hashes
files by path through `android.os.ProcessImpl.readFileAsBytes` +
`java.security.MessageDigest` (SHA-256) + `miui.util.HashUtilsCompat.toHexString`
and keeps using `miui.theme.ThemeFileUtils` and `android.system.Os` for the
copy/rename — all outside the deny-list. Verification hashes changed from
SHA-1 to SHA-256; applies and restores are fully compatible either way.

It is not yet verified on every HyperOS 4 phone. Other devices need a compatible
Xiaomi AOD renderer, and firmware updates can change this private interface.

The app leaves the existing icons in place if staging or integrity checks fail.
The ordinary Themes store apply path and its rights checks are not used by this
route.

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
