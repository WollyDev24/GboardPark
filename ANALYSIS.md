# GboardPark — Reverse-Engineering Analysis & Architecture Plan

## 1. Environment Summary

| Property | Verified Value |
|---|---|
| **Device** | Samsung Galaxy S24 (`SM-S921B`, `e1sxeea`, serial `RFCY40RRCNZ`) |
| **OS / Platform** | Android 17 (API 37), One UI 9.0 (`ro.build.version.oneui=90000`, `ro.build.version.sem=3701`) |
| **Build Fingerprint** | `samsung/e1sxeea/e1s:17/CP2A.260605.016/S921BXXUIEZJD:user/release-keys` (rooted, `/system/bin/su`) |
| **Active Theme Park Overlay** | `android:ThemePark_Keypad` (`mIsFabricated=true`, target `com.samsung.android.honeyboard`, priority `2147483647`) |
| **FRRO Backing File** | `/data/resource-cache/android-ThemePark_Keypad-knpW.frro` (`45,656` bytes, `system:system`, `-rw-r--r--`, SELinux `u:object_r:resourcecache_data_file:s0`) |
| **Secondary Active Overlay** | `android:SemWT_com.samsung.android.honeyboard` (`/data/resource-cache/android-SemWT_com.samsung.android.honeyboard-rMfy.frro`, One UI Wallpaper Theme) |
| **Samsung Keyboard APK** | `com.samsung.android.honeyboard` `5.9.50.57` (`versionCode=595057400`, `/data/app/.../base.apk`) |
| **Installed Gboard Package** | `dev.jason.com.google.android.inputmethod.latin` (`com.google.android.inputmethod.latin` is **not** installed) |
| **Gboard Version** | `18.8.3.1022711984-release-arm64-v8a` (`versionCode=176125038`, `minSdk=32`, `targetSdk=37`, single `base.apk`, no splits) |
| **System Theme Props** | `ro.com.google.ime.themes_dir` = *(empty)* |
| **Installed Gboard Patches** | `gboard_patches_settings.xml` active (`pref_custom_theme_enabled=true`, `pref_modern_keypress_haptics_enabled=true`, `pref_frosted_glass_key_transparency_mode=theme`) |

> **Important Packaging Discovery:** On One UI 9 / Android 17, Samsung Theme Park (`com.samsung.android.themedesigner`) no longer installs a standalone overlay `.apk` via `pm path`; it compiles a **Fabricated Runtime Resource Overlay (FRRO)** (`android:ThemePark_Keypad`, magic `FRRO\x03\x00\x00\x00`) storing both Light and Dark configurations plus embedded `.9.png` blobs via `frro://...` URIs.

---

## 2. Theme Park Resource Analysis & Mapping Table

### 2.1 Active Theme Park FRRO Inventory (`android:ThemePark_Keypad`, 115 Mapped Entries)

- **10 Booleans** (`0x7f05000a`, `0x7f050019`–`0x7f050021`):
  - `open_theme_installed = true`
  - `theme_designer_use_color_keyboard_bg = true`
  - `theme_designer_use_color_bubble_bg = true`, `theme_designer_use_color_bubble_focus_bg = true`, `theme_designer_use_color_bubble_8way_bg = true`, `theme_designer_use_color_bubble_8way_top_bg = true`
  - `theme_designer_use_color_normal_key_bg = false`, `theme_designer_use_color_number_key_bg = false`, `theme_designer_use_color_function_key_bg = false`, `theme_designer_use_color_pressed_key_bg = false`
- **1 String** (`0x7f13141d`): `theme_designer_overlay_package_name = "#649AE294"` (light & dark; acts as a Theme Park build/hash tag).
- **3 Drawables (6 embedded `.9.png` blobs)** (`0x7f08044b`, `0x7f0806f8`, `0x7f080707`):
  - `normal_key_background_image_open_theme` (light `offset=10591, size=4936`; dark `offset=15527, size=5436`)
  - `number_key_background_image_open_theme` (light `offset=20963, size=4936`; dark `offset=25899, size=5436` — byte-identical to `normal_key` on this theme)
  - `function_key_background_image_open_theme` (light `offset=16, size=5283`; dark `offset=5299, size=5292`)
- **101 Colors** (`color/*_open_theme` and a few un-suffixed One UI / intelligence colors).

### 2.2 Honeyboard Resolution Rules (Verified from `honeyboard/base.apk`)

Decompilation of `ff0/c.java`, `sg0/a,b,e,f`, `hi0/e.java`, and `Theme_OpenTheme` (`aapt2 dump resources`) reveals how Samsung Keyboard interprets this FRRO:
1. When `theme_designer_use_color_*_key_bg == false`, Honeyboard's drawable palette (`ff0.c.c(attrId)`) resolves `R.attr.*_background_image` via `Theme_OpenTheme` (`oe.f.Companion.d`), loading the `.9.png` FRRO drawables.
2. **Pressed keycaps:** `sg0/b.java`, `sg0/e.java`, and `sg0/f.java` all return `R.attr.key_pressed_background_image` (`0x7f04041d`) when `isPressed == true`. `ThemePark_Keypad` does **not** embed a `.9.png` for `drawable/key_pressed_background_image_open_theme`; in Honeyboard, that resource resolves to `res/XeU.xml` (a `<layer-list>` 6dp rounded rect) tinted by `color/key_pressed_background_color_open_theme` (`#FFB271F3` light / `#FF9E50EB` dark), OR in Hybrid Gboard mode we can apply a `:pressed` tint / color filter over the shaped `.9.png` keycap (or solid pressed shape) while honoring `key_pressed_background_color_open_theme`.
3. **Enter/action & Spacebar:** `ThemePark_Keypad` defines no separate Enter or Spacebar drawables. In Honeyboard, Spacebar uses `normal_key_background_image_open_theme` (`normal_key_background_color_open_theme`), while modifier/Shift/Backspace/Enter function keys use `function_key_background_image_open_theme` (`function_key_background_color_open_theme`).
4. **Toolbar & Suggestion Strip:** `ThemePark_Keypad` shares `#FFE0CEF2` (light) / `#FF1E1329` (dark) across `keyboard_background_color_open_theme`, `toolbar_background_color_open_theme`, `prediction_background_color_open_theme`, and `navigation_bar_background_color_open_theme`.

