package com.wolly.gboardpark.xposed

import android.content.Context
import android.util.Log
import com.wolly.gboardpark.theme.GboardZipThemeCompiler
import com.wolly.gboardpark.theme.NinePatchDecoder
import com.wolly.gboardpark.theme.ThemeParkExtractor
import com.wolly.gboardpark.theme.ThemeParkPalette
import io.github.libxposed.api.XposedInterface

object ThemeRepository {
    private const val TAG = "GboardPark"
    private const val REMOTE_PREFS = "gboardpark_prefs"
    private const val LOCAL_PREFS = "gboardpark_local_prefs"
    private const val SNAPSHOT_FILE = "themepark_snapshot.bin"

    const val PREF_ENABLED = "enabled"
    const val PREF_SHAPED_KEYCAPS = "shaped_keycaps"
    const val PREF_SAMSUNG_HAPTICS = "samsung_haptics"
    const val PREF_PER_KEY_HAPTICS = "per_key_haptics"
    const val PREF_AUTO_THEME = "auto_theme"
    const val PREF_MANUAL_DARK = "manual_dark"
    const val PREF_UPDATED_AT = "updated_at"

    data class DecodedModeKeycaps(
        val normal: NinePatchDecoder.DecodedKeycap?,
        val number: NinePatchDecoder.DecodedKeycap?,
        val function: NinePatchDecoder.DecodedKeycap?,
    )

    @Volatile
    var xposed: XposedInterface? = null

    @Volatile
    private var appContext: Context? = null

    @Volatile
    var currentPalette: ThemeParkPalette? = null
        private set

    @Volatile
    var lightKeycaps: DecodedModeKeycaps? = null
        private set

    @Volatile
    var darkKeycaps: DecodedModeKeycaps? = null
        private set

    @Volatile
    var currentDarkMode: Boolean = false

    @Volatile
    private var lastAppliedStateKey: String? = null

    @Volatile
    private var lastCompiledZipKey: String? = null

    @Volatile
    private var lastOverlaySignature: String? = null

    fun initContext(context: Context) {
        if (appContext == null) {
            appContext = context.applicationContext ?: context
        }
    }

    fun isThemingEnabled(): Boolean = readPref(PREF_ENABLED, true)

    fun isShapedKeycapsEnabled(): Boolean = readPref(PREF_SHAPED_KEYCAPS, true)

    fun isSamsungHapticsEnabled(): Boolean = readPref(PREF_SAMSUNG_HAPTICS, true)

    fun isPerKeyHapticsEnabled(): Boolean = readPref(PREF_PER_KEY_HAPTICS, true)

    fun isAutoColorThemeEnabled(): Boolean = readPref(PREF_AUTO_THEME, true)

    fun isManualDarkMode(): Boolean = readPref(PREF_MANUAL_DARK, true)

    fun resolveEffectiveDarkMode(systemIsDark: Boolean): Boolean =
        if (isAutoColorThemeEnabled()) systemIsDark else isManualDarkMode()

    fun setLocalPref(context: Context, key: String, value: Boolean) {
        val ctx = context.applicationContext ?: context
        appContext = ctx
        val localPrefs = ctx.getSharedPreferences(LOCAL_PREFS, Context.MODE_PRIVATE)
        val curEnabled = if (key == PREF_ENABLED) value else isThemingEnabled()
        val curShaped = if (key == PREF_SHAPED_KEYCAPS) value else isShapedKeycapsEnabled()
        val curHaptics = if (key == PREF_SAMSUNG_HAPTICS) value else isSamsungHapticsEnabled()
        val curPerKeyHaptics = if (key == PREF_PER_KEY_HAPTICS) value else isPerKeyHapticsEnabled()
        val curAutoTheme = if (key == PREF_AUTO_THEME) value else isAutoColorThemeEnabled()
        val curManualDark = if (key == PREF_MANUAL_DARK) value else isManualDarkMode()
        localPrefs.edit()
            .putBoolean(PREF_ENABLED, curEnabled)
            .putBoolean(PREF_SHAPED_KEYCAPS, curShaped)
            .putBoolean(PREF_SAMSUNG_HAPTICS, curHaptics)
            .putBoolean(PREF_PER_KEY_HAPTICS, curPerKeyHaptics)
            .putBoolean(PREF_AUTO_THEME, curAutoTheme)
            .putBoolean(PREF_MANUAL_DARK, curManualDark)
            .putLong(PREF_UPDATED_AT, System.currentTimeMillis())
            .commit()
    }

    private fun readPref(key: String, defaultValue: Boolean): Boolean {
        return try {
            val localPrefs = appContext?.getSharedPreferences(LOCAL_PREFS, Context.MODE_PRIVATE)
            val remotePrefs = try {
                xposed?.getRemotePreferences(REMOTE_PREFS)
            } catch (_: Throwable) {
                null
            }
            val localTs = localPrefs?.getLong(PREF_UPDATED_AT, 0L) ?: 0L
            val remoteTs = remotePrefs?.getLong(PREF_UPDATED_AT, 0L) ?: 0L
            if (localPrefs != null && localTs >= remoteTs && localPrefs.contains(key)) {
                localPrefs.getBoolean(key, defaultValue)
            } else {
                remotePrefs?.getBoolean(key, defaultValue) ?: defaultValue
            }
        } catch (_: Throwable) {
            defaultValue
        }
    }

