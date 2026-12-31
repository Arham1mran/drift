# Drift

A set of Android live wallpapers that react to the phone they're living on.

Everything is drawn procedurally with plain `Canvas` — no OpenGL, no image assets, no dependencies
at all.

## Styles

Pick one from the chips at the top of the settings screen.

| Style | Look | What a tap does |
| ----- | ---- | --------------- |
| **Drift** | Depth-layered particle field, colour follows the clock | Twin shockwave rings + a burst of white sparks |
| **Aurora** | Northern-lights curtains over a star field | Pushes a travelling bulge along the curtains |
| **Warp** | Flying through a star field, real 3D projection | Punches the throttle — streaks stretch out |
| **Rain on Glass** | Raindrops on a window over blurred city lights | Wipes the glass clear |
| **Snow Globe** | Snow falls and piles into a drift | Blows the snow apart |
| **Sakura** | Cherry blossoms falling past a soft moon | A gust that scatters petals and sets them spinning |
| **Neon Grid** | Synthwave: banded sun over a scrolling grid | Shockwave lights up the grid lines it crosses |
| **Digital Rain** | Falling glyph columns | Nearby columns flash, surge, and tear sideways |
| **Bubble Pop** | Cartoon blobs rattling around like marbles in a tray | Blobs burst into confetti; near misses get shoved |

## Two kinds of tilt

This is the thing worth knowing about the codebase, because getting it wrong made the first version
feel broken.

Android's gravity sensor reports the *reaction* force, so a phone **held upright reads +9.81 on y**.
Treating that raw value as "tilt" pins it at 1.0 the entire time you're holding the phone normally —
which meant a constant phantom force in every scene (and Bubble Pop's blobs floating upward forever).

So `Env` exposes two separate things, and scenes pick deliberately:

- **`gx`/`gy` — absolute gravity**, in screen space. Which way is *actually* down. Upright it's
  `(0, 1)`; flat on a table it's `(0, 0)`, because gravity is straight into the glass and has no
  component in the screen plane. Used by anything that should physically fall: Bubble Pop,
  Rain on Glass, Snow Globe.
- **`tx`/`ty` — relative tilt**, measured against a slow-moving average of how you've *just* been
  holding the phone (~2.5s time constant). Rests at `(0, 0)` at any angle and recentres itself.
  Used for parallax and lean: Drift, Aurora, Warp, Sakura, Neon Grid, Digital Rain.

Sensor axes are fixed to the physical device, so both are remapped through the display rotation —
otherwise landscape swaps x and y.

There's also **`shake`** (0..1), derived from how fast the down-vector is swinging. Snow Globe uses
it to throw the settled drift back into the air; Bubble Pop uses it to rattle the blobs.

## Battery

A live wallpaper redraws whenever the home screen is visible, so it has three levels of restraint:

1. **Automatic** — everything thins out as the battery drains, and below 15% unplugged the frame
   rate drops to 30fps. Fewer objects both *looks* calmer and costs less power, so it gets cheaper
   exactly when the phone can least afford it. (Toggle: *React to battery*.)
2. **Battery saver** — forces 25fps and caps object counts regardless of charge.
3. **Turn off live wallpaper** — unbinds entirely and restores your default wallpaper. The only way
   to spend exactly zero. Nothing is uninstalled; *Set as wallpaper* puts it back.

Rendering also stops completely whenever the wallpaper isn't visible.

## Lock screen

A live wallpaper only reaches the lock screen if nothing else is bound there. MIUI/HyperOS ships a
separate lock wallpaper (the Pictorial carousel) which sits on top and wins. **Show on lock screen**
clears `FLAG_LOCK` so the lock screen falls back to the system wallpaper. If the carousel reclaims
it, also turn off *Settings → Wallpaper → Wallpaper carousel*.

## Layout

The engine owns the frame loop, sensors and settings; each look is a swappable `Scene`. Adding a
style means writing one `Scene` and adding one line to the `Style` enum — the settings chips build
themselves from it.

```
Drift/
├─ app/src/main/
│  ├─ java/com/arham/drift/
│  │  ├─ DriftWallpaperService.kt   Engine: frame loop, sensors, tilt maths, touch, prefs
│  │  ├─ Scene.kt                   Scene interface, Env (phone state), Touch, Style enum
│  │  ├─ DriftScene.kt              ─┐
│  │  ├─ AuroraScene.kt              │
│  │  ├─ WarpScene.kt                │
│  │  ├─ GlassRainScene.kt           ├─ the nine looks
│  │  ├─ SnowScene.kt                │
│  │  ├─ SakuraScene.kt              │
│  │  ├─ NeonGridScene.kt            │
│  │  ├─ DigitalRainScene.kt         │
│  │  ├─ BubblesScene.kt            ─┘
│  │  ├─ Palette.kt                 Time-of-day colour stops and interpolation
│  │  ├─ Prefs.kt                   SharedPreferences keys and defaults
│  │  └─ SettingsActivity.kt        Style chips, sliders, toggles, wallpaper controls
│  ├─ res/xml/wallpaper.xml         Live wallpaper metadata
│  └─ AndroidManifest.xml           Service declared with BIND_WALLPAPER
└─ gradle/libs.versions.toml        AGP 9.2.1
```

Unknown style keys fall back to Drift, so removing a style just reverts rather than crashing.

## Build

Requires Android Studio's bundled JDK (there's no standalone `java` on PATH here):

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat assembleDebug
```

Install: `adb install -r app\build\outputs\apk\debug\app-debug.apk`, then open **Drift** and tap
**Set as wallpaper**.

Settings apply live — the running wallpaper watches SharedPreferences, so dragging a slider or
switching style updates it without a restart.

## Notes

- `minSdk` 26.
- AGP 9 has Kotlin support built in. Do **not** add the `org.jetbrains.kotlin.android` plugin; it
  fails with `Cannot add extension with name 'kotlin'`.
- Digital Rain filters its katakana through `Paint.hasGlyph` at load, falling back to digits, so a
  device without those glyphs shows numbers rather than a column of tofu boxes.
- Falls back to `TYPE_ACCELEROMETER` if there's no `TYPE_GRAVITY` sensor.
