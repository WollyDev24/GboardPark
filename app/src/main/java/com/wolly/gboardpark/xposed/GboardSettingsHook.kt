package com.wolly.gboardpark.xposed

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Field
import java.lang.reflect.Proxy

object GboardSettingsHook {
    private const val TAG = "GboardPark"
    private const val ENTRY_KEY = "gboardpark_settings_entry"
    private const val SCREEN_KEY = "gboardpark_screen"
    private const val KEY_ENABLED = "gboardpark_enabled"
    private const val KEY_SHAPED = "gboardpark_shaped_keycaps"
    private const val KEY_AUTO_THEME = "gboardpark_auto_theme"
    private const val KEY_MANUAL_DARK = "gboardpark_manual_dark"
    private const val KEY_HAPTICS = "gboardpark_samsung_haptics"
    private const val KEY_PER_KEY_HAPTICS = "gboardpark_per_key_haptics"
    private const val KEY_RELOAD = "gboardpark_reload_now"
    private const val KEY_THEME_PARK = "gboardpark_open_themepark"
    private const val KEY_COMPANION = "gboardpark_open_companion"

    private const val ARG_GBOARDPARK_PAGE = "gboardpark_page"
    private const val THEME_FRAGMENT_NAME =
        "com.google.android.apps.inputmethod.libs.theme.listing.ThemeListingFragment"
    private const val COMMON_FRAGMENT_CLASS =
        "com.google.android.libraries.inputmethod.preferencewidgets.CommonPreferenceFragment"
    private const val THEME_PARK_PKG = "com.samsung.android.themedesigner"
    private const val MODULE_PKG = "com.wolly.gboardpark"
    private const val MODULE_ACTIVITY = "com.wolly.gboardpark.ui.MainActivity"
    const val EXTRA_FROM_GBOARD_SETTINGS = "from_gboard_settings"

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var stringFieldsCache: List<Field>? = null

    @Volatile
    private var cachedFragmentField: Field? = null

    fun install(xposed: XposedInterface, settings: SettingsMethods?) {
        if (settings == null) {
            Log.w(TAG, "Skipping GboardSettingsHook: settings reflection targets unavailable")
            return
        }

        xposed.hook(settings.headerPopulateMethod).intercept { chain ->
            val result = chain.proceed()
            val fragment = chain.thisObject
            if (fragment != null) {
                try {
                    injectOrUpdateHeaderEntry(fragment, settings)
                } catch (t: Throwable) {
                    Log.e(TAG, "Failed injecting GboardPark settings entry", t)
                }
            }
            result
        }

        xposed.hook(settings.commonPopulateMethod).intercept { chain ->
            val result = chain.proceed()
            val fragment = chain.thisObject
            if (fragment != null &&
                !settings.preferenceHeaderFragmentClass.isInstance(fragment) &&
                isGboardParkPage(fragment, settings)
            ) {
                try {
                    populateNativePage(fragment, settings)
                } catch (t: Throwable) {
                    Log.e(TAG, "Failed populating native GboardPark settings page", t)
                }
            }
            result
        }

        xposed.hook(settings.fragmentOnResumeMethod).intercept { chain ->
            val result = chain.proceed()
            val fragment = chain.thisObject
            if (fragment != null) {
                try {
                    when {
                        settings.preferenceHeaderFragmentClass.isInstance(fragment) -> {
                            injectOrUpdateHeaderEntry(fragment, settings)
                        }
                        isGboardParkPage(fragment, settings) -> {
                            refreshNativePageState(fragment, settings)
                        }
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "Failed updating GboardPark settings state: ${t.message}")
                }
            }
            result
        }

        Log.i(TAG, "Installed GboardSettingsHook (native Material 3 page)")
    }

    private fun isGboardParkPage(fragment: Any, s: SettingsMethods): Boolean {
        val args = s.getArgumentsMethod.invoke(fragment) as? Bundle ?: return false
        return args.getBoolean(ARG_GBOARDPARK_PAGE, false)
    }

