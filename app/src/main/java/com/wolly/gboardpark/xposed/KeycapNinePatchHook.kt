package com.wolly.gboardpark.xposed

import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.util.Log
import android.view.View
import android.view.ViewGroup
import com.wolly.gboardpark.theme.NinePatchDecoder
import io.github.libxposed.api.XposedInterface

object KeycapNinePatchHook {
    private const val TAG = "GboardPark"
    private const val MARKER_TAG_ID = 0x5A474250 // "ZGBP"
    private const val KEYCAP_ASSET_DENSITY_DPI = 480f // 110x114 asset authored at xxhdpi (480dpi)

    private val EXCLUDED_TAGS = arrayOf(
        "transparent",
        "for-candidate-key",
        "for-action-key-holder",
        "for-capslock-key-holder",
        "for-dashboard-key",
        "for-category-key",
        "for-candidates-expansion-key",
        "for-numpad-big-panel-holder",
    )

    fun install(xposed: XposedInterface, classLoader: ClassLoader, methods: ResolvedMethods) {
        // Hook StylePropertyManager.applyStyleTree (rrw.d(View, List))
        xposed.hook(methods.applyStyleTreeMethod).intercept { chain ->
            val result = chain.proceed()
            val view = chain.getArg(0) as? View
            if (view != null) {
                applyRecursivelyIfKeytop(view)
            }
            result
        }

        // Hook SoftKeyView.initView (SoftKeyView.w())
        xposed.hook(methods.softKeyInitMethod).intercept { chain ->
            val result = chain.proceed()
            val view = chain.thisObject as? View
            if (view != null) {
                applyRecursivelyIfKeytop(view)
            }
            result
        }

        // Prevent GboardPatches FrostedGlass from overwriting alpha on our .9.png keycaps
        try {
            val frostedCls = classLoader.loadClass(
                "dev.jason.gboardpatches.extension.frostedglass.GboardFrostedGlassRuntime",
            )
            frostedCls.declaredMethods.firstOrNull {
                it.name == "applyKeyOpacity" && it.parameterCount == 3
            }?.let { m ->
                xposed.hook(m).intercept { chain ->
                    val drawable = chain.getArg(1) as? Drawable
                    if (drawable is NinePatchDecoder.OpticalInsetDrawable) {
                        return@intercept null
                    }
                    chain.proceed()
                }
                Log.i(TAG, "Installed FrostedGlass guard for OpticalInsetDrawable")
            }
        } catch (_: ClassNotFoundException) {
        } catch (t: Throwable) {
            Log.w(TAG, "Optional FrostedGlass guard skipped: ${t.message}")
        }

        Log.i(TAG, "Installed KeycapNinePatchHook")
    }

    private fun applyRecursivelyIfKeytop(root: View) {
        if (!ThemeRepository.isThemingEnabled() || !ThemeRepository.isShapedKeycapsEnabled()) {
            return
        }
        val palette = ThemeRepository.currentPalette ?: return
        if (!palette.isOpenThemeInstalled) return

        val isDark = ThemeRepository.currentDarkMode
        val modeKeycaps = ThemeRepository.keycapsFor(isDark) ?: return
        val pressedColor = palette.color(
            isDark,
            "key_pressed_background_color_open_theme",
            if (isDark) 0xFF9E50EB.toInt() else 0xFFB271F3.toInt(),
        )

        walkAndApply(root, modeKeycaps, pressedColor)
    }

    private fun walkAndApply(
        view: View,
        keycaps: ThemeRepository.DecodedModeKeycaps,
        pressedColor: Int,
    ) {
        val tagStr = view.tag as? String
        if (tagStr != null && isEligibleKeytopTag(tagStr)) {
            applyNinePatchToKeytop(view, tagStr, keycaps, pressedColor)
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                walkAndApply(view.getChildAt(i), keycaps, pressedColor)
            }
        }
    }

    private fun isEligibleKeytopTag(tag: String): Boolean {
        if (!tag.contains("keytop")) return false
        for (excl in EXCLUDED_TAGS) {
            if (tag.contains(excl)) return false
        }
        return true
    }

    private fun hasEligibleKeytopDescendant(group: ViewGroup): Boolean {
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            val childTag = child.tag as? String
            if (childTag != null && isEligibleKeytopTag(childTag) && child.background != null) {
                return true
            }
            if (child is ViewGroup && hasEligibleKeytopDescendant(child)) {
                return true
            }
        }
        return false
    }

    private fun selectKeycap(
        tag: String,
        keycaps: ThemeRepository.DecodedModeKeycaps,
    ): NinePatchDecoder.DecodedKeycap? {
        return when {
            tag.contains("for-action-key") ||
                tag.contains("dark") ||
                tag.contains("for-capslock-key") ||
                tag.contains("for-modifier-key") -> keycaps.function ?: keycaps.normal

            tag.contains("for-numpad") -> keycaps.number ?: keycaps.normal
            else -> keycaps.normal
        }
    }

    private fun applyNinePatchToKeytop(
        view: View,
        tagStr: String,
        keycaps: ThemeRepository.DecodedModeKeycaps,
        pressedColor: Int,
    ) {
        val origPadL = view.paddingLeft
        val origPadT = view.paddingTop
        val origPadR = view.paddingRight
        val origPadB = view.paddingBottom

        val existingBg = view.background ?: return
        if (view is ViewGroup && hasEligibleKeytopDescendant(view)) {
            return
        }

        val keycap = selectKeycap(tagStr, keycaps) ?: return
        val currentFp = "${ThemeRepository.currentPalette?.fingerprint}_${ThemeRepository.currentDarkMode}_${keycap.hashCode()}_${origPadL}_${origPadT}_${origPadR}_${origPadB}"
        if (existingBg is NinePatchDecoder.OpticalInsetDrawable && view.getTag(MARKER_TAG_ID) == currentFp) {
            return
        }

        // Preserve Gboard's CSS inset & edge padding
        val bgPadding = Rect()
        existingBg.getPadding(bgPadding)
        val baseInset = Rect(
            maxOf(bgPadding.left, origPadL),
            maxOf(bgPadding.top, origPadT),
            maxOf(bgPadding.right, origPadR),
            maxOf(bgPadding.bottom, origPadB),
        )

        val densityDpi = view.resources.displayMetrics.densityDpi
        val opticalScale = (densityDpi / KEYCAP_ASSET_DENSITY_DPI).coerceIn(0.6f, 1.5f)

        val drawable = keycap.createStateListDrawable(
            resources = view.resources,
            pressedColor = pressedColor,
            baseInset = baseInset,
            opticalScale = opticalScale,
        )

        view.background = drawable
        view.setPadding(origPadL, origPadT, origPadR, origPadB)
        view.elevation = 0f
        view.outlineAmbientShadowColor = Color.TRANSPARENT
        view.outlineSpotShadowColor = Color.TRANSPARENT
        view.clipToOutline = false
        view.outlineProvider = null
        view.setTag(MARKER_TAG_ID, currentFp)

        disableAncestorClipping(view)
    }

    private fun disableAncestorClipping(view: View) {
        var parent = view.parent
        var depth = 0
        while (parent is ViewGroup && depth < 7) {
            parent.clipChildren = false
            parent.clipToPadding = false
            val name = parent.javaClass.name
            if (name.endsWith("KeyboardViewHolder") || name.endsWith("SoftKeyboardView")) {
                // Keep KeyboardViewHolder unclipped too so top-row ears are never cut off
                if (name.endsWith("KeyboardViewHolder")) break
            }
            parent = parent.parent
            depth++
        }
    }
}
