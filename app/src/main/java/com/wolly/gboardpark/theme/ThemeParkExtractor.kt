package com.wolly.gboardpark.theme

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.res.AssetFileDescriptor
import android.content.res.Configuration
import android.content.res.Resources
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import android.util.TypedValue
import java.io.File
import java.security.MessageDigest

object ThemeParkExtractor {
    private const val TAG = "GboardPark"
    const val HONEYBOARD_PKG = "com.samsung.android.honeyboard"

    private val MAPPED_COLOR_NAMES = listOf(
        "keyboard_background_color_open_theme",
        "navigation_bar_background_color_open_theme",
        "floating_keyboard_border_open_theme",
        "normal_key_background_color_open_theme",
        "number_key_background_color_open_theme",
        "function_key_background_color_open_theme",
        "key_pressed_background_color_open_theme",
        "main_text_color_open_theme",
        "main_text_disabled_color_open_theme",
        "secondary_text_color_open_theme",
        "symbol_half_text_color_open_theme",
        "main_icon_normal_color_open_theme",
        "main_icon_pressed_color_open_theme",
        "main_icon_disabled_color_open_theme",
        "shift_icon_normal_color_open_theme",
        "toolbar_background_color_open_theme",
        "toolbar_normal_icon_color_open_theme",
        "toolbar_icon_bg_color_open_theme",
        "toolbar_expand_background_color_open_theme",
        "toolbar_edit_icon_color_open_theme",
        "prediction_background_color_open_theme",
        "prediction_normal_text_color_open_theme",
        "prediction_back_icon_color_open_theme",
        "preview_bubble_background_color_open_theme",
        "preview_bubble_text_color_open_theme",
        "alternative_bubble_focused_background_color_open_theme",
        "alternative_bubble_normal_text_color_open_theme",
        "alternative_bubble_normal_icon_color_open_theme",
        "alternative_bubble_disabled_text_color_open_theme",
        "alternative_bubble_disabled_icon_color_open_theme",
        "rp_expression_bar_bg_color_open_theme",
        "rp_expression_bar_content_button_bg_color_open_theme",
        "rp_category_normal_color_open_theme",
        "rp_category_divider_color_default_open_theme",
        "text_edit_main_panel_background_color_open_theme",
        "text_edit_selected_raised_button_background_color_open_theme",
        "onehanded_mode_background_color_open_theme",
        "onehanded_mode_icon_color_open_theme",
        "keyboard_intelligence_icon_color",
        "keyboard_intelligence_text_color",
    )

    fun peekOverlaySignature(context: Context): String? {
        return try {
            val freshAppInfo = context.packageManager.getApplicationInfo(HONEYBOARD_PKG, 0)
            val overlaySig = readOverlayPathsString(freshAppInfo)
            val res = obtainFreshHoneyResources(context, freshAppInfo, null)
            val openThemeInstalled = readBool(res, "open_theme_installed", false)
            val overlayTag = readString(res, "theme_designer_overlay_package_name", "")
            val normalDrawablePath = readDrawableValueString(res, "normal_key_background_image_open_theme")
            val bgColor = readColor(res, "keyboard_background_color_open_theme")
            val keyColor = readColor(res, "normal_key_background_color_open_theme")
            val textColor = readColor(res, "main_text_color_open_theme")
            "$overlaySig|$openThemeInstalled|$overlayTag|$normalDrawablePath|$bgColor|$keyColor|$textColor"
        } catch (t: Throwable) {
            Log.w(TAG, "ThemeParkExtractor.peekOverlaySignature failed: ${t.javaClass.simpleName}: ${t.message}")
            null
        }
    }

    fun extractFromResources(context: Context): ThemeParkPalette? {
        return try {
            val pm = context.packageManager
            val freshAppInfo = pm.getApplicationInfo(HONEYBOARD_PKG, 0)
            val baseRes = obtainFreshHoneyResources(context, freshAppInfo, null)
            val baseConfig = baseRes.configuration

            val lightCfg = Configuration(baseConfig).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_NO
            }
            val darkCfg = Configuration(baseConfig).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
            }

            val lightRes = obtainFreshHoneyResources(context, freshAppInfo, lightCfg)
            val darkRes = obtainFreshHoneyResources(context, freshAppInfo, darkCfg)

            val openThemeInstalled = readBool(lightRes, "open_theme_installed", false) ||
                readBool(darkRes, "open_theme_installed", false)
            val overlayTag = readString(lightRes, "theme_designer_overlay_package_name", "")
            val useNormalColor = readBool(lightRes, "theme_designer_use_color_normal_key_bg", true)
            val useNumberColor = readBool(lightRes, "theme_designer_use_color_number_key_bg", true)
            val useFunctionColor = readBool(lightRes, "theme_designer_use_color_function_key_bg", true)
            val usePressedColor = readBool(lightRes, "theme_designer_use_color_pressed_key_bg", true)

