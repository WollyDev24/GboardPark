package com.wolly.gboardpark.theme

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object GboardZipThemeCompiler {
    const val LIGHT_FILE_NAME = "gboardpark_light.zip"
    const val DARK_FILE_NAME = "gboardpark_dark.zip"
    const val COMPILER_VERSION = "v2"

    data class CompiledThemes(
        val lightZip: File,
        val darkZip: File,
        val fingerprint: String,
    )

    fun compile(
        filesDir: File,
        palette: ThemeParkPalette,
        shapedKeycapsActive: Boolean,
    ): CompiledThemes {
        val lightFile = File(filesDir, LIGHT_FILE_NAME)
        val darkFile = File(filesDir, DARK_FILE_NAME)

        writeThemeZip(lightFile, isDark = false, palette = palette, shapedKeycapsActive = shapedKeycapsActive)
        writeThemeZip(darkFile, isDark = true, palette = palette, shapedKeycapsActive = shapedKeycapsActive)

        return CompiledThemes(lightZip = lightFile, darkZip = darkFile, fingerprint = palette.fingerprint)
    }

    private fun writeThemeZip(
        targetFile: File,
        isDark: Boolean,
        palette: ThemeParkPalette,
        shapedKeycapsActive: Boolean,
    ) {
        val tmpFile = File(targetFile.parentFile, "${targetFile.name}.tmp")
        val metadata = buildMetadataJson(isDark, palette.fingerprint, shapedKeycapsActive)
        val varsCss = buildVariablesCss(isDark, palette)
        val md2Css = buildMainCss(isDark, palette)
        val borderCss = buildBorderCss(isDark, palette, shapedKeycapsActive)

        val baos = ByteArrayOutputStream(8192)
        ZipOutputStream(baos).use { zos ->
            putEntry(zos, "metadata.json", metadata.toByteArray(Charsets.UTF_8))
            putEntry(zos, "style_sheet_variables.css", varsCss.toByteArray(Charsets.UTF_8))
            putEntry(zos, "style_sheet_md2.css", md2Css.toByteArray(Charsets.UTF_8))
            putEntry(zos, "style_sheet_md2_border.css", borderCss.toByteArray(Charsets.UTF_8))
        }

        FileOutputStream(tmpFile).use { it.write(baos.toByteArray()) }
        if (!tmpFile.renameTo(targetFile)) {
            targetFile.writeBytes(baos.toByteArray())
            tmpFile.delete()
        }
    }

    private fun putEntry(zos: ZipOutputStream, name: String, data: ByteArray) {
        zos.putNextEntry(ZipEntry(name))
        zos.write(data)
        zos.closeEntry()
    }

    private fun buildMetadataJson(isDark: Boolean, fingerprint: String, shapedKeycapsActive: Boolean): String {
        val mode = if (isDark) "dark" else "light"
        val title = if (isDark) "GboardPark Dark" else "GboardPark Light"
        val root = JSONObject().apply {
            put("format_version", 3)
            put("id", "gboardpark_${mode}_${fingerprint}_s${if (shapedKeycapsActive) 1 else 0}_$COMPILER_VERSION")
            put("name", title)
            put("is_light_theme", !isDark)
            put("prefer_key_border", true)
            put("lock_key_border", true)
            put("style_sheets", JSONArray().put("style_sheet_variables.css").put("style_sheet_md2.css"))
            put(
                "flavors",
                JSONArray().put(
                    JSONObject().apply {
                        put("type", "BORDER")
                        put("style_sheets", JSONArray().put("style_sheet_md2_border.css"))
                    },
                ),
            )
        }
        return root.toString()
    }

    /**
     * Gboard's TextStyleSheetParser converts 9-char "#RRGGBBAA" to Android "#AARRGGBB".
     * Always emit 8-digit CSS colors in RRGGBBAA order!
     */
    private fun cssColor(argb: Int): String {
        val a = (argb ushr 24) and 0xFF
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return if (a == 0xFF) {
            String.format("#%02X%02X%02X", r, g, b)
        } else {
            String.format("#%02X%02X%02X%02X", r, g, b, a)
        }
    }

    private fun defColor(name: String, argb: Int): String = "@def $name ${cssColor(argb)};\n"

    private fun buildVariablesCss(isDark: Boolean, p: ThemeParkPalette): String {
        val defBg = if (isDark) 0xFF1E1329.toInt() else 0xFFE0CEF2.toInt()
        val defKey = if (isDark) 0xFF422E56.toInt() else 0xFFF2E9FB.toInt()
        val defFunc = if (isDark) 0xFF5B3780.toInt() else 0xFFD1AEF3.toInt()
        val defPressed = if (isDark) 0xFF9E50EB.toInt() else 0xFFB271F3.toInt()
        val defText = if (isDark) 0xFFE5D3F7.toInt() else 0xFF4C2A6E.toInt()
        val defIcon = if (isDark) 0xFFEADCF8.toInt() else 0xFF422163.toInt()
        val defAccent = if (isDark) 0xFFC699E9.toInt() else 0xFF16C280.toInt()

        val bg = p.color(isDark, "keyboard_background_color_open_theme", defBg)
        val navbar = p.color(isDark, "navigation_bar_background_color_open_theme", bg)
        val headerBg = p.color(isDark, "toolbar_background_color_open_theme", bg)
        val expandBg = p.color(isDark, "toolbar_expand_background_color_open_theme", headerBg)
        val headerIcon = p.color(isDark, "toolbar_normal_icon_color_open_theme", defIcon)
        val headerItemBg = p.color(isDark, "toolbar_icon_bg_color_open_theme", defKey)
        val headerEditIcon = p.color(isDark, "toolbar_edit_icon_color_open_theme", headerIcon)

        val keyBg = p.color(isDark, "normal_key_background_color_open_theme", defKey)
        val numBg = p.color(isDark, "number_key_background_color_open_theme", keyBg)
        val funcBg = p.color(isDark, "function_key_background_color_open_theme", defFunc)
        val pressedBg = p.color(isDark, "key_pressed_background_color_open_theme", defPressed)

        val textMain = p.color(isDark, "main_text_color_open_theme", defText)
        val textDisabled = p.color(isDark, "main_text_disabled_color_open_theme", (textMain and 0x00FFFFFF) or 0x66000000)
        val textSecondary = p.color(isDark, "secondary_text_color_open_theme", (textMain and 0x00FFFFFF) or 0x80000000.toInt())
        val textHalf = p.color(isDark, "symbol_half_text_color_open_theme", (textMain and 0x00FFFFFF) or 0xB3000000.toInt())

        val iconNormal = p.color(isDark, "main_icon_normal_color_open_theme", defIcon)
        val iconPressed = p.color(isDark, "main_icon_pressed_color_open_theme", iconNormal)
        val iconDisabled = p.color(isDark, "main_icon_disabled_color_open_theme", (iconNormal and 0x00FFFFFF) or 0x80000000.toInt())
        val shiftIcon = p.color(isDark, "shift_icon_normal_color_open_theme", iconNormal)

        val predBg = p.color(isDark, "prediction_background_color_open_theme", bg)
        val predText = p.color(isDark, "prediction_normal_text_color_open_theme", headerIcon)
        val predMore = p.color(isDark, "prediction_back_icon_color_open_theme", headerIcon)

        val popupBg = p.color(isDark, "preview_bubble_background_color_open_theme", keyBg)
        val popupText = p.color(isDark, "preview_bubble_text_color_open_theme", textMain)
        val popupFocusBg = p.color(isDark, "alternative_bubble_focused_background_color_open_theme", defAccent)
        val popupAltText = p.color(isDark, "alternative_bubble_normal_text_color_open_theme", popupText)
        val popupAltIcon = p.color(isDark, "alternative_bubble_normal_icon_color_open_theme", iconNormal)

        val exprBg = p.color(isDark, "rp_expression_bar_bg_color_open_theme", bg)
        val exprBtn = p.color(isDark, "rp_expression_bar_content_button_bg_color_open_theme", funcBg)
        val exprCat = p.color(isDark, "rp_category_normal_color_open_theme", textMain)
        val divider = p.color(isDark, "rp_category_divider_color_default_open_theme", (textMain and 0x00FFFFFF) or 0x26000000)

        val cardBg = p.color(isDark, "text_edit_main_panel_background_color_open_theme", keyBg)
        val activeToggle = p.color(isDark, "text_edit_selected_raised_button_background_color_open_theme", defAccent)

        return buildString(2048) {
            append(defColor("web_color_bg", bg))
            append(defColor("web_color_label", textMain))
            append(defColor("web_color_accent", funcBg))
            append(defColor("web_color_accent_pressed", pressedBg))
            append(defColor("web_color_tertiary_key_bg", funcBg))
            append(defColor("web_color_tertiary_key_bg_pressed", pressedBg))
            append(defColor("web_color_key_bg", keyBg))
            append(defColor("web_color_key_bg_pressed", pressedBg))
            append(defColor("web_color_secondary_key_bg", funcBg))
            append(defColor("web_color_secondary_key_bg_pressed", pressedBg))

            append(defColor("tp_bg", bg))
            append(defColor("tp_navbar", navbar))
            append(defColor("tp_header_bg", headerBg))
            append(defColor("tp_expand_bg", expandBg))
            append(defColor("tp_header_icon", headerIcon))
            append(defColor("tp_header_item_bg", headerItemBg))
            append(defColor("tp_header_edit_icon", headerEditIcon))
            append(defColor("tp_key_bg", keyBg))
            append(defColor("tp_num_bg", numBg))
            append(defColor("tp_func_bg", funcBg))
            append(defColor("tp_pressed_bg", pressedBg))
            append(defColor("tp_text_main", textMain))
            append(defColor("tp_text_disabled", textDisabled))
            append(defColor("tp_text_secondary", textSecondary))
            append(defColor("tp_text_half", textHalf))
            append(defColor("tp_icon_normal", iconNormal))
            append(defColor("tp_icon_pressed", iconPressed))
            append(defColor("tp_icon_disabled", iconDisabled))
            append(defColor("tp_shift_icon", shiftIcon))
            append(defColor("tp_pred_bg", predBg))
            append(defColor("tp_pred_text", predText))
            append(defColor("tp_pred_more", predMore))
            append(defColor("tp_popup_bg", popupBg))
            append(defColor("tp_popup_text", popupText))
            append(defColor("tp_popup_focus_bg", popupFocusBg))
            append(defColor("tp_popup_alt_text", popupAltText))
            append(defColor("tp_popup_alt_icon", popupAltIcon))
            append(defColor("tp_expr_bg", exprBg))
            append(defColor("tp_expr_btn", exprBtn))
            append(defColor("tp_expr_cat", exprCat))
            append(defColor("tp_divider", divider))
            append(defColor("tp_card_bg", cardBg))
            append(defColor("tp_active_toggle", activeToggle))
        }
    }

    private fun buildMainCss(isDark: Boolean, p: ThemeParkPalette): String {
        val floatingBorder = p.color(
            isDark,
            "floating_keyboard_border_open_theme",
            p.color(isDark, "keyboard_background_color_open_theme", if (isDark) 0xFF1E1329.toInt() else 0xFFE0CEF2.toInt()),
        )
        val oneHandBg = p.color(isDark, "onehanded_mode_background_color_open_theme", floatingBorder)
        val oneHandIcon = p.color(isDark, "onehanded_mode_icon_color_open_theme", if (isDark) 0xFFE5D3F7.toInt() else 0xFF4C2A6E.toInt())

        return """
            @def default_keyboard_background_primary_color @tp_bg;
            @def default_keyboard_background_secondary_color @tp_bg;
            @def default_keyboard_background_header_color @tp_header_bg;
            @def color_header @tp_header_bg;
            @def color_base @tp_bg;
            @def navbar_background @tp_navbar;
            @def default_bordered_key_color @tp_key_bg;
            @def default_bordered_key_color_pressed @tp_pressed_bg;
            @def default_bordered_key_dark_color @tp_func_bg;
            @def default_bordered_key_dark_color_pressed @tp_pressed_bg;
            @def default_bordered_key_dark_color_contrast @tp_icon_normal;
            @def default_borderless_key_dark_color_contrast @tp_icon_normal;
            @def default_action_key_background_color @tp_func_bg;
            @def default_action_key_background_color_pressed @tp_pressed_bg;
            @def default_action_key_background_color_contrast @tp_icon_normal;
            @def default_action_key_background_color_pressed_contrast @tp_icon_pressed;
            @def default_pill_shaped_key_color @tp_func_bg;
            @def default_pill_shaped_key_color_pressed @tp_pressed_bg;
            @def default_pill_shaped_key_label_color @tp_icon_normal;
            @def default_pill_shaped_key_label_color_pressed @tp_icon_pressed;
            @def default_borderless_space_bar_color @tp_key_bg;
            @def default_borderless_space_bar_color_pressed @tp_pressed_bg;
            @def default_label_color @tp_text_main;
            @def default_label_color2 @tp_text_main;
            @def default_label_color_variant @tp_text_main;
            @def color_label @tp_text_main;
            @def color_icon @tp_icon_normal;
            @def color_icon_action @tp_icon_normal;
            @def color_action_default @tp_icon_normal;
            @def color_label_secondary @tp_text_secondary;
            @def color_label_dynamic @tp_text_secondary;
            @def color_label_function_key @tp_icon_normal;
            @def color_label_space_key @tp_text_main;
            @def color_label_header_active @tp_header_icon;
            @def color_label_header_inactive @tp_header_icon;
            @def color_state_label_candidate @tp_pred_text;
            @def color_state_label_candidate_selected @tp_pred_text;
            @def color_icon_more_candidates_background @tp_pred_more;
            @def color_set_access_point_icon @tp_header_icon;
            @def color_set_access_point_icon_activated @tp_icon_normal;
            @def access_point_item_background @tp_key_bg;
            @def access_point_item_activated_background @tp_func_bg;
            @def access_point_entry_menu_background @tp_key_bg;
            @def access_point_entry_menu_activated_background @tp_func_bg;
            @def access_point_confirm_customize_entry_background @tp_key_bg;
            @def default_chip_background_color @tp_key_bg;
            @def color_state_access_point_item_background @tp_key_bg;
            @def color_access_points_menu_background @tp_expand_bg;
            @def color_access_point_panel_item_background @tp_key_bg;
            @def color_access_points_panel_background @tp_expand_bg;
            @def access_points_panel_edit_button_color @tp_header_edit_icon;
            @def access_points_panel_page_indicator_color @tp_header_edit_icon;
            @def default_popup_background_color @tp_popup_bg;
            @def color_popup_background @tp_popup_bg;
            @def default_popup_label_color @tp_popup_text;
            @def color_popup_label @tp_popup_text;
            @def default_popup_item_color_pressed @tp_popup_focus_bg;
            @def color_state_popup_item_pressed @tp_popup_focus_bg;
            @def default_generic_accent_color @tp_popup_focus_bg;
            @def default_generic_accent_color_strong @tp_active_toggle;
            @def default_bordered_function_key_color_active @tp_active_toggle;
            @def default_bordered_function_key_color_active_contrast @tp_shift_icon;
            @def color_expression_footer_background @tp_expr_bg;
            @def color_expression_search_entry_background_cn @tp_expr_btn;
            @def color_expression_category_selector_background_cn @tp_expr_btn;
            @def color_expression_category_inactive @tp_expr_cat;
            @def color_expression_content_accented @tp_expr_cat;
            @def color_keyboard_separator @tp_divider;
            @def color_candidate_separator @tp_divider;
            @def color_candidate_panel_separator @tp_divider;
            @def color_clipboard_item_background @tp_card_bg;
            @def widget_chip_background_color @tp_card_bg;
            @def color_state_key @tp_key_bg;
            @def color_state_key_pressed @tp_pressed_bg;
            @def color_state_key_dark @tp_func_bg;
            @def color_state_key_dark_pressed @tp_pressed_bg;
            @def color_state_space_bar @tp_key_bg;
            @def color_state_space_bar_pressed @tp_pressed_bg;
            @def color_state_action @tp_func_bg;
            @def color_state_action_pressed @tp_pressed_bg;

            .keyboard-body-area,
            .keyboard-base-area {
                background_color: @tp_bg;
            }

            .keyboard-base-area.keyboard-outline {
                background_color: ${cssColor(floatingBorder)};
            }

            .keyboard-header-area {
                background_color: @tp_header_bg;
            }

            .candidates-area,
            .candidates-area.expanded {
                background_color: @tp_pred_bg;
            }

            .navbar.for-expression-footer {
                background_color: @tp_expr_bg;
            }

            .label {
                color: @tp_text_main;
                alpha: 1;
            }

            .label.secondary,
            .label.dynamic {
                color: @tp_text_secondary;
                hint_color: @tp_text_secondary;
            }

            .label.for-space-key,
            .label.for-space-key:pressed {
                color: @tp_text_main;
                alpha: 0.9;
            }

            .label.for-candidate-key {
                color: @tp_pred_text;
            }

            .icon {
                color: @tp_icon_normal;
                alpha: 1;
            }

            .icon:pressed {
                color: @tp_icon_pressed;
                alpha: 1;
            }

            .access-point-item-background,
            .access-point-menu-icon {
                background_color: @tp_key_bg;
            }

            .access-point-item-background:activated,
            .access-point-menu-icon:activated {
                background_color: @tp_func_bg;
            }

            .access-point-entry-menu-icon {
                background_color: @tp_key_bg;
            }

            .access-point-entry-menu-icon:activated {
                background_color: @tp_func_bg;
            }

            .access-points-bar-expand-label-item {
                background_color: @tp_key_bg;
            }

            .label.access-point-item,
            .label.access-point-item.v2 {
                color: @tp_text_main;
                alpha: 1;
            }

            .icon.for-access-point-icon:activated,
            .label.access-point-item.v2:activated {
                color: @tp_icon_normal;
                alpha: 1;
            }

            .icon.for-header-icon,
            .icon.for-access-point-icon,
            .icon.for-access-point-icon.non-linear-scale,
            .icon.for-access-point-icon.entry {
                color: @tp_header_icon;
                alpha: 1;
            }

            .background-icon.for-mic {
                background_color: @tp_func_bg;
                color: @tp_func_bg;
            }

            .icon.for-mic {
                color: @tp_icon_normal;
            }

            .icon.for-action-key,
            .icon.for-action-key:pressed,
            .icon.for-action-key.for-action-default-key,
            .icon.for-action-key.for-action-default-key:pressed {
                color: @tp_icon_normal;
                alpha: 1;
            }

            .keytop.for-capslock-key .icon {
                color: @tp_shift_icon;
            }

            .keytop.for-candidates-expansion-key {
                color: @tp_pred_more;
            }

            .popup {
                background_color: @tp_popup_bg;
            }

            .label.for-popup-item {
                color: @tp_popup_alt_text;
                alpha: 1;
            }

            .icon.for-popup-item {
                color: @tp_popup_alt_icon;
                alpha: 1;
            }

            .popup-item:pressed {
                background_color: @tp_popup_focus_bg;
            }

            .side-frame-button {
                background_color: ${cssColor(oneHandBg)};
                color: ${cssColor(oneHandIcon)};
            }
        """.trimIndent() + "\n"
    }

    private fun buildBorderCss(isDark: Boolean, p: ThemeParkPalette, shapedKeycapsActive: Boolean): String {
        val elev = if (shapedKeycapsActive) "0" else "1"
        val shadow = if (shapedKeycapsActive) "#00000000" else "#00000066"
        return """
            .keytop,
            .keytop.for-numpad-big-panel {
                background_color: @tp_key_bg;
                elevation: $elev;
                shadow_color: $shadow;
            }

            .keytop:pressed {
                background_color: @tp_pressed_bg;
                elevation: $elev;
                shadow_color: $shadow;
            }

            .keytop.for-numpad {
                background_color: @tp_num_bg;
                elevation: $elev;
                shadow_color: $shadow;
            }

            .keytop.for-numpad:pressed {
                background_color: @tp_pressed_bg;
                elevation: $elev;
                shadow_color: $shadow;
            }

            .keytop.dark,
            .keytop.for-modifier-key,
            .keytop.for-capslock-key {
                background_color: @tp_func_bg;
                elevation: $elev;
                shadow_color: $shadow;
            }

            .keytop.dark:pressed,
            .keytop.for-modifier-key:pressed,
            .keytop.for-capslock-key:pressed {
                background_color: @tp_pressed_bg;
                elevation: $elev;
                shadow_color: $shadow;
            }

            .keytop.for-action-key,
            .keytop.for-action-key.for-action-default-key,
            .keytop.pill-shaped>.keytop.for-action-key,
            .keytop.pill-shaped>.keytop.for-action-key.for-action-default-key {
                background_color: @tp_func_bg;
                elevation: $elev;
                shadow_color: $shadow;
            }

            .keytop.for-action-key:pressed,
            .keytop.for-action-key.for-action-default-key:pressed,
            .keytop.pill-shaped>.keytop.for-action-key:pressed,
            .keytop.pill-shaped>.keytop.for-action-key.for-action-default-key:pressed {
                background_color: @tp_pressed_bg;
                elevation: $elev;
                shadow_color: $shadow;
            }

            .keytop.for-space-bar {
                background_color: @tp_key_bg;
                elevation: $elev;
                shadow_color: $shadow;
            }

            .keytop.for-space-bar:pressed {
                background_color: @tp_pressed_bg;
                elevation: $elev;
                shadow_color: $shadow;
            }

            .keytop.transparent {
                background_color: #00000000;
                elevation: 0;
                shadow_color: #00000000;
            }

            .keytop.transparent:pressed {
                background_color: @tp_pressed_bg;
                alpha: 0.4;
                elevation: 0;
                shadow_color: #00000000;
            }

            .keytop.for-candidate-key,
            .keytop.for-dashboard-key,
            .keytop.for-category-key {
                elevation: 0;
                shadow_color: #00000000;
            }
        """.trimIndent() + "\n"
    }
}