### 2.3 Resource Mapping Table (`Samsung Overlay` → `Visual Role` → `Gboard Target`)

*(Note: All Gboard CSS selectors and `@def` tokens below are verified from `assets/theme/style_sheet_default.binarypb`, `style_sheet_default_border.binarypb`, `style_sheet_color_common.binarypb`, `style_sheet_color_rules.binarypb`, `style_sheet_material3_*.binarypb`, `style_sheet_dynamic_color_rules.binarypb`, and `sample_user_theme.zip`.)*

| Samsung FRRO Resource (`com.samsung.android.honeyboard`) | Light Value | Dark Value | Visual Role | Target Gboard CSS Selector / Variable / Hook |
|---|---|---|---|---|
| `color/keyboard_background_color_open_theme` | `#FFE0CEF2` | `#FF1E1329` | Keyboard body & base background | `@def default_keyboard_background_primary_color`, `@def default_keyboard_background_secondary_color`; `.keyboard-body-area`, `.keyboard-base-area` (`BACKGROUND_COLOR`) |
| `color/navigation_bar_background_color_open_theme` | `#FFE0CEF2` | `#FF1E1329` | Navbar / bottom inset background | `@def navbar_background` |
| `color/floating_keyboard_border_open_theme` | `#FFE0CEF2` | `#FF1E1329` | Floating keyboard border / base | `.keyboard-base-area.keyboard-outline` (`BACKGROUND_COLOR`) |
| `drawable/normal_key_background_image_open_theme` | `110x114` `.9.png` | `110x114` `.9.png` | Standard letter / symbol keycap (normal) | **Hybrid Hook** on `.keytop` (non-dark, non-action, non-transparent) `NinePatchDrawable` |
| `color/normal_key_background_color_open_theme` | `#FFF2E9FB` | `#FF422E56` | Standard keycap fallback / CSS base | `@def default_bordered_key_color`; `.keytop` (`BACKGROUND_COLOR`) |
| `drawable/number_key_background_image_open_theme` | `110x114` `.9.png` | `110x114` `.9.png` | Number row / numpad keycap (normal) | **Hybrid Hook** on `.keytop` / `.keytop.for-numpad` `NinePatchDrawable` |
| `color/number_key_background_color_open_theme` | `#FFF2E9FB` | `#FF422E56` | Number keycap fallback | `.keytop.for-numpad` (`BACKGROUND_COLOR`) |
| `drawable/function_key_background_image_open_theme` | `110x114` `.9.png` | `110x114` `.9.png` | Modifier / Shift / Backspace / Function keycap | **Hybrid Hook** on `.keytop.dark`, `.keytop.for-capslock-key`, `.keytop.for-modifier-key`, `.keytop.for-action-key` `NinePatchDrawable` |
| `color/function_key_background_color_open_theme` | `#FFD1AEF3` | `#FF5B3780` | Modifier / Function keycap fallback | `@def default_bordered_key_dark_color`, `@def default_pill_shaped_key_color`; `.keytop.dark` (`BACKGROUND_COLOR`) |
| `color/key_pressed_background_color_open_theme` | `#FFB271F3` | `#FF9E50EB` | Keycap pressed state (normal, function, space, action) | `@def default_bordered_key_color_pressed`, `@def default_bordered_key_dark_color_pressed`, `@def default_action_key_background_color_pressed`, `@def default_borderless_space_bar_color_pressed`; **Hybrid Hook** `StateListDrawable` pressed state (`PorterDuff.Mode.SRC_ATOP` / tinted `.9.png`) |
| *(Derived from function key + pressed)* | `#FFD1AEF3` / `#FFB271F3` | `#FF5B3780` / `#FF9E50EB` | Enter / Action keycap (normal & pressed) | `@def default_action_key_background_color`, `@def default_action_key_background_color_pressed`; `.keytop.for-action-key` + **Hybrid Hook** using `function_key` `.9.png` |
| *(Derived from normal key + pressed)* | `#FFF2E9FB` / `#FFB271F3` | `#FF422E56` / `#FF9E50EB` | Spacebar keycap (normal & pressed) | `@def default_borderless_space_bar_color`, `@def default_borderless_space_bar_color_pressed`; `.keytop.for-space-bar` + **Hybrid Hook** using `normal_key` `.9.png` |
| `color/main_text_color_open_theme` | `#FF4C2A6E` | `#FFE5D3F7` | Primary key label text | `@def default_label_color`, `@def default_label_color_variant`; `.label` (`COLOR`) |
| `color/main_text_disabled_color_open_theme` | `#664C2A6E` | `#66E5D3F7` | Disabled / muted key text | `.label:disabled` (`COLOR`) |
| `color/secondary_text_color_open_theme` | `#804C2A6E` | `#80E5D3F7` | Secondary / long-press hint text | `@def color_label_secondary`, `@def color_label_dynamic`; `.label.secondary`, `.label.dynamic` (`COLOR`, `HINT_COLOR`) |
| `color/symbol_half_text_color_open_theme` | `#B34C2A6E` | `#B3E5D3F7` | Half-alpha / sub-label text | `.label.for-space-key`, `.label.secondary` (`COLOR`) |
| `color/main_icon_normal_color_open_theme` | `#FF422163` | `#FFEADCF8` | Keycap & modifier icons (normal) | `@def default_bordered_key_dark_color_contrast`, `@def default_borderless_key_dark_color_contrast`, `@def default_action_key_background_color_contrast`, `@def default_pill_shaped_key_label_color`; `.icon` (`COLOR`) |
| `color/main_icon_pressed_color_open_theme` | `#FF422163` | `#FFEADCF8` | Keycap & modifier icons (pressed) | `@def default_action_key_background_color_pressed_contrast`, `@def default_pill_shaped_key_label_color_pressed`; `.icon:pressed` (`COLOR`) |
| `color/main_icon_disabled_color_open_theme` | `#80422163` | `#80EADCF8` | Disabled key icons | `.icon:disabled` (`COLOR`) |
| `color/shift_icon_normal_color_open_theme` | `#FF422163` | `#FFEADCF8` | Shift / CapsLock icon (normal/active) | `@def default_bordered_function_key_color_active_contrast`; `.keytop.for-capslock-key .icon` (`COLOR`) |
| `color/toolbar_background_color_open_theme` | `#FFE0CEF2` | `#FF1E1329` | Toolbar / header strip background | `@def default_keyboard_background_header_color`; `.keyboard-header-area` (`BACKGROUND_COLOR`) |
| `color/toolbar_normal_icon_color_open_theme` | `#FF60358C` | `#FFCCADEA` | Toolbar / access-point icons | `@def color_set_access_point_icon`; `.icon.for-header-icon`, `.icon.for-access-point-icon.entry` (`COLOR`) |
| `color/toolbar_icon_bg_color_open_theme` | `#26E0CEF2` | `#261E1329` | Toolbar item background | `@def access_point_item_background`, `@def access_point_entry_menu_background` |
| `color/toolbar_expand_background_color_open_theme` | `#FFE0CEF2` | `#FF1E1329` | Expanded access-points panel | `@def color_access_points_panel_background` (`BACKGROUND_COLOR`) |
| `color/toolbar_edit_icon_color_open_theme` | `#CC60358C` | `#CCCCADEA` | Toolbar edit/page icons | `@def access_points_panel_edit_button_color`, `@def access_points_panel_page_indicator_color` |
| `color/prediction_background_color_open_theme` | `#FFE0CEF2` | `#FF1E1329` | Suggestion / candidate strip background | `.candidates-area`, `.candidates-area.expanded` (`BACKGROUND_COLOR`) |
| `color/prediction_normal_text_color_open_theme` | `#FF60358C` | `#FFCCADEA` | Suggestion strip word text | `@def color_state_label_candidate`, `@def color_state_label_candidate_selected`; `.label.for-candidate-key` (`COLOR`) |
| `color/prediction_back_icon_color_open_theme` | `#FF60358C` | `#FFCCADEA` | Candidate strip expand/more icon | `@def color_icon_more_candidates_background`; `.keytop.for-candidates-expansion-key` (`COLOR`) |
| `color/preview_bubble_background_color_open_theme` | `#FFF2E9FB` | `#FF422E56` | Key preview & long-press popup bg | `@def default_popup_background_color`; `.popup` (`BACKGROUND_COLOR`) |
| `color/preview_bubble_text_color_open_theme` | `#FF4C2A6E` | `#FFE5D3F7` | Key preview & popup label/icon | `@def default_popup_label_color`; `.label.for-popup-item`, `.icon.for-popup-item` (`COLOR`) |
| `color/alternative_bubble_focused_background_color_open_theme` | `#FF16C280` | `#FFC699E9` | Popup focused / selected item bg | `@def default_popup_item_color_pressed`, `@def default_generic_accent_color`; `.popup-item:pressed` (`BACKGROUND_COLOR`) |
| `color/alternative_bubble_normal_text_color_open_theme` | `#FF4C2A6E` | `#FFE5D3F7` | Long-press popup item text | `.label.for-popup-item` (`COLOR`) |
| `color/alternative_bubble_normal_icon_color_open_theme` | `#FF4C2A6E` | `#FFE5D3F7` | Long-press popup item icon | `.icon.for-popup-item` (`COLOR`) |
| `color/alternative_bubble_disabled_text_color_open_theme` / `_icon_` | `#664C2A6E` | `#66E5D3F7` | Long-press popup disabled item | `.label.for-popup-item:disabled`, `.icon.for-popup-item:disabled` (`COLOR`) |
| `color/rp_expression_bar_bg_color_open_theme` | `#FFE0CEF2` | `#FF1E1329` | Emoji/GIF/Sticker bottom nav bar | `@def color_expression_footer_background`; `.navbar.for-expression-footer` (`BACKGROUND_COLOR`) |
| `color/rp_expression_bar_content_button_bg_color_open_theme` | `#FFD1AEF3` | `#FF5B3780` | Expression category/search pill | `@def color_expression_search_entry_background_cn`, `@def color_expression_category_selector_background_cn` |
| `color/rp_category_normal_color_open_theme` | `#FF4C2A6E` | `#FFE5D3F7` | Expression category icon/text | `@def color_expression_category_inactive`, `@def color_expression_content_accented` |
| `color/rp_category_divider_color_default_open_theme` | `#264C2A6E` | `#26E5D3F7` | Dividers & candidate separators | `@def color_keyboard_separator`, `@def color_candidate_separator`, `@def color_candidate_panel_separator` |
| `color/text_edit_main_panel_background_color_open_theme` | `#FFFCFCFC` | `#FF362D3C` | Text editing panel / clipboard cards | `@def color_clipboard_item_background`, `@def widget_chip_background_color` |
| `color/text_edit_selected_raised_button_background_color_open_theme` | `#FF16C280` | `#FFC699E9` | Active / accent toggle (Shift lock, cursor mode) | `@def default_bordered_function_key_color_active`, `@def default_generic_accent_color_strong` |
| `color/onehanded_mode_background_color_open_theme` / `_icon_` | `#FFE0CEF2` / `#FF4C2A6E` | `#FF1E1329` / `#FFE5D3F7` | One-handed frame & arrow icons | `.side-frame-button` (`BACKGROUND_COLOR` / `COLOR`) |
| Remaining 50+ `revision_mode_*`, `keyboard_intelligence_*`, `setting_mushroom_*`, `translation_languages_*`, `kaomoji_*`, `handwriting_*`, `sesl_*` colors | *(see `all_mapped_resources.txt`)* | *(see `all_mapped_resources.txt`)* | Samsung-only UI panels (Grammarly/Writing Assist/Translate/Handwriting) | No 1:1 Gboard CSS target; `keyboard_intelligence_icon_color` / `text_color` (`#FF60358C` / `#FFCCADEA`) can optionally feed `@def color_jarvis_background_active` / AI Writing Tools accents |

