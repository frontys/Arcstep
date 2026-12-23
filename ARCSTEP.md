# Arcstep 2.1.2

An unofficial launcher based on Lawnchair 15 Beta 3
(`505dbc40e6154c05158b5d0271c45f6a885a411b`). Upstream's Android Home activity,
app drawer, workspace, widgets, icons and backup facilities remain the launcher.
Arcstep adds a press-and-drag wheel to the empty-workspace touch handler.

## Usage

1. Install the APK. Package `dev.agafon.arcstep` is separate from Arcstep 1.x and
   upstream Lawnchair. Their home layouts will not migrate automatically.
2. On Samsung: **Settings → Apps → Choose default apps → Home app → Arcstep**.
   Choose **One UI Home** there to revert. No root or QuickSwitch required.
3. Hold an empty spot. Drag to an icon to open it, or release and tap an icon.
   Every menu uses a consistent clockwise layout, shifted as a whole to fit
   the screen. A phone shortcut is first in the Communication folder. The
   center × closes the root; the center ← of a folder returns to the root.
   Release over a folder to keep its second-level wheel open. “Ещё” opens a
   full list for longer folders. Entering and returning from each level animates
   in ~190 ms and respects the system animation-disabled setting.
4. The **Экран** slot opens normal home options (widgets, wallpaper and Home
   settings). **Меню Arcstep** controls vibration, order, manual categories and
   up to two direct pins. Assignments are stored on device. The wheel respects
   hidden apps and only shows apps from the active personal profile.

One UI still owns the system overview, status bar and lock screen.

## Rebuild

Use JDK 21, Android SDK 36.1 and Build Tools 36.1.0. Build the source at the
pinned upstream revision with its pinned submodule:

```sh
git clone --branch arcstep https://github.com/frontys/Arcstep.git
cd Arcstep
git submodule update --init --recursive
./gradlew assembleLawnWithQuickstepGithubRelease
```

For repeat installs signed by the same identity, use a persistent keystore with
the upstream `keystore.properties` setup. Signing keys and local signing configuration must never be committed.

The geometry and animation math smoke test is `arcstep-tests/GeometryTest.kt`; run together with
`lawnchair/src/app/lawnchair/arcstep/ArcGeometry.kt` via Kotlin/JVM.
Lawnchair and AOSP copyright and license notices remain in the upstream files.

## Security and privacy

The radial launcher uses Android's application catalog and local private preferences for categories and pins. It adds no network requests or permissions. Upstream Lawnchair capabilities remain, including optional notification and accessibility access, contacts/search, backups, and network-powered search suggestions and manual crash-report upload. Do not grant optional sensitive permissions unless you need the corresponding feature. No user records, profiles, account credentials, or signing keys are part of the Arcstep changes. The release APK was developer-signed; production distribution should use a dedicated protected release key. The source changes were statically reviewed, but this is not a comprehensive upstream/dependency or on-device security certification.

## Signed releases

The Arcstep signed APK workflow is manual, restricted to this fork’s arcstep branch and signing environment. The private signing key and password are environment secrets, never source files. Signed outputs are verified against the public certificate SHA-256 fingerprint and the Arcstep package name. After the first install of a release signed by this key, future releases with higher version codes use the same signing identity. Earlier debug-signed APKs cannot be updated in place.

2.1.1 fixes redundant removal of the radial overlay during Android touch cancellation by scheduling one guarded removal after dispatch.

2.1.2 includes an optional versioned wheel settings entry in layout/settings backups,
preserves existing wheel settings for older backups, avoids modifying the workspace for
wallpaper-only restores, and resolves discrete taps at visible animated icon positions.
The signed-build workflow optionally accepts an earlier signed artifact run ID to
exercise an in-place update and Home role on a disposable Android 12 emulator.
See [the regression checklist](docs/ARCSTEP_REGRESSION_CHECKLIST.md).