    @Synchronized
    fun ensureReady(context: Context): Boolean {
        initContext(context)
        if (lastAppliedStateKey != null) return true
        return refresh(context)
    }

    fun hasPendingChange(context: Context): Boolean {
        initContext(context)
        val enabled = isThemingEnabled()
        val shaped = isShapedKeycapsEnabled()
        val autoTheme = isAutoColorThemeEnabled()
        val manualDark = isManualDarkMode()
        val currentState = lastAppliedStateKey
        if (!enabled) {
            return currentState != "disabled"
        }
        val sig = ThemeParkExtractor.peekOverlaySignature(context) ?: return currentState == null
        return lastOverlaySignature != sig ||
            currentState == null ||
            currentState == "disabled" ||
            !currentState.contains("_shaped=${shaped}_auto=${autoTheme}_dark=${manualDark}_")
    }

    /**
     * Loads the latest Theme Park palette (live FRRO via PackageManager, falling back to
     * remote snapshot file synced from companion app), recompiles Gboard ZIP themes if needed,
     * and returns true if the effective enabled/overlay/shaped/dark state changed since last apply.
     */
    @Synchronized
    fun refresh(context: Context, forceReextract: Boolean = false): Boolean {
        initContext(context)
        val enabled = isThemingEnabled()
        val shapedActive = isShapedKeycapsEnabled()
        val autoTheme = isAutoColorThemeEnabled()
        val manualDark = isManualDarkMode()
        if (!enabled) {
            val changed = lastAppliedStateKey != "disabled"
            lastAppliedStateKey = "disabled"
            if (changed) {
                Log.i(TAG, "Theme Park styling disabled by preference; reverting Gboard theme")
            }
            return changed
        }

        var palette = ThemeParkExtractor.extractFromResources(context)
        var source = "live-frro"
        ThemeParkExtractor.peekOverlaySignature(context)?.let { lastOverlaySignature = it }
        if (palette == null) {
            palette = loadRemoteSnapshot()
            source = "remote-snapshot"
        }
        if (palette == null || !palette.isOpenThemeInstalled) {
            currentPalette = palette
            lightKeycaps = null
            darkKeycaps = null
            val changed = lastAppliedStateKey != "no_open_theme"
            lastAppliedStateKey = "no_open_theme"
            lastCompiledZipKey = null
            if (changed) {
                Log.i(TAG, "Theme Park open_theme_installed=false via $source; reverting to stock theme")
            }
            return changed
        }

        val zipKey = "${palette.fingerprint}_shaped=${shapedActive}_${GboardZipThemeCompiler.COMPILER_VERSION}"
        val stateKey = "enabled_${palette.fingerprint}_shaped=${shapedActive}_auto=${autoTheme}_dark=${manualDark}_${GboardZipThemeCompiler.COMPILER_VERSION}"
        val needRecompile = forceReextract || zipKey != lastCompiledZipKey
        val changed = forceReextract || stateKey != lastAppliedStateKey

        if (needRecompile) {
            currentPalette = palette
            lightKeycaps = DecodedModeKeycaps(
                normal = NinePatchDecoder.decode(palette.normalKeyLight),
                number = NinePatchDecoder.decode(palette.numberKeyLight),
                function = NinePatchDecoder.decode(palette.functionKeyLight),
            )
            darkKeycaps = DecodedModeKeycaps(
                normal = NinePatchDecoder.decode(palette.normalKeyDark),
                number = NinePatchDecoder.decode(palette.numberKeyDark),
                function = NinePatchDecoder.decode(palette.functionKeyDark),
            )
            GboardZipThemeCompiler.compile(
                filesDir = context.filesDir,
                palette = palette,
                shapedKeycapsActive = shapedActive && palette.hasKeycapNinePatches(),
            )
            lastCompiledZipKey = zipKey
            Log.i(
                TAG,
                "Compiled Theme Park (${palette.overlayTag}, fp=${palette.fingerprint}, src=$source, " +
                    "shaped=$shapedActive, lightNinePatch=${lightKeycaps?.normal != null}, darkNinePatch=${darkKeycaps?.normal != null})",
            )
        }
        if (changed) {
            lastAppliedStateKey = stateKey
            Log.i(TAG, "Theme state updated: auto=$autoTheme, manualDark=$manualDark")
        }
        return changed
    }

    fun keycapsFor(isDark: Boolean): DecodedModeKeycaps? = if (isDark) darkKeycaps else lightKeycaps

    private fun loadRemoteSnapshot(): ThemeParkPalette? {
        val xp = xposed ?: return null
        return try {
            xp.openRemoteFile(SNAPSHOT_FILE).use { pfd ->
                android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).use { inp ->
                    ThemeParkPalette.fromBytes(inp.readBytes())
                }
            }
        } catch (_: Throwable) {
            null
        }
    }
}