---

## 3. Keycap Rendering Verdict: **HYBRID (CSS `.zip` Palette + Runtime `NinePatchDrawable` Hook)**

### 3.1 Evidence from Theme Park `.9.png` Inspection
All 6 embedded drawables in `android-ThemePark_Keypad-knpW.frro` are **compiled Android 9-patch PNGs** (`110×114`, RGBA 8-bit) containing `IHDR`, `npOl` (`24` B), `npTc` (`84` B), `IDAT`, and `IEND`:
- **`npTc` Stretch & Content Padding (`normal_key`, `number_key`, `function_key`, light & dark):**
  - `wasDeserialized = 0`, `numXDivs = 2`, `numYDivs = 2`, `numColors = 9`
  - `xDivs = (30, 64)`, `yDivs = (37, 80)` → solid-color stretchable center (`30..64 × 37..80`: `#FDF2E9FB` normal-light, `#FD432E57` normal-dark, `#FDD1ADF3` function-light, `#FD5C3780` function-dark).
  - `padding = (0, 0, 0, 0)`.
- **`npOl` Optical Layout Bounds:**
  - Decoded little-endian ints: `(left=3, top=12, right=7, bottom=2, ...)`.
- **Visual Geometry (`LavenderKitty`):**
  - Rounded-rect body with a **curled tail** protruding top-left (`x=1..19, y=11..28`), a **cat head with pointed ears & whiskers** protruding top-right (`x=69..109, y=2..33`), and **two paw prints** at bottom-left and bottom-right (`y≈88..112`).
  - Because `xDivs=(30,64)` and `yDivs=(37,80)` keep all four corners unstretched, a real `NinePatchDrawable` scales cleanly to narrow keys, tall keys, and wide keys (Spacebar, Shift, Backspace, Enter) **without** stretching the cat face, tail, or paws.

