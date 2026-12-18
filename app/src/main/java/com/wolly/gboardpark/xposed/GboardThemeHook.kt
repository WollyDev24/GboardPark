package com.wolly.gboardpark.xposed

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PatternMatcher
import android.os.SystemClock
import android.util.Log
import android.view.inputmethod.EditorInfo
import com.wolly.gboardpark.theme.GboardZipThemeCompiler
import com.wolly.gboardpark.theme.ThemeParkExtractor
import io.github.libxposed.api.XposedInterface
import java.lang.ref.WeakReference
import java.lang.reflect.Method

object GboardThemeHook {
    private const val TAG = "GboardPark"
    const val ACTION_RELOAD_THEME = "com.wolly.gboardpark.ACTION_RELOAD_THEME"
    const val EXTRA_FORCE_RELOAD = "force_reload"

    private const val PEEK_THROTTLE_MS = 250L
    private const val OVERLAY_DEBOUNCE_MS = 300L
    private const val OVERLAY_RETRY_MS = 800L

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var activeImsRef: WeakReference<InputMethodService> = WeakReference(null)

    @Volatile
    private var lastPeekCheckMs: Long = 0L

    @Volatile
    private var isReloading: Boolean = false

    @Volatile
    private var installedMethods: ResolvedMethods? = null

    fun currentIms(): InputMethodService? = activeImsRef.get()

    @Volatile
    private var cachedOnStartInputViewMethod: Method? = null

    private var pendingOverlayRunnable: Runnable? = null
    private var pendingRetryRunnable: Runnable? = null

    fun reloadNow(context: Context, reason: String = "native-settings", force: Boolean = false) {
        val methods = installedMethods ?: return
        triggerHotReload(
            context = context.applicationContext ?: context,
            methods = methods,
            onStartInputViewMethod = cachedOnStartInputViewMethod,
            reason = reason,
            allowRetry = false,
            forceReload = force,
        )
    }

    fun install(xposed: XposedInterface, app: Application, methods: ResolvedMethods) {
        installedMethods = methods
        // 1. Hook ThemeSpec resolver (rrp.a(Context, boolean) -> rrp)
        xposed.hook(methods.resolveThemeMethod).intercept { chain ->
            val context = chain.getArg(0) as Context
            val systemIsDark = chain.getArg(1) as Boolean
            val effectiveDark = ThemeRepository.resolveEffectiveDarkMode(systemIsDark)
            ThemeRepository.currentDarkMode = effectiveDark

            if (ThemeRepository.isThemingEnabled()) {
                try {
                    ThemeRepository.ensureReady(context)
                    val palette = ThemeRepository.currentPalette
                    if (palette != null && palette.isOpenThemeInstalled) {
                        val fileName = if (effectiveDark) {
                            GboardZipThemeCompiler.DARK_FILE_NAME
                        } else {
                            GboardZipThemeCompiler.LIGHT_FILE_NAME
                        }
                        val zipFile = java.io.File(context.filesDir, fileName)
                        if (zipFile.isFile) {
                            val themeName = "files:$fileName"
                            return@intercept methods.themeSpecStringCtor.newInstance(themeName)
                        }
                    }
                } catch (t: Throwable) {
                    Log.e(TAG, "Failed overriding ThemeSpec", t)
                }
            }
            chain.proceed()
        }

        val onStartInputViewMethod: Method? = try {
            methods.imsSuperClass.getDeclaredMethod(
                "onStartInputView",
                EditorInfo::class.java,
                Boolean::class.javaPrimitiveType,
            ).apply { isAccessible = true }
        } catch (t: Throwable) {
            Log.w(TAG, "Could not resolve onStartInputView on ${methods.imsSuperClass.name}: ${t.message}")
            null
        }
        cachedOnStartInputViewMethod = onStartInputViewMethod

        // 2. Register push receivers on Application context for Theme Park & GboardPark broadcasts
        registerReloadReceivers(app.applicationContext, methods, onStartInputViewMethod)

        // 3. Track active InputMethodService instance and check before keyboard renders
        try {
            val imsCls = InputMethodService::class.java
            val onCreateMethod = imsCls.getDeclaredMethod("onCreate")
            xposed.hook(onCreateMethod).intercept { chain ->
                val result = chain.proceed()
                val self = chain.thisObject
                if (methods.imsBaseClass.isInstance(self) && self is InputMethodService) {
                    activeImsRef = WeakReference(self)
                    ThemeRepository.ensureReady(self)
                }
                result
            }

            val onStartInputMethod = methods.imsSuperClass.getDeclaredMethod(
                "onStartInput",
                EditorInfo::class.java,
                Boolean::class.javaPrimitiveType,
            )
            xposed.hook(onStartInputMethod).intercept { chain ->
                val self = chain.thisObject
                if (self is InputMethodService && methods.imsBaseClass.isInstance(self) && !isReloading) {
                    activeImsRef = WeakReference(self)
                    val now = SystemClock.uptimeMillis()
                    if (now - lastPeekCheckMs >= PEEK_THROTTLE_MS) {
                        lastPeekCheckMs = now
                        checkAndReloadBeforeStartInput(self, methods)
                    }
                }
                chain.proceed()
            }

            val onConfigChangedMethod = methods.imsBaseClass.getDeclaredMethod(
                "onConfigurationChanged",
                Configuration::class.java,
            )
            xposed.hook(onConfigChangedMethod).intercept { chain ->
                val result = chain.proceed()
                val self = chain.thisObject
                if (self is InputMethodService && !isReloading) {
                    activeImsRef = WeakReference(self)
                    lastPeekCheckMs = SystemClock.uptimeMillis()
                    if (ThemeRepository.hasPendingChange(self) && ThemeRepository.refresh(self)) {
                        applyHotReload(methods, onStartInputViewMethod, "onConfigurationChanged")
                    }
                }
                result
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed hooking InputMethodService lifecycle for hot reload", t)
        }

        Log.i(TAG, "Installed GboardThemeHook (push broadcasts + pre-frame hot reload)")
    }

    private fun registerReloadReceivers(
        appContext: Context,
        methods: ResolvedMethods,
        onStartInputViewMethod: Method?,
    ) {
        try {
            val overlayFilter = IntentFilter().apply {
                addAction("android.intent.action.OVERLAY_CHANGED")
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addDataScheme("package")
                addDataSchemeSpecificPart(ThemeParkExtractor.HONEYBOARD_PKG, PatternMatcher.PATTERN_LITERAL)
            }
            val overlayReceiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent?) {
                    val action = intent?.action ?: return
                    Log.i(TAG, "Received $action for ${ThemeParkExtractor.HONEYBOARD_PKG}; scheduling live reload")
                    scheduleOverlayReload(appContext, methods, onStartInputViewMethod)
                }
            }

            val companionFilter = IntentFilter(ACTION_RELOAD_THEME)
            val companionReceiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent?) {
                    val force = intent?.getBooleanExtra(EXTRA_FORCE_RELOAD, false) == true
                    Log.i(TAG, "Received $ACTION_RELOAD_THEME (force=$force)")
                    triggerHotReload(
                        context = appContext,
                        methods = methods,
                        onStartInputViewMethod = onStartInputViewMethod,
                        reason = "companion-broadcast",
                        allowRetry = false,
                        forceReload = force,
                    )
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(overlayReceiver, overlayFilter, Context.RECEIVER_EXPORTED)
                appContext.registerReceiver(companionReceiver, companionFilter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                appContext.registerReceiver(overlayReceiver, overlayFilter)
                @Suppress("UnspecifiedRegisterReceiverFlag")
                appContext.registerReceiver(companionReceiver, companionFilter)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed registering hot-reload BroadcastReceivers", t)
        }
    }