    private fun injectOrUpdateHeaderEntry(fragment: Any, s: SettingsMethods) {
        val screen = s.getPreferenceScreenMethod.invoke(fragment) ?: return
        val existing = s.findPreferenceMethod.invoke(screen, ENTRY_KEY)
        if (existing != null) {
            val ctx = s.contextField.get(existing) as? Context ?: return
            s.setSummaryMethod.invoke(existing, buildSummary(ctx))
            return
        }

        val themePref = findThemePreference(screen, s)
        val parentGroup = themePref?.let { s.parentGroupField.get(it) } ?: screen
        val ctx = ((themePref?.let { s.contextField.get(it) }) ?: s.contextField.get(screen)) as? Context
            ?: return

        val entry = s.headerPreferenceCtor.newInstance(ctx, null)
        s.setKeyMethod.invoke(entry, ENTRY_KEY)
        s.setTitleMethod.invoke(entry, "GboardPark")
        s.setSummaryMethod.invoke(entry, buildSummary(ctx))

        if (themePref != null) {
            val themeIcon = s.getIconDrawableMethod.invoke(themePref) as? Drawable
            val clonedIcon = themeIcon?.constantState?.newDrawable(ctx.resources)?.mutate() ?: themeIcon
            if (clonedIcon != null) {
                s.setIconDrawableMethod.invoke(entry, clonedIcon)
            }
        }

        val fragmentField = cachedFragmentField ?: findFragmentField(s)
        if (fragmentField != null) {
            fragmentField.set(entry, COMMON_FRAGMENT_CLASS)
            s.extrasField.set(entry, Bundle().apply { putBoolean(ARG_GBOARDPARK_PAGE, true) })
        } else {
            // Fallback to opening companion Activity if fragment field lookup ever failed
            val listenerType = s.onClickListenerField.type
            val clickProxy = Proxy.newProxyInstance(listenerType.classLoader, arrayOf(listenerType)) { _, _, _ ->
                launchCompanionActivity(ctx)
                true
            }
            s.onClickListenerField.set(entry, clickProxy)
        }

        val count = (s.getPreferenceCountMethod.invoke(parentGroup) as? Int) ?: 0
        var themeIndex = -1
        if (themePref != null) {
            for (i in 0 until count) {
                if (s.getPreferenceAtMethod.invoke(parentGroup, i) === themePref) {
                    themeIndex = i
                    break
                }
            }
        }

        if (themeIndex >= 0 && themeIndex < count - 1) {
            val children = ArrayList<Any>(count)
            for (i in 0 until count) {
                s.getPreferenceAtMethod.invoke(parentGroup, i)?.let { children.add(it) }
            }
            for ((i, child) in children.withIndex()) {
                val newOrder = if (i <= themeIndex) i else i + 1
                s.setOrderMethod.invoke(child, newOrder)
            }
            s.setOrderMethod.invoke(entry, themeIndex + 1)
        }

        s.addPreferenceMethod.invoke(parentGroup, entry)
        Log.i(TAG, "Injected GboardPark settings entry under Theme (themeIndex=$themeIndex/$count)")
    }