### 3.2 Evidence from Gboard v18.8.3 DEX
1. **Zero `NinePatch` Support in Gboard's Theme Engine:**
   - Searching all 8 DEX files shows **zero** references to `NinePatch` or `NinePatchDrawable`.
   - `rsu.a(String, int, int)` (`ZipThemePackage.getBitmap`) decodes `.zip` image entries via `rvn.d()` → `BitmapFactory.decodeStream()`, returning a plain `Bitmap`.
   - `ruv.a(Context)` (`ScaleBitmapDrawableCreator`) wraps that `Bitmap` in `ruu` (`ScaleBitmapDrawable`), which draws via a uniform `Matrix` (`Gravity.apply` + `TileMode`). Putting a compiled `.9.png` in a CSS `.zip` (`background_image`) would **uniformly stretch/squish** the cat ears, tail, and paws on Spacebar/Shift/Enter keys; putting an uncompiled `.9.png` would draw raw black 1px border guides.
2. **Inset & Clipping Behavior (`rtw.e` + `SoftKeyView`):**
   - Gboard's `.keytop` background (`rtw.e`) uses `InsetDrawable(rvi)` + `view.setPadding(...)` for key gaps (`PADDING_RATIO_*`).
   - Because `LavenderKitty`'s cat ears protrude `12px` above optical top and `7px` right (`npOl`), drawing inside a clipped `SoftKeyView` / keyboard row (`LinearLayout` / `SoftKeyboardView`) with `clipChildren = true` (Android default) would **clip the cat ears and tail**.