            val lightColors = LinkedHashMap<String, Int>(MAPPED_COLOR_NAMES.size)
            val darkColors = LinkedHashMap<String, Int>(MAPPED_COLOR_NAMES.size)
            for (name in MAPPED_COLOR_NAMES) {
                readColor(lightRes, name)?.let { lightColors[name] = it }
                readColor(darkRes, name)?.let { darkColors[name] = it }
            }

            val normalLight = if (!useNormalColor) readDrawableBytes(lightRes, "normal_key_background_image_open_theme") else null
            val normalDark = if (!useNormalColor) readDrawableBytes(darkRes, "normal_key_background_image_open_theme") else null
            val numberLight = if (!useNumberColor) readDrawableBytes(lightRes, "number_key_background_image_open_theme") else null
            val numberDark = if (!useNumberColor) readDrawableBytes(darkRes, "number_key_background_image_open_theme") else null
            val functionLight = if (!useFunctionColor) readDrawableBytes(lightRes, "function_key_background_image_open_theme") else null
            val functionDark = if (!useFunctionColor) readDrawableBytes(darkRes, "function_key_background_image_open_theme") else null

            val fingerprint = computeFingerprint(
                openThemeInstalled,
                overlayTag,
                useNormalColor,
                useNumberColor,
                useFunctionColor,
                usePressedColor,
                lightColors,
                darkColors,
                normalLight,
                normalDark,
                numberLight,
                numberDark,
                functionLight,
                functionDark,
            )