    private fun populateNativePage(fragment: Any, s: SettingsMethods) {
        val existing = s.getPreferenceScreenMethod.invoke(fragment)
        if (existing != null && s.findPreferenceMethod.invoke(existing, KEY_ENABLED) != null) {
            refreshNativePageState(fragment, s)
            return
        }

        val prefMgr = s.preferenceManagerField.get(fragment) ?: return
        val ctx = s.prefManagerContextField.get(prefMgr) as? Context ?: return
        ThemeRepository.initContext(ctx)
        ThemeRepository.ensureReady(ctx)

        val screen = s.preferenceScreenCtor.newInstance(ctx, null)
        s.onAttachedToHierarchyMethod.invoke(screen, prefMgr)
        s.setKeyMethod.invoke(screen, SCREEN_KEY)
        s.setTitleMethod.invoke(screen, "GboardPark")

        // 1. Theme Park category
        val themeCategory = createCategory(ctx, s, "gboardpark_cat_theme", "Theme Park")
        s.addPreferenceMethod.invoke(screen, themeCategory)

        lateinit var manualDarkSwitch: Any
        lateinit var reloadPref: Any

        val enabledSwitch = createSwitch(
            ctx = ctx,
            s = s,
            key = KEY_ENABLED,
            title = "Theme Park styling",
            summary = "Apply active Samsung Theme Park colors to Gboard",
            checked = ThemeRepository.isThemingEnabled(),
        ) { newVal ->
            ThemeRepository.setLocalPref(ctx, ThemeRepository.PREF_ENABLED, newVal)
            s.setEnabledMethod.invoke(
                manualDarkSwitch,
                newVal && !ThemeRepository.isAutoColorThemeEnabled(),
            )
            GboardThemeHook.reloadNow(ctx, reason = "native-settings-enabled")
            mainHandler.post { s.setSummaryMethod.invoke(reloadPref, buildDetailedStatus(ctx)) }
            true
        }
        s.addPreferenceMethod.invoke(themeCategory, enabledSwitch)

        val shapedSwitch = createSwitch(
            ctx = ctx,
            s = s,
            key = KEY_SHAPED,
            title = "Shaped keycaps",
            summary = "Use custom .9.png keycap shapes from Theme Park",
            checked = ThemeRepository.isShapedKeycapsEnabled(),
        ) { newVal ->
            ThemeRepository.setLocalPref(ctx, ThemeRepository.PREF_SHAPED_KEYCAPS, newVal)
            GboardThemeHook.reloadNow(ctx, reason = "native-settings-shaped")
            mainHandler.post { s.setSummaryMethod.invoke(reloadPref, buildDetailedStatus(ctx)) }
            true
        }
        s.addPreferenceMethod.invoke(themeCategory, shapedSwitch)

        val autoThemeSwitch = createSwitch(
            ctx = ctx,
            s = s,
            key = KEY_AUTO_THEME,
            title = "Automatic color theme",
            summary = "Follow system light and dark mode",
            checked = ThemeRepository.isAutoColorThemeEnabled(),
        ) { newVal ->
            ThemeRepository.setLocalPref(ctx, ThemeRepository.PREF_AUTO_THEME, newVal)
            s.setEnabledMethod.invoke(
                manualDarkSwitch,
                ThemeRepository.isThemingEnabled() && !newVal,
            )
            GboardThemeHook.reloadNow(ctx, reason = "native-settings-auto-theme")
            mainHandler.post { s.setSummaryMethod.invoke(reloadPref, buildDetailedStatus(ctx)) }
            true
        }
        s.addPreferenceMethod.invoke(themeCategory, autoThemeSwitch)

        val initialManualDark = ThemeRepository.isManualDarkMode()
        manualDarkSwitch = createSwitch(
            ctx = ctx,
            s = s,
            key = KEY_MANUAL_DARK,
            title = "Dark mode",
            summary = manualDarkSummary(initialManualDark),
            checked = initialManualDark,
        ) { newVal ->
            ThemeRepository.setLocalPref(ctx, ThemeRepository.PREF_MANUAL_DARK, newVal)
            s.setSummaryMethod.invoke(manualDarkSwitch, manualDarkSummary(newVal))
            GboardThemeHook.reloadNow(ctx, reason = "native-settings-manual-dark")
            mainHandler.post { s.setSummaryMethod.invoke(reloadPref, buildDetailedStatus(ctx)) }
            true
        }
        s.addPreferenceMethod.invoke(themeCategory, manualDarkSwitch)

        // 2. Haptics category
        val hapticsCategory = createCategory(ctx, s, "gboardpark_cat_haptics", "Haptics")
        s.addPreferenceMethod.invoke(screen, hapticsCategory)

        val hapticsSwitch = createSwitch(
            ctx = ctx,
            s = s,
            key = KEY_HAPTICS,
            title = "Samsung One UI haptics",
            summary = "Use crisp Samsung keyboard vibration feedback",
            checked = ThemeRepository.isSamsungHapticsEnabled(),
        ) { newVal ->
            ThemeRepository.setLocalPref(ctx, ThemeRepository.PREF_SAMSUNG_HAPTICS, newVal)
            true
        }
        s.addPreferenceMethod.invoke(hapticsCategory, hapticsSwitch)

        val perKeyHapticsSwitch = createSwitch(
            ctx = ctx,
            s = s,
            key = KEY_PER_KEY_HAPTICS,
            title = "Per-key haptic differentiation",
            summary = "Distinct Samsung feedback for Space, Delete, Enter, modifiers, and gestures",
            checked = ThemeRepository.isPerKeyHapticsEnabled(),
        ) { newVal ->
            ThemeRepository.setLocalPref(ctx, ThemeRepository.PREF_PER_KEY_HAPTICS, newVal)
            true
        }
        s.addPreferenceMethod.invoke(hapticsCategory, perKeyHapticsSwitch)

        // 3. Theme status & shortcuts category
        val statusCategory = createCategory(ctx, s, "gboardpark_cat_status", "Theme status")
        s.addPreferenceMethod.invoke(screen, statusCategory)

        reloadPref = createActionPreference(
            ctx = ctx,
            s = s,
            key = KEY_RELOAD,
            title = "Reload Theme Park theme",
            summary = buildDetailedStatus(ctx),
        ) {
            GboardThemeHook.reloadNow(ctx, reason = "native-settings-reload", force = true)
            s.setSummaryMethod.invoke(reloadPref, buildDetailedStatus(ctx))
            Toast.makeText(ctx, "GboardPark theme reloaded", Toast.LENGTH_SHORT).show()
            true
        }
        s.addPreferenceMethod.invoke(statusCategory, reloadPref)

        val openThemeParkPref = createActionPreference(
            ctx = ctx,
            s = s,
            key = KEY_THEME_PARK,
            title = "Open Samsung Theme Park",
            summary = "Edit colors or key shapes; Gboard updates automatically",
        ) {
            val launch = ctx.packageManager.getLaunchIntentForPackage(THEME_PARK_PKG)
            if (launch != null) {
                if (ctx !is Activity) launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(launch)
            } else {
                Toast.makeText(ctx, "Samsung Theme Park not installed", Toast.LENGTH_SHORT).show()
            }
            true
        }
        s.addPreferenceMethod.invoke(statusCategory, openThemeParkPref)

        val previewPref = createActionPreference(
            ctx = ctx,
            s = s,
            key = KEY_COMPANION,
            title = "Preview & diagnostics",
            summary = "Inspect extracted swatches, keycap shapes, and test input",
        ) {
            launchCompanionActivity(ctx)
            true
        }
        s.addPreferenceMethod.invoke(statusCategory, previewPref)

        // Attach PreferenceScreen to PreferenceManager (sets cgx.c) BEFORE binding dependencies
        s.setPreferenceScreenMethod.invoke(fragment, screen)
        s.setDependencyMethod.invoke(shapedSwitch, KEY_ENABLED)
        s.setDependencyMethod.invoke(autoThemeSwitch, KEY_ENABLED)
        s.setDependencyMethod.invoke(perKeyHapticsSwitch, KEY_HAPTICS)
        s.setEnabledMethod.invoke(
            manualDarkSwitch,
            ThemeRepository.isThemingEnabled() && !ThemeRepository.isAutoColorThemeEnabled(),
        )

        Log.i(TAG, "Populated native Material 3 GboardPark settings page")
    }