### 3.3 Verdict
Use a **Hybrid Architecture**:
1. **CSS `.zip` Theme (for the entire palette):** Generate Light & Dark Gboard `.zip` packages (`metadata.json` `format_version: 3` + `.css`) for keyboard/toolbar/suggestion/popup/label/icon/divider/expression colors, keeping `.keytop` flat/borderless-compatible with transparent or matching fallback colors.
2. **Runtime `NinePatchDrawable` Hook + `clipChildren = false` (for shaped keycaps):** Hook Gboard's CSS view-styling pass (`rrw.d` / `rsm.j`) to:
   - Replace `.keytop` view backgrounds with `StateListDrawable` wrapping a fresh `NinePatchDrawable` decoded directly from Theme Park's `.9.png` (normal vs function/action) + pressed-state tint (`key_pressed_background_color_open_theme`), compensating optical bounds (`npOl`) so the keycap body aligns with Gboard's key grid while ears/tail protrude cleanly.
   - Set `setClipChildren(false)` and `setClipToPadding(false)` on the `.keytop` view's `SoftKeyView` and parent row/keyboard containers (`SoftKeyboardView`), and set `outlineProvider = null` / `clipToOutline = false` on `.keytop` (including `EnterSoftKeyView`, where `rtq.e` sets a rounded `ViewOutlineProvider` on API 30+).

---

## 4. Verified DexKit Signatures (Gboard `18.8.3.1022711984`)

All 13 signatures below were programmatically verified against all **27,137 classes** across `classes.dex`–`classes8.dex` of `./work/gboard/base.apk`; every matcher returned **`UNIQUE 1/1`**.

| Hook Role | Target in v18.8.3 | DEX | Verified Count | Resilient DexKit Matcher Anchors (No Obfuscated Names) |
|---|---|---|---|---|
| **1a. Active Theme Resolver** | `rrp.a(Context, boolean) -> rrp` | `classes.dex` | **1 / 1** | Class strings `["darkMode", "lightMode", "themeName"]`; method params `(Context, boolean)`, returns declaring class, invokes `TextUtils.isEmpty` |
| **1b. EditorInfo Theme Resolver** | `rrp.s(Context, EditorInfo) -> rrp` | `classes.dex` | **1 / 1** | Same `ThemeSpec` class; params `(Context, EditorInfo)`, returns declaring class |
| **2a. Theme Package Loader** | `rsp.a(Context, rrp) -> rri` | `classes.dex` | **1 / 1** | Class strings `["com/google/android/libraries/inputmethod/theme/inflater/ThemePackageManager", "Material3 Light"]`; method strings `["Material3 Light", "assets:", "files:"]`, 2 params `(Context, <ThemeSpec>)` |
| **2b. Theme Package Validator** | `rsp.i(Context, String) -> boolean` | `classes.dex` | **1 / 1** | Same `ThemePackageManager` class; method string `"System theme directory is not available."`, signature `(Context, String) -> boolean` |
| **3. Zip Theme Cache Key** | `rsu.d() -> String` | `classes5.dex` | **1 / 1** | Class strings `["com/google/android/libraries/inputmethod/theme/inflater/ZipThemePackage", "metadata.binarypb"]`; method string `"zip_"`, signature `() -> String` |
| **4a. Live Theme Hot-Reload** | `eva.m() -> void` | `classes5.dex` | **1 / 1** | Class strings `["com/google/android/apps/inputmethod/latin/LatinInputMethodServiceBase", "Update input view padding, isNavbarOverInputWindow=%b, bottom inset=%d"]`; method `() -> void` invoking `getLayoutInflater()` and `KeyboardThemeProvider.applyKeyboardTheme` |
| **4b. Apply Keyboard Theme** | `rrd.a(rrc) -> void` | `classes.dex` | **1 / 1** | Class strings `["com/google/android/libraries/inputmethod/theme/core/KeyboardThemeProvider", "Apply keyboard theme: %s"]`; method string `"Apply keyboard theme: %s"`, 1 param `-> void` |
| **4c. Clear Theme Bitmap Cache** | `rvc.b() -> void` | `classes.dex` | **1 / 1** | Class referenced by `ScaleBitmapDrawableCreator` (`"com/google/android/libraries/inputmethod/theme/inflater/property/ScaleBitmapDrawableCreator"`) via method `(..., ..., int, int, ...) -> Bitmap`; static non-`<clinit>` `() -> void` invoking another method on itself |
| **5a. CSS Style Tree Applier** | `rrw.d(View, List) -> void` | `classes5.dex` | **1 / 1** | Class string `"StylePropertyManager.parseTagImpl"`; method `(View, List) -> void` invoking `ViewGroup.getChildCount` |
| **5b. Inflater Style Entry** | `rsm.j(View) -> void` | `classes.dex` | **1 / 1** | Class string `"StyledLayoutInflater.applyStyles"`; method string `"StyledLayoutInflater.applyStyles"`, signature `(View) -> void` |
| **5c. SoftKeyView Init** | `SoftKeyView.w() -> void` | `classes5.dex` | **1 / 1** | Exact class `com.google.android.libraries.inputmethod.widgets.SoftKeyView`; method string `"Failed to inflate SoftKeyView: "`, signature `() -> void` |
| **6a. Keypress Haptic Dispatcher** | `pxo.d(View, int) -> void` | `classes.dex` | **1 / 1** | Class string `"com/google/android/libraries/inputmethod/keypresseffect/module/PressEffectPlayerImpl"`; method string `"PressEffectPlayerImpl.performBasicTapEffect"`, signature `(View, int) -> void` |
| **6b. Keypress Vibration Runner** | `pxo.f(int) -> void` | `classes.dex` | **1 / 1** | Same `PressEffectPlayerImpl` class; non-constructor method `(int) -> void` |