    private fun scheduleOverlayReload(
        context: Context,
        methods: ResolvedMethods,
        onStartInputViewMethod: Method?,
    ) {
        pendingOverlayRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingRetryRunnable?.let { mainHandler.removeCallbacks(it) }

        val runnable = Runnable {
            triggerHotReload(
                context = context,
                methods = methods,
                onStartInputViewMethod = onStartInputViewMethod,
                reason = "overlay-broadcast",
                allowRetry = true,
                forceReload = false,
            )
        }
        pendingOverlayRunnable = runnable
        mainHandler.postDelayed(runnable, OVERLAY_DEBOUNCE_MS)
    }

    private fun triggerHotReload(
        context: Context,
        methods: ResolvedMethods,
        onStartInputViewMethod: Method?,
        reason: String,
        allowRetry: Boolean,
        forceReload: Boolean,
    ) {
        try {
            val changed = ThemeRepository.refresh(context, forceReextract = forceReload)
            if (changed || forceReload) {
                applyHotReload(methods, onStartInputViewMethod, reason)
            } else if (allowRetry) {
                pendingRetryRunnable?.let { mainHandler.removeCallbacks(it) }
                val retry = Runnable {
                    try {
                        if (ThemeRepository.refresh(context)) {
                            applyHotReload(methods, onStartInputViewMethod, "$reason-retry")
                        }
                    } catch (t: Throwable) {
                        Log.e(TAG, "Hot-reload retry failed", t)
                    }
                }
                pendingRetryRunnable = retry
                mainHandler.postDelayed(retry, OVERLAY_RETRY_MS)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "triggerHotReload($reason) failed", t)
        }
    }

    private fun checkAndReloadBeforeStartInput(ims: InputMethodService, methods: ResolvedMethods) {
        try {
            if (!ThemeRepository.hasPendingChange(ims)) return
            if (!ThemeRepository.refresh(ims)) return

            isReloading = true
            try {
                methods.clearBitmapCacheMethod.invoke(null)
                methods.resetInputViewMethod.invoke(ims)
                Log.i(TAG, "Hot-reloaded Gboard theme live before onStartInput (pid=${android.os.Process.myPid()})")
            } finally {
                isReloading = false
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Pre-onStartInput hot-reload failed", t)
        }
    }

    private fun applyHotReload(
        methods: ResolvedMethods,
        onStartInputViewMethod: Method?,
        reason: String,
    ) {
        val task = Runnable {
            val active = activeImsRef.get() ?: return@Runnable
            if (isReloading) return@Runnable
            isReloading = true
            try {
                val wasShown = try {
                    active.isInputViewShown
                } catch (_: Throwable) {
                    false
                }
                methods.clearBitmapCacheMethod.invoke(null)
                try {
                    methods.resetInputViewMethod.invoke(active)
                    if (wasShown) {
                        val ei = active.currentInputEditorInfo
                        if (ei != null && onStartInputViewMethod != null) {
                            onStartInputViewMethod.invoke(active, ei, false)
                        }
                    }
                } catch (resetErr: Throwable) {
                    Log.w(TAG, "resetInputView failed ($reason), falling back to requestResetInputView: ${resetErr.message}")
                    methods.requestResetInputViewMethod.invoke(null)
                    methods.reloadThemeMethod.invoke(active)
                    if (wasShown) {
                        active.requestHideSelf(0)
                    }
                }
                Log.i(
                    TAG,
                    "Hot-reloaded Gboard theme live (reason=$reason, shown=$wasShown, pid=${android.os.Process.myPid()})",
                )
            } catch (t: Throwable) {
                Log.e(TAG, "applyHotReload($reason) failed", t)
            } finally {
                isReloading = false
            }
        }

        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run()
        } else {
            mainHandler.post(task)
        }
    }
}
