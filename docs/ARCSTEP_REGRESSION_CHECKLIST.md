# Arcstep release regression checklist

Use an isolated Android 12 emulator or test phone, never a user's active launcher as a test fixture.

1. Install the known signed Arcstep 2.1.1 release. Set it as Home. Verify the package, certificate, and version.
2. Create a visible workspace change, pin two installed apps in the wheel, change one app's category, reorder categories and disable vibration.
3. Install the next APK **as an update**, without removing 2.1.1. Verify the HOME role and all five changes survive. Never attempt to upgrade using an unrelated debug signing certificate.
4. Open the wheel from center, near the top and near the bottom. Tap a folder, tap the animated Back button before the transition completes, and tap a visible app while it is still moving. The visible control/icon must resolve, not an invisible final slot. Repeat with system animations disabled and with one continuous hold/drag/release. Confirm the actual launched package, cancel on multitouch, and check the launcher does not crash.
5. Create a backup with layout/settings selected. Alter the workspace, pins, category, order and haptics, then restore. Verify the original settings come back. Restore a legacy backup without the wheel entry, verify current wheel preferences remain intact, and try restoring a wallpaper-only backup; the workspace/grid and wheel must remain unchanged.
6. Test an invalid or oversized wheel entry in an isolated backup archive; restoring layout should error before mutating launcher files. These checks do not constitute a full audit of inherited Lawnchair backup format/security.

JVM tests (requires JDK and Kotlin compiler): `arcstep-tests/run.sh`. They cover static geometry, transition hit targets, preference serialization and deferred close. Android runtime tests above are separate.