### Kotlin DexKit Bridge Query Snippets (Verified Structure)

```kotlin
// 1. ThemeSpec resolver (rrp.a & rrp.s)
val themeSpecClass = bridge.findClass {
    matcher { usingStrings("darkMode", "lightMode", "themeName") }
}.single()
val resolveThemeMethod = themeSpecClass.findMethod {
    matcher {
        returnType(themeSpecClass.name)
        paramTypes("android.content.Context", "boolean")
        addInvoke { declaredClass = "android.text.TextUtils"; name = "isEmpty" }
    }
}.single()

// 2. ThemePackageManager (rsp.a & rsp.i)
val themePkgMgrClass = bridge.findClass {
    matcher {
        usingStrings(
            "com/google/android/libraries/inputmethod/theme/inflater/ThemePackageManager",
            "System theme directory is not available."
        )
    }
}.single()
val loadThemePkgMethod = themePkgMgrClass.findMethod {
    matcher {
        usingStrings("Material3 Light", "assets:", "files:")
        paramTypes("android.content.Context", themeSpecClass.name)
    }
}.single()
val validateThemeNameMethod = themePkgMgrClass.findMethod {
    matcher {
        usingStrings("System theme directory is not available.")
        paramTypes("android.content.Context", "java.lang.String")
        returnType("boolean")
    }
}.single()

// 3. ZipThemePackage cache key (rsu.d)
val zipThemePkgClass = bridge.findClass {
    matcher {
        usingStrings(
            "com/google/android/libraries/inputmethod/theme/inflater/ZipThemePackage",
            "metadata.binarypb"
        )
    }
}.single()
val zipCacheKeyMethod = zipThemePkgClass.findMethod {
    matcher {
        usingStrings("zip_")
        paramCount(0)
        returnType("java.lang.String")
    }
}.single()

// 4. KeyboardThemeProvider (rrd.a), LatinIMS reload (eva.m), ThemeBitmapCache (rvc.b)
val themeProviderClass = bridge.findClass {
    matcher {
        usingStrings(
            "com/google/android/libraries/inputmethod/theme/core/KeyboardThemeProvider",
            "Apply keyboard theme: %s"
        )
    }
}.single()
val applyThemeMethod = themeProviderClass.findMethod {
    matcher {
        usingStrings("Apply keyboard theme: %s")
        paramCount(1)
        returnType("void")
    }
}.single()
val imsBaseClass = bridge.findClass {
    matcher {
        usingStrings(
            "com/google/android/apps/inputmethod/latin/LatinInputMethodServiceBase",
            "Update input view padding, isNavbarOverInputWindow=%b, bottom inset=%d"
        )
    }
}.single()
val reloadThemeMethod = imsBaseClass.findMethod {
    matcher {
        paramCount(0)
        returnType("void")
        addInvoke { name = "getLayoutInflater" }
        addInvoke { declaredClass = themeProviderClass.name; name = applyThemeMethod.name }
    }
}.single()
val scaleBitmapCreatorClass = bridge.findClass {
    matcher { usingStrings("com/google/android/libraries/inputmethod/theme/inflater/property/ScaleBitmapDrawableCreator") }
}.single()
val bitmapCacheClass = scaleBitmapCreatorClass.findMethod {
    matcher { paramCount(0); returnType("android.graphics.drawable.Drawable") }
}.single().invokes.first {
    it.returnTypeName == "android.graphics.Bitmap" && it.paramCount == 5
}.getDeclaredClass()!!
val clearBitmapCacheMethod = bitmapCacheClass.findMethod {
    matcher {
        modifiers(Modifier.STATIC)
        paramCount(0)
        returnType("void")
        addInvoke { declaredClass = bitmapCacheClass.name }
    }
}.single { it.name != "<clinit>" }

// 5. CSS View Styling & SoftKeyView (rrw.d, rsm.j, SoftKeyView.w)
val stylePropMgrClass = bridge.findClass {
    matcher { usingStrings("StylePropertyManager.parseTagImpl") }
}.single()
val applyStyleTreeMethod = stylePropMgrClass.findMethod {
    matcher {
        paramTypes("android.view.View", "java.util.List")
        returnType("void")
        addInvoke { declaredClass = "android.view.ViewGroup"; name = "getChildCount" }
    }
}.single()
val softKeyInitMethod = bridge.findMethod {
    matcher {
        declaredClass = "com.google.android.libraries.inputmethod.widgets.SoftKeyView"
        usingStrings("Failed to inflate SoftKeyView: ")
        paramCount(0)
        returnType("void")
    }
}.single()

// 6. Keypress Haptics (pxo.d & pxo.f)
val pressEffectClass = bridge.findClass {
    matcher { usingStrings("com/google/android/libraries/inputmethod/keypresseffect/module/PressEffectPlayerImpl") }
}.single()
val performHapticEffectMethod = pressEffectClass.findMethod {
    matcher {
        usingStrings("PressEffectPlayerImpl.performBasicTapEffect")
        paramTypes("android.view.View", "int")
        returnType("void")
    }
}.single()
val vibrateDurationMethod = pressEffectClass.findMethod {
    matcher {
        paramTypes("int")
        returnType("void")
    }
}.single { !it.isConstructor }
```