            ThemeParkPalette(
                isOpenThemeInstalled = openThemeInstalled,
                overlayTag = overlayTag,
                fingerprint = fingerprint,
                useColorNormalKeyBg = useNormalColor,
                useColorNumberKeyBg = useNumberColor,
                useColorFunctionKeyBg = useFunctionColor,
                useColorPressedKeyBg = usePressedColor,
                lightColors = lightColors,
                darkColors = darkColors,
                normalKeyLight = normalLight,
                normalKeyDark = normalDark,
                numberKeyLight = numberLight,
                numberKeyDark = numberDark,
                functionKeyLight = functionLight,
                functionKeyDark = functionDark,
            )
        } catch (t: Throwable) {
            Log.w(TAG, "ThemeParkExtractor.extractFromResources failed: ${t.javaClass.simpleName}: ${t.message}")
            null
        }
    }

    private fun obtainFreshHoneyResources(
        context: Context,
        freshAppInfo: ApplicationInfo,
        config: Configuration?,
    ): Resources {
        val pm = context.packageManager
        if (config != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                return pm.getResourcesForApplication(freshAppInfo, config)
            } catch (_: Throwable) {
            }
        }
        try {
            val honeyCtx = context.createPackageContext(HONEYBOARD_PKG, Context.CONTEXT_IGNORE_SECURITY)
            val cachedOverlays = readOverlayPathsString(honeyCtx.applicationInfo)
            val freshOverlays = readOverlayPathsString(freshAppInfo)
            if (cachedOverlays == freshOverlays) {
                return if (config != null) {
                    honeyCtx.createConfigurationContext(config).resources
                } else {
                    honeyCtx.resources
                }
            }
        } catch (_: Throwable) {
        }
        return if (config != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            pm.getResourcesForApplication(freshAppInfo, config)
        } else {
            pm.getResourcesForApplication(freshAppInfo)
        }
    }

    private fun readOverlayPathsString(appInfo: ApplicationInfo): String {
        for (fieldName in arrayOf("overlayPaths", "resourceDirs")) {
            try {
                val field = ApplicationInfo::class.java.getField(fieldName)
                val paths = field.get(appInfo) as? Array<*>
                if (paths != null) {
                    return paths.joinToString(",")
                }
            } catch (_: Throwable) {
            }
        }
        return ""
    }

    private fun readDrawableValueString(res: Resources, name: String): String {
        val id = resId(res, "drawable", name)
        if (id == 0) return ""
        return try {
            val tv = TypedValue()
            res.getValue(id, tv, true)
            tv.string?.toString() ?: ""
        } catch (_: Throwable) {
            ""
        }
    }

    private fun resId(res: Resources, type: String, name: String): Int {
        return res.getIdentifier(name, type, HONEYBOARD_PKG)
    }

    private fun readBool(res: Resources, name: String, defaultValue: Boolean): Boolean {
        val id = resId(res, "bool", name)
        if (id == 0) return defaultValue
        return try {
            res.getBoolean(id)
        } catch (_: Throwable) {
            defaultValue
        }
    }

    private fun readString(res: Resources, name: String, defaultValue: String): String {
        val id = resId(res, "string", name)
        if (id == 0) return defaultValue
        return try {
            res.getString(id)
        } catch (_: Throwable) {
            defaultValue
        }
    }

    private fun readColor(res: Resources, name: String): Int? {
        val id = resId(res, "color", name)
        if (id == 0) return null
        return try {
            res.getColor(id, null)
        } catch (_: Throwable) {
            null
        }
    }

    private fun readDrawableBytes(res: Resources, name: String): ByteArray? {
        val id = resId(res, "drawable", name)
        if (id == 0) return null
        val tv = TypedValue()
        try {
            res.getValue(id, tv, true)
            val pathStr = tv.string?.toString()
            if (pathStr != null) {
                if (pathStr.endsWith(".xml", ignoreCase = true)) {
                    return null
                }
                if (pathStr.startsWith("frro:/")) {
                    readFrroSlice(pathStr)?.let { return it }
                }
                if (tv.assetCookie != 0) {
                    try {
                        res.assets.openNonAssetFd(tv.assetCookie, pathStr).createInputStream().use {
                            val bytes = it.readBytes()
                            if (isPng(bytes)) return bytes
                        }
                    } catch (_: Throwable) {
                    }
                    try {
                        val openNonAsset = res.assets.javaClass.getMethod(
                            "openNonAsset",
                            Int::class.javaPrimitiveType,
                            String::class.java,
                        )
                        val stream = openNonAsset.invoke(res.assets, tv.assetCookie, pathStr) as? java.io.InputStream
                        stream?.use {
                            val bytes = it.readBytes()
                            if (isPng(bytes)) return bytes
                        }
                    } catch (_: Throwable) {
                    }
                }
            }
            res.openRawResource(id).use {
                val bytes = it.readBytes()
                if (isPng(bytes)) return bytes
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed reading drawable $name ($tv): ${t.message}")
        }
        return null
    }

    private fun readFrroSlice(frroUriStr: String): ByteArray? {
        return try {
            val uri = Uri.parse(frroUriStr)
            val offset = uri.getQueryParameter("offset")?.toLongOrNull() ?: return null
            val size = uri.getQueryParameter("size")?.toLongOrNull() ?: return null
            if (offset < 0 || size <= 0) return null

            val frroFile = File("/" + (uri.host ?: "") + (uri.path ?: ""))
            val canonical = frroFile.canonicalPath
            if (!canonical.startsWith("/data/resource-cache/") || !canonical.endsWith(".frro") || !frroFile.canRead()) {
                Log.w(TAG, "FRRO file unreadable or invalid path: $canonical (canRead=${frroFile.canRead()})")
                return null
            }

            ParcelFileDescriptor.open(frroFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                AssetFileDescriptor(pfd, offset, size).use { afd ->
                    afd.createInputStream().use { inp ->
                        val bytes = inp.readBytes()
                        if (isPng(bytes)) bytes else null
                    }
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed reading FRRO slice $frroUriStr: ${t.message}")
            null
        }
    }

    private fun isPng(bytes: ByteArray): Boolean {
        return bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte()
    }

    private fun computeFingerprint(
        openThemeInstalled: Boolean,
        overlayTag: String,
        useNormal: Boolean,
        useNumber: Boolean,
        useFunction: Boolean,
        usePressed: Boolean,
        lightColors: Map<String, Int>,
        darkColors: Map<String, Int>,
        vararg blobs: ByteArray?,
    ): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(if (openThemeInstalled) 1 else 0)
        md.update(overlayTag.toByteArray())
        md.update(byteArrayOf(if (useNormal) 1 else 0, if (useNumber) 1 else 0, if (useFunction) 1 else 0, if (usePressed) 1 else 0))
        fun feedMap(m: Map<String, Int>) {
            for ((k, v) in m.toSortedMap()) {
                md.update(k.toByteArray())
                md.update(byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte()))
            }
        }
        feedMap(lightColors)
        feedMap(darkColors)
        for (blob in blobs) {
            if (blob == null) {
                md.update(0)
            } else {
                md.update(1)
                md.update(blob)
            }
        }
        val digest = md.digest()
        val sb = StringBuilder(12)
        for (i in 0 until 6) {
            sb.append(String.format("%02x", digest[i]))
        }
        return sb.toString()
    }
}