    private fun refreshNativePageState(fragment: Any, s: SettingsMethods) {
        val screen = s.getPreferenceScreenMethod.invoke(fragment) ?: return
        val enabledPref = s.findPreferenceMethod.invoke(screen, KEY_ENABLED) ?: return
        val ctx = s.contextField.get(enabledPref) as? Context ?: return

        try {
            if (ThemeRepository.hasPendingChange(ctx)) {
                ThemeRepository.refresh(ctx)
            }
        } catch (_: Throwable) {
        }

        val themingEnabled = ThemeRepository.isThemingEnabled()
        val autoTheme = ThemeRepository.isAutoColorThemeEnabled()
        val manualDark = ThemeRepository.isManualDarkMode()

        s.setCheckedMethod.invoke(enabledPref, themingEnabled)
        s.findPreferenceMethod.invoke(screen, KEY_SHAPED)?.let {
            s.setCheckedMethod.invoke(it, ThemeRepository.isShapedKeycapsEnabled())
        }
        s.findPreferenceMethod.invoke(screen, KEY_AUTO_THEME)?.let {
            s.setCheckedMethod.invoke(it, autoTheme)
        }
        s.findPreferenceMethod.invoke(screen, KEY_MANUAL_DARK)?.let {
            s.setCheckedMethod.invoke(it, manualDark)
            s.setSummaryMethod.invoke(it, manualDarkSummary(manualDark))
            s.setEnabledMethod.invoke(it, themingEnabled && !autoTheme)
        }
        s.findPreferenceMethod.invoke(screen, KEY_HAPTICS)?.let {
            s.setCheckedMethod.invoke(it, ThemeRepository.isSamsungHapticsEnabled())
        }
        s.findPreferenceMethod.invoke(screen, KEY_PER_KEY_HAPTICS)?.let {
            s.setCheckedMethod.invoke(it, ThemeRepository.isPerKeyHapticsEnabled())
        }
        s.findPreferenceMethod.invoke(screen, KEY_RELOAD)?.let {
            s.setSummaryMethod.invoke(it, buildDetailedStatus(ctx))
        }
    }

