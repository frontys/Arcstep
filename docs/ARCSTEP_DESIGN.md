# Arcstep design system — 2.1

Arcstep is a launcher first: it should not compete with the wallpaper, overwrite a user's layout, or make launching an app depend on animations. The radial menu is the signature interaction; the inherited workspace, folder, search and settings interfaces deliberately share a tonal system rather than a second accent.

## Foundation

- [Android color guidance](https://developer.android.com/design/ui/mobile/guides/styles/color): use Material You tonal roles, dynamic wallpaper/accent colors and legible foreground colors. Arcstep resolves its palette through Lawnchair's existing ThemeProvider and ColorTokens. Warm and cool wallpapers should both work. The wheel uses a subdued dark scrim with a high-contrast foreground; inactive and active states have different fill and outline.
- [Material 3 motion](https://m3.material.io/styles/motion/easing-and-duration) and [transitions](https://m3.material.io/styles/motion/transitions): a quick, eased expansion from the origin (~190 ms); a child wheel starts from the selected parent slot; returning starts at the opened wheel. No repeated spring bounce or continuously animating blur. System animation-disabled setting is honored.
- [Android accessibility](https://developer.android.com/guide/topics/ui/accessibility/apps): aim for at least 48 dp hit targets when the viewport allows; visible labels, semantic symbols, backup keyboard and touch routes. The menu is bypassed when touch exploration is active so standard Lawnchair accessibility is retained.
- [Lawnicons visual guidelines](https://github.com/LawnchairLauncher/lawnicons/blob/develop/docs/design_guidelines.md): consistent optical weight and recognizable monochrome symbols. Our category/control glyphs are locally drawn 24-unit vectors with a consistent rounded 1.9-unit stroke; shown app icons retain their launcher icons/theme.

## Spatial layout

Twelve root positions reserve two optional pins, nine category positions and one workspace-settings position. Empty positions are not drawn. The ring translates into the safe screen area as a unit; it does not rotate or clamp individual icon coordinates. A phone shortcut is sorted first in the Communication folder. Folders keep an independent center back control, and root has a close control. The visible icon and hit geometry are separate; hit regions shrink only when necessary to prevent collisions on small viewports. Labels and the hint chip avoid icon/control collisions.

Touch: hold and drag, or hold/release and tap. Back returns to the root rather than dismissing both levels. The “More” leaf opens a full list. Keep manual user overrides and icon packs available.

## Shared Launcher surfaces

- Rounded controls: Compose shapes 4/12/16/24/32 dp. Native dialog corner radius 28 dp; grouped search tile radius 12 dp.
- Folder previews, outlines and open folder surfaces use matching accent/neutral tones, not an unrelated color.
- The About and home settings version display use Arcstep branding while retaining Lawnchair credits. App drawer, home grid, wallpaper, dock, widgets and system navigation retain Lawnchair behavior and user settings. This is a visual foundation, not a replacement of Android or One UI.

## Acceptance

Verify first/second level movement and return on Android; test corners, top/bottom, landscape, narrow layouts, reduced motion, contrast with light/dark wallpapers, and touch selection. Pure geometry regressions belong in `arcstep-tests/GeometryTest.kt`. Actual Samsung behavior must still be checked on device.