---

## 5. MVP Architecture Plan

### 5.1 Module Scope & Package Visibility
- **LSPosed Scope:** Target **both** `dev.jason.com.google.android.inputmethod.latin` and `com.google.android.inputmethod.latin`, **plus `android` (`system_server`)**.
- **Why `android` (`system_server`) is needed (Verified via `dumpsys package queries`):**
  - `com.samsung.android.honeyboard` has `forceQueryable=false` and is **absent** from `dev.jason.com.google.android.inputmethod.latin`'s `queries via component:` and `queryable via interaction:` tables. Calling `pm.getResourcesForApplication("com.samsung.android.honeyboard")` directly from Gboard's UID (`10497`) will fail with `NameNotFoundException` under Android package filtering.
  - A tiny `system_server` hook on `AppsFilterImpl` / `ComputerEngine.shouldFilterApplication` returning `false` when `callingPkg` is Gboard and `targetPkg == "com.samsung.android.honeyboard"` unblocks `PackageManager.getResourcesForApplication("com.samsung.android.honeyboard")` cleanly without touching SELinux or `/data/resource-cache` directly.
  - **Alternative fallback:** Expose a `ContentProvider` from the module's own app (declaring `<queries><package android:name="com.samsung.android.honeyboard"/></queries>`) if `system_server` scope is omitted.

### 5.2 Theme Park Asset Extraction & Change Detection
1. **Extraction via `Resources` + `createConfigurationContext`:**
   - Call `honeyRes = context.packageManager.getResourcesForApplication("com.samsung.android.honeyboard")` (or `createPackageContext("com.samsung.android.honeyboard", 0)`).
   - Derive two configuration contexts:
     - `lightCfg`: `uiMode = (cfg.uiMode & ~UI_MODE_NIGHT_MASK) | UI_MODE_NIGHT_NO`
     - `darkCfg`: `uiMode = (cfg.uiMode & ~UI_MODE_NIGHT_MASK) | UI_MODE_NIGHT_YES`
   - Read `bool/open_theme_installed`, `string/theme_designer_overlay_package_name` (currently `"#649AE294"`), all mapped `color/*_open_theme` integers, and the 3 keycap drawables (`normal_key_background_image_open_theme`, `function_key_background_image_open_theme`, `number_key_background_image_open_theme`).
   - Extract raw `.9.png` bytes via `honeyRes.getValue(resId, typedValue, true)` / `openRawResource(resId)` (or `AssetManager.openNonAssetFd` when `typedValue.string` is a `frro://...` or APK path) so `npTc` and `npOl` chunks remain intact, and instantiate `NinePatchDrawable` via `honeyRes.getDrawable(resId, null)` (or `NinePatch` + `BitmapFactory.decodeStream` + `NinePatch.isNinePatchChunk` + `npOl` parsing).
2. **Change Detection Fingerprint:**
   - Compute a fingerprint combining `string/theme_designer_overlay_package_name`, the `AssetManager` / `ApkAssets` path list (e.g. `android-ThemePark_Keypad-knpW.frro` path/mtime), and key resource values (`keyboard_background_color_open_theme`, `normal_key_background_color_open_theme`).
   - Check this fingerprint on `eva.onStartInputView`, `eva.onConfigurationChanged`, and on `android.intent.action.OVERLAY_CHANGED` (or `Configuration` asset-seq changes).

### 5.3 CSS `.zip` Generation, Injection & Hot-Reload
1. **Verified `metadata.json` Schema (`rsq.java`):**
   - `format_version`: `3` (`rsu.h` requires `<= 3`)
   - `id`: `"gboardpark_light_<hash>"` / `"gboardpark_dark_<hash>"` (encoding the Theme Park fingerprint in `id` guarantees `rsu.d()` returns `"zip_<id>"`, automatically busting `rvr.c` and `rvc` bitmap caches on updates)
   - `name`: `"GboardPark Light"` / `"GboardPark Dark"`
   - `is_light_theme`: `true` / `false`
   - `prefer_key_border`: `true`, `lock_key_border`: `true`
   - `style_sheets`: `["style_sheet_variables.css", "style_sheet_md2.css"]`
   - `flavors`: `[{"type": "BORDER", "style_sheets": ["style_sheet_md2_border.css"]}]`