    private fun manualDarkSummary(isDark: Boolean): String =
        if (isDark) "Use dark Theme Park palette" else "Use light Theme Park palette"

    private fun createCategory(ctx: Context, s: SettingsMethods, key: String, title: String): Any {
        return s.preferenceCategoryCtor.newInstance(ctx).apply {
            s.persistentField.setBoolean(this, false)
            s.setKeyMethod.invoke(this, key)
            s.setTitleMethod.invoke(this, title)
            s.setIconSpaceReservedMethod.invoke(this, false)
        }
    }

    private fun createSwitch(
        ctx: Context,
        s: SettingsMethods,
        key: String,
        title: String,
        summary: String,
        checked: Boolean,
        onChange: (Boolean) -> Boolean,
    ): Any {
        val sw = s.switchPreferenceCtor.newInstance(ctx)
        s.persistentField.setBoolean(sw, false)
        s.setKeyMethod.invoke(sw, key)
        s.setTitleMethod.invoke(sw, title)
        s.setSummaryMethod.invoke(sw, summary)
        s.setIconSpaceReservedMethod.invoke(sw, false)
        s.setCheckedMethod.invoke(sw, checked)

        val listenerType = s.onChangeListenerField.type
        val proxy = Proxy.newProxyInstance(listenerType.classLoader, arrayOf(listenerType)) { _, _, args ->
            val newVal = args?.getOrNull(0) as? Boolean ?: return@newProxyInstance false
            onChange(newVal)
        }
        s.onChangeListenerField.set(sw, proxy)
        return sw
    }

    private fun createActionPreference(
        ctx: Context,
        s: SettingsMethods,
        key: String,
        title: String,
        summary: String,
        onClick: () -> Boolean,
    ): Any {
        val pref = s.preferenceCtor.newInstance(ctx)
        s.persistentField.setBoolean(pref, false)
        s.setKeyMethod.invoke(pref, key)
        s.setTitleMethod.invoke(pref, title)
        s.setSummaryMethod.invoke(pref, summary)
        s.setIconSpaceReservedMethod.invoke(pref, false)

        val listenerType = s.onClickListenerField.type
        val proxy = Proxy.newProxyInstance(listenerType.classLoader, arrayOf(listenerType)) { _, _, _ ->
            onClick()
        }
        s.onClickListenerField.set(pref, proxy)
        return pref
    }

