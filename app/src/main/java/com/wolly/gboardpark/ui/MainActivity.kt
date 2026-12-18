package com.wolly.gboardpark.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.NinePatchDrawable
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.util.Log
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.wolly.gboardpark.theme.NinePatchDecoder
import com.wolly.gboardpark.theme.ThemeParkExtractor
import com.wolly.gboardpark.theme.ThemeParkPalette
import com.wolly.gboardpark.xposed.GboardSettingsHook
import com.wolly.gboardpark.xposed.GboardThemeHook
import com.wolly.gboardpark.xposed.ThemeRepository
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper

class MainActivity : Activity(), XposedServiceHelper.OnServiceListener {
    companion object {
        private const val TAG = "GboardPark"
        private const val REMOTE_PREFS = "gboardpark_prefs"
        private const val SNAPSHOT_FILE = "themepark_snapshot.bin"
        private val GBOARD_PACKAGES = arrayOf(
            "dev.jason.com.google.android.inputmethod.latin",
            "com.google.android.inputmethod.latin",
        )
    }

    @Volatile
    private var xposedService: XposedService? = null
    private var palette: ThemeParkPalette? = null
    private var suppressPrefCallbacks: Boolean = false

    private lateinit var statusText: TextView
    private lateinit var themeSummaryText: TextView
    private lateinit var lightSwatchesRow: LinearLayout
    private lateinit var darkSwatchesRow: LinearLayout
    private lateinit var keycapsRow: LinearLayout
    private lateinit var switchEnabled: Switch
    private lateinit var switchShaped: Switch
    private lateinit var switchAutoTheme: Switch
    private lateinit var switchManualDark: Switch
    private lateinit var switchHaptics: Switch
    private lateinit var switchPerKeyHaptics: Switch
    private lateinit var syncButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (intent?.getBooleanExtra(GboardSettingsHook.EXTRA_FROM_GBOARD_SETTINGS, false) == true) {
            actionBar?.apply {
                setDisplayHomeAsUpEnabled(true)
                title = "GboardPark"
            }
        }

        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()

        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(16), px(24), px(16), px(24))
        }
        scroll.addView(root)

        val title = TextView(this).apply {
            text = "GboardPark"
            textSize = 24f
            setPadding(0, 0, 0, px(4))
        }
        root.addView(title)

        statusText = TextView(this).apply {
            text = "Connecting to Xposed/Vector service..."
            textSize = 14f
            setPadding(0, 0, 0, px(16))
        }
        root.addView(statusText)

        // Controls
        switchEnabled = Switch(this).apply {
            text = "Enable Theme Park Styling"
            isChecked = true
            setPadding(0, px(8), 0, px(8))
        }
        switchShaped = Switch(this).apply {
            text = "Enable Shaped .9.png Keycaps"
            isChecked = true
            setPadding(0, px(8), 0, px(8))
        }
        switchAutoTheme = Switch(this).apply {
            text = "Automatic Color Theme (Follow System)"
            isChecked = true
            setPadding(0, px(8), 0, px(8))
        }
        switchManualDark = Switch(this).apply {
            text = "Dark Mode (Manual)"
            isChecked = true
            isEnabled = false
            setPadding(0, px(8), 0, px(8))
        }
        switchHaptics = Switch(this).apply {
            text = "Enable Samsung One UI Haptics"
            isChecked = true
            setPadding(0, px(8), 0, px(8))
        }
        switchPerKeyHaptics = Switch(this).apply {
            text = "Per-Key Haptic Differentiation"
            isChecked = true
            setPadding(0, px(8), 0, px(16))
        }
        root.addView(switchEnabled)
        root.addView(switchShaped)
        root.addView(switchAutoTheme)
        root.addView(switchManualDark)
        root.addView(switchHaptics)
        root.addView(switchPerKeyHaptics)

        val onPrefChange = { _: View, _: Boolean ->
            if (!suppressPrefCallbacks) {
                switchManualDark.isEnabled = switchEnabled.isChecked && !switchAutoTheme.isChecked
                switchPerKeyHaptics.isEnabled = switchHaptics.isChecked
                savePreferences()
            }
        }
        switchEnabled.setOnCheckedChangeListener { v, b -> onPrefChange(v, b) }
        switchShaped.setOnCheckedChangeListener { v, b -> onPrefChange(v, b) }
        switchAutoTheme.setOnCheckedChangeListener { v, b -> onPrefChange(v, b) }
        switchManualDark.setOnCheckedChangeListener { v, b -> onPrefChange(v, b) }
        switchHaptics.setOnCheckedChangeListener { v, b -> onPrefChange(v, b) }
        switchPerKeyHaptics.setOnCheckedChangeListener { v, b -> onPrefChange(v, b) }

        syncButton = Button(this).apply {
            text = "Sync & Reload Gboard Now"
            setOnClickListener {
                refreshPaletteUi()
                syncSnapshotToService(silent = false)
                notifyGboardReload(force = true)
            }
        }
        root.addView(syncButton)

        val testInput = EditText(this).apply {
            hint = "Tap here to test Gboard"
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                setMargins(0, px(12), 0, 0)
            }
        }
        root.addView(testInput)

        themeSummaryText = TextView(this).apply {
            textSize = 13f
            setPadding(0, px(16), 0, px(8))
        }
        root.addView(themeSummaryText)

        root.addView(TextView(this).apply { text = "Light Palette Swatches"; textSize = 13f; setPadding(0, px(8), 0, px(4)) })
        lightSwatchesRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(lightSwatchesRow)

        root.addView(TextView(this).apply { text = "Dark Palette Swatches"; textSize = 13f; setPadding(0, px(12), 0, px(4)) })
        darkSwatchesRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(darkSwatchesRow)

        root.addView(TextView(this).apply { text = "Extracted .9.png Keycaps"; textSize = 13f; setPadding(0, px(12), 0, px(4)) })
        keycapsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }
        root.addView(keycapsRow)

        setContentView(scroll)

        refreshPaletteUi()
        XposedServiceHelper.registerListener(this)
    }

    override fun onResume() {
        super.onResume()
        refreshPaletteUi()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            finish()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    override fun onServiceBind(service: XposedService) {
        xposedService = service
        runOnUiThread {
            statusText.text = "Connected: ${service.frameworkName} ${service.frameworkVersion} (API ${service.apiVersion})"
            loadPreferences()
            syncSnapshotToService(silent = true)
        }
    }

    override fun onServiceDied(service: XposedService) {
        xposedService = null
        runOnUiThread {
            statusText.text = "Xposed service disconnected. Ensure GboardPark is enabled in Vector Manager."
        }
    }

    private fun loadPreferences() {
        val svc = xposedService ?: return
        try {
            val prefs = svc.getRemotePreferences(REMOTE_PREFS)
            suppressPrefCallbacks = true
            try {
                switchEnabled.isChecked = prefs.getBoolean(ThemeRepository.PREF_ENABLED, true)
                switchShaped.isChecked = prefs.getBoolean(ThemeRepository.PREF_SHAPED_KEYCAPS, true)
                switchAutoTheme.isChecked = prefs.getBoolean(ThemeRepository.PREF_AUTO_THEME, true)
                switchManualDark.isChecked = prefs.getBoolean(ThemeRepository.PREF_MANUAL_DARK, true)
                switchManualDark.isEnabled = switchEnabled.isChecked && !switchAutoTheme.isChecked
                switchHaptics.isChecked = prefs.getBoolean(ThemeRepository.PREF_SAMSUNG_HAPTICS, true)
                switchPerKeyHaptics.isChecked = prefs.getBoolean(ThemeRepository.PREF_PER_KEY_HAPTICS, true)
                switchPerKeyHaptics.isEnabled = switchHaptics.isChecked
            } finally {
                suppressPrefCallbacks = false
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed loading remote preferences: ${t.message}")
        }
    }

    private fun savePreferences() {
        val svc = xposedService ?: return
        try {
            svc.getRemotePreferences(REMOTE_PREFS).edit()
                .putBoolean(ThemeRepository.PREF_ENABLED, switchEnabled.isChecked)
                .putBoolean(ThemeRepository.PREF_SHAPED_KEYCAPS, switchShaped.isChecked)
                .putBoolean(ThemeRepository.PREF_AUTO_THEME, switchAutoTheme.isChecked)
                .putBoolean(ThemeRepository.PREF_MANUAL_DARK, switchManualDark.isChecked)
                .putBoolean(ThemeRepository.PREF_SAMSUNG_HAPTICS, switchHaptics.isChecked)
                .putBoolean(ThemeRepository.PREF_PER_KEY_HAPTICS, switchPerKeyHaptics.isChecked)
                .putLong(ThemeRepository.PREF_UPDATED_AT, System.currentTimeMillis())
                .commit()
            notifyGboardReload(force = false)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed saving remote preferences: ${t.message}")
        }
    }

    private fun notifyGboardReload(force: Boolean) {
        for (pkg in GBOARD_PACKAGES) {
            try {
                val intent = Intent(GboardThemeHook.ACTION_RELOAD_THEME).apply {
                    setPackage(pkg)
                    putExtra(GboardThemeHook.EXTRA_FORCE_RELOAD, force)
                }
                sendBroadcast(intent)
            } catch (t: Throwable) {
                Log.w(TAG, "Failed broadcasting reload to $pkg: ${t.message}")
            }
        }
    }

    private fun refreshPaletteUi() {
        val p = ThemeParkExtractor.extractFromResources(this)
        palette = p
        if (p == null) {
            themeSummaryText.text = "Failed to query ${ThemeParkExtractor.HONEYBOARD_PKG} resources."
            return
        }

        themeSummaryText.text = buildString {
            appendLine("open_theme_installed: ${p.isOpenThemeInstalled}")
            appendLine("overlayTag: ${p.overlayTag}")
            appendLine("fingerprint: ${p.fingerprint}")
            appendLine("colors loaded: light=${p.lightColors.size}, dark=${p.darkColors.size}")
            append(
                "9-patch blobs: normalL=${p.normalKeyLight?.size ?: 0}B, funcL=${p.functionKeyLight?.size ?: 0}B, " +
                    "normalD=${p.normalKeyDark?.size ?: 0}B, funcD=${p.functionKeyDark?.size ?: 0}B",
            )
        }

        populateSwatches(lightSwatchesRow, p.lightColors)
        populateSwatches(darkSwatchesRow, p.darkColors)
        populateKeycapPreviews(p)
    }

    private fun populateSwatches(container: LinearLayout, colors: Map<String, Int>) {
        container.removeAllViews()
        val dp = resources.displayMetrics.density
        val size = (34 * dp).toInt()
        val margin = (6 * dp).toInt()
        val keys = listOf(
            "keyboard_background_color_open_theme",
            "normal_key_background_color_open_theme",
            "function_key_background_color_open_theme",
            "key_pressed_background_color_open_theme",
            "main_text_color_open_theme",
            "alternative_bubble_focused_background_color_open_theme",
        )
        for (k in keys) {
            val c = colors[k] ?: continue
            val swatch = View(this).apply {
                background = GradientDrawable().apply {
                    setColor(c)
                    cornerRadius = 6 * dp
                    setStroke((1 * dp).toInt(), Color.GRAY)
                }
                layoutParams = LinearLayout.LayoutParams(size, size).apply {
                    setMargins(0, 0, margin, 0)
                }
            }
            container.addView(swatch)
        }
    }

    private fun populateKeycapPreviews(p: ThemeParkPalette) {
        keycapsRow.removeAllViews()
        val dp = resources.displayMetrics.density
        val w = (64 * dp).toInt()
        val h = (56 * dp).toInt()
        val margin = (10 * dp).toInt()

        val blobs = listOf(
            p.normalKeyLight,
            p.functionKeyLight,
            p.normalKeyDark,
            p.functionKeyDark,
        )
        for (bytes in blobs) {
            val decoded = NinePatchDecoder.decode(bytes) ?: continue
            val npDrawable = NinePatchDrawable(resources, decoded.bitmap, decoded.npTcChunk, Rect(), null)
            val iv = ImageView(this).apply {
                background = npDrawable
                layoutParams = LinearLayout.LayoutParams(w, h).apply {
                    setMargins(0, margin, margin, 0)
                    gravity = Gravity.CENTER_VERTICAL
                }
            }
            keycapsRow.addView(iv)
        }
    }

    private fun syncSnapshotToService(silent: Boolean = false) {
        val svc = xposedService
        val p = palette
        if (svc == null || p == null) {
            if (!silent) {
                Toast.makeText(this, "Service or Theme Park palette unavailable", Toast.LENGTH_SHORT).show()
            }
            return
        }
        try {
            val bytes = p.toBytes()
            svc.openRemoteFile(SNAPSHOT_FILE).use { pfd ->
                ParcelFileDescriptor.AutoCloseOutputStream(pfd).use { out ->
                    out.write(bytes)
                }
            }
            Log.i(TAG, "Synced $SNAPSHOT_FILE (${bytes.size} bytes, fp=${p.fingerprint})")
            if (!silent) {
                Toast.makeText(this, "Synced Theme Park snapshot (${p.fingerprint})", Toast.LENGTH_SHORT).show()
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed writing $SNAPSHOT_FILE", t)
            if (!silent) {
                Toast.makeText(this, "Sync failed: ${t.message}", Toast.LENGTH_LONG).show()
            }
        }
    }
}