2. **Write & Select:**
   - Write `gboardpark_light.zip` and `gboardpark_dark.zip` into Gboard's `context.filesDir` (internal app storage, no external/SELinux issues, satisfies `rsp.d` `"files:"` prefix).
   - Hook `rrp.a(Context, boolean isDark)` (`afterHookedMethod`): when `open_theme_installed == true` and the module is enabled, return `rrp(if (isDark) "files:gboardpark_dark.zip" else "files:gboardpark_light.zip")`. (No need to mutate Gboard's `additional_keyboard_theme` SharedPreferences.)
3. **Hot-Reload:**
   - When the Theme Park fingerprint changes while Gboard is alive, call `rvc.b()` (`clearBitmapCache`), then invoke `eva.m()` (`reloadTheme()`) on the active `eva` (`LatinInputMethodServiceBase`) instance on the main thread, followed by `inputView` re-inflation if needed.

### 5.4 Hybrid Keycap `NinePatchDrawable` & Clipping Override
1. **Hook `rrw.d(View, List)` (after) and `SoftKeyView.w()` (after):**
   - Inspect `view.tag as? String` (`pjh.bA(view)`):
     - If it contains `"keytop"` and **does not** contain `"transparent"`, `"for-candidate-key"`, `"for-action-key-holder"`, or `"for-capslock-key-holder"`:
       - Select keycap role:
         - `.for-action-key`, `.dark`, `.for-capslock-key`, `.for-modifier-key` → `function_key` `.9.png` (`NinePatchDrawable`)
         - `.for-numpad` → `number_key` `.9.png`
         - `.for-space-bar` or plain `.keytop` → `normal_key` `.9.png`
       - Build a fresh `StateListDrawable`:
         - `state_pressed`: tinted clone of the `.9.png` (`BlendModeColorFilter` / `PorterDuffColorFilter(key_pressed_background_color_open_theme, SRC_ATOP)`) — matching Theme Park's `key_pressed_background_color_open_theme` while preserving keycap silhouette (`npTc`).
         - default state: untinted `NinePatchDrawable` clone.
       - Apply optical inset compensation from `npOl` (`left=3, top=12, right=7, bottom=2` scaled to density) via negative padding or `InsetDrawable` / `View` bounds adjustment so the keycap body matches Gboard's key spacing while decorative protrusions (cat ears/tail) extend outward.
       - Set `view.clipToOutline = false` and `view.outlineProvider = null` (critical for `EnterSoftKeyView`, where `rtq.e` attaches `tph` rounded outline provider).
       - Walk up `SoftKeyView` and its parent row/keyboard `ViewGroup`s (`SoftKeyboardView`) and enforce `clipChildren = false` and `clipToPadding = false` so protruding ears/tail are never clipped by sibling keys or row bounds.

### 5.5 Crisp Samsung One UI Keypress Haptics
1. **Samsung Reference (`qj/i.java` in Honeyboard):**
   - Normal keypress triggers `VibrationEffect.semCreateWaveform(HapticFeedbackConstants.semGetVibrationIndex(index), -1, VibrationEffect.SemMagnitudeType.TYPE_TOUCH)` where `index = 100` if `vibrator.semGetSupportedVibrationType() == 1`, else `index = 1`, played with `AudioAttributes` (`contentType = 0`, `usage = 13` / `USAGE_ASSISTANCE_SONIFICATION`).
2. **Gboard Hook (`pxo.d(View, int)` + `pxo.f(int)`):**
   - Currently on this S24, Gboard (`dev.jason.com.google.android.inputmethod.latin`) plays `view.performHapticFeedback(9)` (`SemHaptic mType=50065`, ~114ms) and/or `VibrationEffect.startComposition().addPrimitive(1, scale)` (because `pref_modern_keypress_haptics_enabled=true` lowers `vibration_effect_min_sdk` from `1024` to `30`).
   - Hook `pxo.d(View view, int type)` (`beforeHookedMethod`):
     - When `type == 0` (basic key tap) and Gboard keypress vibration is enabled (`pxo.h()` / `enable_vibrate_on_keypress`), trigger Samsung's cached `VibrationEffect.semCreateWaveform(semGetVibrationIndex(100 or 1), -1, SemMagnitudeType.TYPE_TOUCH)` on a dedicated high-priority `HandlerThread` (`AudioAttributes` usage `13` / `VibrationAttributes.USAGE_TOUCH`), update `pxo.p = SystemClock.uptimeMillis()`, and return `null` (skipping Gboard's `performHapticFeedback(3)` / `addPrimitive(1)`).
     - Optionally suppress `type == 1` (key release `skm.e`) or map `type == 1` to no-op so keys feel crisp on press only, matching Samsung Keyboard (`qj.i.e` only fires on key-down).

### 5.6 Build-Specific Gotchas on S24 / Android 17 / `gboardpatches`
1. **Package Name Difference:** Gboard is installed as `dev.jason.com.google.android.inputmethod.latin` (not stock `com.google.android.inputmethod.latin`). Support both in `xposed_init` / scope config.
2. **`gboardpatches` Frosted Glass Conflict:** `gboard_patches_settings.xml` has `pref_frosted_glass_key_transparency_mode=theme`. `GboardFrostedGlassRuntime` mutates `InputView` / `.keytop` drawables and window opacity on `onConfigureWindow` and draw passes—make sure our `NinePatchDrawable` hook either runs after `GboardFrostedGlassRuntime` or disables/overrides frosted keycap alpha rewriting when Theme Park keycaps are active.
3. **`gboardpatches` Haptics Policy:** `pref_modern_keypress_haptics_enabled=true` forces `pxo.k(vibrator)` to `true` (`addPrimitive(1)`). Hooking `pxo.d(View, int)` at entry cleanly overrides both primitive-click and legacy `performHapticFeedback` paths regardless of `pref_modern_keypress_haptics_enabled`.
4. **FRRO & SELinux:** Never attempt direct file I/O from Gboard to `/data/resource-cache/*.frro` (`u:object_r:resourcecache_data_file:s0`) or `/data/user/0/com.samsung.android.themedesigner/...`; always read through `PackageManager.getResourcesForApplication("com.samsung.android.honeyboard")` (unblocked via `system_server` `AppsFilter` hook).
5. **Android 17 (`targetSdk=37`) & Edge-to-Edge:** `eva.aM()` applies bottom navbar padding on `InputView`; `navbar_background` in CSS controls the navigation bar backdrop color cleanly without extra hooks.