    private fun launchCompanionActivity(ctx: Context) {
        try {
            val launchIntent = Intent(Intent.ACTION_MAIN).apply {
                setClassName(MODULE_PKG, MODULE_ACTIVITY)
                putExtra(EXTRA_FROM_GBOARD_SETTINGS, true)
                if (ctx !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            ctx.startActivity(launchIntent)
        } catch (t: Throwable) {
            Log.e(TAG, "Failed launching GboardPark companion activity", t)
        }
    }

    private fun findThemePreference(group: Any, s: SettingsMethods): Any? {
        val count = (s.getPreferenceCountMethod.invoke(group) as? Int) ?: 0
        val stringFields = getPreferenceStringFields(s)
        for (i in 0 until count) {
            val child = s.getPreferenceAtMethod.invoke(group, i) ?: continue
            for (f in stringFields) {
                if (f.get(child) == THEME_FRAGMENT_NAME) {
                    cachedFragmentField = f
                    return child
                }
            }
            if (s.preferenceGroupClass.isInstance(child)) {
                findThemePreference(child, s)?.let { return it }
            }
        }
        return null
    }

    private fun findFragmentField(s: SettingsMethods): Field? {
        // Fallback if Theme preference wasn't present: Preference.t is historically named "t" or holds Fragment class name
        return cachedFragmentField ?: getPreferenceStringFields(s).firstOrNull { it.name == "t" }
    }

    private fun getPreferenceStringFields(s: SettingsMethods): List<Field> {
        stringFieldsCache?.let { return it }
        val fields = s.preferenceClass.declaredFields
            .filter { it.type == String::class.java }
            .onEach { it.isAccessible = true }
        stringFieldsCache = fields
        return fields
    }

    private fun buildSummary(context: Context): String {
        try {
            if (ThemeRepository.hasPendingChange(context)) {
                ThemeRepository.refresh(context)
            } else {
                ThemeRepository.ensureReady(context)
            }
        } catch (_: Throwable) {
        }

        val haptics = ThemeRepository.isSamsungHapticsEnabled()
        if (!ThemeRepository.isThemingEnabled()) {
            return if (haptics) {
                "Disabled • Samsung haptics on"
            } else {
                "Disabled"
            }
        }

        val palette = ThemeRepository.currentPalette
        if (palette == null || !palette.isOpenThemeInstalled) {
            return "No Samsung Theme Park overlay active"
        }

        val modeSuffix = if (ThemeRepository.isAutoColorThemeEnabled()) {
            ""
        } else if (ThemeRepository.isManualDarkMode()) {
            " (Dark)"
        } else {
            " (Light)"
        }
        val shaped = ThemeRepository.isShapedKeycapsEnabled() && palette.hasKeycapNinePatches()
        return when {
            shaped && haptics -> "Theme Park active$modeSuffix • Shaped keycaps & haptics"
            !shaped && haptics -> "Theme Park active$modeSuffix • Colors & Samsung haptics"
            shaped && !haptics -> "Theme Park active$modeSuffix • Shaped keycaps"
            else -> "Theme Park active$modeSuffix • Colors only"
        }
    }

    private fun buildDetailedStatus(context: Context): String {
        try {
            if (ThemeRepository.hasPendingChange(context)) {
                ThemeRepository.refresh(context)
            } else {
                ThemeRepository.ensureReady(context)
            }
        } catch (_: Throwable) {
        }

        val p = ThemeRepository.currentPalette
        if (p == null || !p.isOpenThemeInstalled) {
            return "No Theme Park overlay detected (tap to retry)"
        }
        val tag = p.overlayTag.ifEmpty { "custom" }
        val shapedText = if (p.hasKeycapNinePatches()) "9-patch keycaps ready" else "colors only"
        val enabledText = if (ThemeRepository.isThemingEnabled()) "Active" else "Paused"
        val modeText = if (ThemeRepository.isAutoColorThemeEnabled()) {
            "Auto"
        } else if (ThemeRepository.isManualDarkMode()) {
            "Dark"
        } else {
            "Light"
        }
        return "$enabledText • $modeText • $tag (${p.fingerprint}) • $shapedText"
    }
}
