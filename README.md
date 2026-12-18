# GboardPark

[![Android](https://img.shields.io/badge/Android-12%2B%20(API%2032%2B)-3DDC84?logo=android&logoColor=white)](https://developer.android.com)
[![libxposed](https://img.shields.io/badge/libxposed-API%20100--102-blue)](https://github.com/libxposed/api)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Release](https://img.shields.io/github/v/release/WollyDev24/GboardPark?label=Release)](https://github.com/WollyDev24/GboardPark/releases)

An LSPosed / Vector (`libxposed` API 102) Kotlin module that brings **live Samsung Theme Park keyboard styling**, **shaped `.9.png` keycaps**, and **per-key Samsung One UI keypress haptics** directly into **Gboard**—complete with **zero-force-stop hot-reload** and **native Material 3 settings integration**.

---

## Screenshots

| Dark Mode (Theme Park) | Light Mode (Theme Park) |
| :---: | :---: |
| <img src="docs/screenshots/keyboard-dark.png" width="320" alt="GboardPark Dark Mode Keyboard"/> | <img src="docs/screenshots/keyboard-light.png" width="320" alt="GboardPark Light Mode Keyboard"/> |

| Native Entry in Gboard Settings | Material 3 GboardPark Settings Page |
| :---: | :---: |
| <img src="docs/screenshots/gboard-settings-entry.png" width="320" alt="Gboard Settings Entry"/> | <img src="docs/screenshots/gboard-settings-page.png" width="320" alt="GboardPark Native Settings Page"/> |

---

## Features

### Live Samsung Theme Park Styling
- Extracts the active Samsung Theme Park keyboard overlay (`com.samsung.android.honeyboard` FRRO / APK resources) dynamically at runtime—no manual ZIP imports or theme re-exports required.
- Compiles a full Gboard `.zip` theme on the fly covering light and dark keyboard backgrounds, standard/function/action keycaps, primary & hint labels, toolbar icons, suggestion strip, and popup/tool panels.
- **Native `.9.png` shaped keycaps:** Decodes Theme Park `npTc` nine-patch chunks at `xxhdpi` (`480 dpi`) and injects them cleanly onto Gboard `SoftKeyView`s (`clipChildren = false`, without double-drawing or stretching wide edge keys like `a` / `l`).

### Samsung One UI Haptics & Per-Key Differentiation
- Replaces Gboard's generic keypress vibration with crisp Samsung `VibrationEffect.semCreateWaveform(HapticFeedbackConstants.semGetVibrationIndex(...), -1, TYPE_TOUCH)` feedback and suppresses key-release buzz.
- **Per-Key Haptic Differentiation** distinguishes key roles and gestures on Samsung linear motors (falls back cleanly to `RAW_TYPE1_TAP = 100` on legacy Type-1 motors):

| Input / Gesture | Raw Index | Samsung `SemHaptic` ID (`mType`) | Feel |
| :--- | :---: | :---: | :--- |
| Letters, numbers, punctuation | `1` | `50025` | Standard One UI `KEYBOARD_TAP` (`~123ms`) |
| Spacebar (`KEYCODE_SPACE`) | `51` | `50075` | Crisp Honeyboard function tap (`~133ms`) |
| Enter / IME Action (`KEYCODE_ENTER`, `IME_ACTION`) | `51` | `50075` | Crisp Honeyboard function tap (`~133ms`) |
| Modifiers, Shift, `?123`, Emoji, Toolbar | `51` | `50075` | Crisp Honeyboard function tap (`~133ms`) |
| Backspace / Delete tap (`KEYCODE_DEL`) | `52` | `50076` | Honeyboard `BackspaceKeyA` down tap (`~135ms`) |
| Hold Backspace / Delete repeat | `41` | `50065` | Continuous micro-ticks while deleting (stops when empty) |
| Long-press popup open | `1` | `50025` | Standard One UI key popup pulse |
| Spacebar cursor slide & swipe-delete ticks | `41` | `50065` | Ultra-light gesture scrub micro-tick |

### Zero-Force-Stop Hot-Reload & Native Settings
- **Live reload:** Watches `OVERLAY_CHANGED` / `PACKAGE_CHANGED` broadcasts plus pre-frame state checks in Gboard to re-extract Theme Park changes and call Gboard's `resetInputView` immediately—no force-stopping Gboard needed.
- **Native Gboard Settings page:** Injects a **GboardPark** entry right under **Theme** in Gboard's own `SettingsActivity` and opens a native Material 3 Expressive preference screen inside Gboard.
- **Automatic & Manual Light/Dark Mode:** Follows system light/dark mode automatically by default, or lets you force the Light or Dark Theme Park palette independently via the **Dark mode** toggle.
- **Companion App:** Inspect extracted light/dark color swatches, decoded `.9.png` keycap previews, feature toggles, and an inline test input field.

---

## Requirements

- **OS:** Samsung One UI on **Android 12+** (`minSdk 32`, `arm64-v8a`)
- **Xposed Framework:** LSPosed or Vector supporting `libxposed` API `100`–`102`
- **Overlay Source:** Samsung **Theme Park** with a keyboard theme applied
- **Target Keyboard:** Gboard (`com.google.android.inputmethod.latin` or `dev.jason.com.google.android.inputmethod.latin`)

---

## Installation

1. Download the latest APK from [**Releases**](https://github.com/WollyDev24/GboardPark/releases) and install it.
2. Open your Xposed manager (**LSPosed** / **Vector**) and enable **GboardPark**.
3. Ensure both of the following packages are checked in the module's **Scope**:
   - **System Framework** (`android`) — grants Gboard package visibility to read Samsung Theme Park FRRO overlay paths
   - **Gboard** (`com.google.android.inputmethod.latin` / `dev.jason.com.google.android.inputmethod.latin`)
4. **Reboot once** after enabling the module so the `android` system framework hook activates.
5. Open **Gboard Settings → GboardPark** (or the GboardPark app) to customize styling, Light/Dark mode, and haptics.

---

## How It Works

GboardPark uses [**DexKit**](https://github.com/LuckyPray/DexKit) at startup (cached per Gboard APK version) to locate obfuscated Gboard internals dynamically instead of relying on hardcoded class/method names:

- **Theme Resolution (`ThemeSpec`, `KeyboardThemeProvider`, `LatinInputMethodServiceBase`, `GoogleInputMethodService`):** Compiles a live `.zip` theme (`css` + `metadata.binarypb`) in Gboard's private files directory and hooks theme resolution + `resetInputView` for instant hot-reload.
- **Keycap Rendering (`SoftKeyView`, `StyledLayoutInflater`, `StylePropertyManager`):** Attaches Nine-Patch drawables directly onto leaf `.keytop` views using host-endian decoded `npTc` chunks with scaled optical/content padding.
- **Haptics (`PressEffectPlayerImpl`):** Captures active keycodes on `playSoundAndHaptic`, maps them to Samsung `SemHaptic` waveforms, and replaces `performBasicTapEffect` / `performKeyReleaseEffect` / `performHapticTextHandleEffect`.
- **Native Settings (`PreferenceHeaderFragment`, `CommonPreferenceFragment`):** Dynamically constructs Material 3 `androidx.preference` widgets inside Gboard's own preference hierarchy.

See [ANALYSIS.md](ANALYSIS.md) for the reverse-engineering breakdown and DexKit signatures.

---

## Building from Source

Requires **JDK 21** and the Android SDK (`compileSdk 37`).

```bash
JAVA_HOME=/path/to/jdk-21 ./gradlew -Dorg.gradle.java.home=/path/to/jdk-21 assembleRelease
```

The signed APK is output to `app/build/outputs/apk/release/app-release.apk`.

---

## Credits

- [libxposed/api](https://github.com/libxposed/api) & [libxposed/service](https://github.com/libxposed/service) — Modern Xposed module API
- [LuckyPray/DexKit](https://github.com/LuckyPray/DexKit) — High-speed runtime DEX analysis
- Samsung One UI / Theme Park & Google Gboard
