package com.wolly.gboardpark.xposed

import android.app.Application
import android.app.Instrumentation
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface

class GboardParkModule : XposedModule() {
    companion object {
        private const val TAG = "GboardPark"
        private val GBOARD_PACKAGES = setOf(
            "dev.jason.com.google.android.inputmethod.latin",
            "com.google.android.inputmethod.latin",
        )
    }

    override fun onSystemServerStarting(param: XposedModuleInterface.SystemServerStartingParam) {
        SystemServerVisibilityHook.install(this, param.classLoader)
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        if (!param.isFirstPackage) return
        if (param.packageName !in GBOARD_PACKAGES) return

        ThemeRepository.xposed = this
        val classLoader = param.classLoader
        val sourceApkPath = param.applicationInfo.sourceDir
        val modNativeLibDir = try {
            moduleApplicationInfo.nativeLibraryDir
        } catch (_: Throwable) {
            null
        }

        val callAppOnCreate = Instrumentation::class.java.getDeclaredMethod(
            "callApplicationOnCreate",
            Application::class.java,
        )

        var hookedOnce = false
        lateinit var handle: XposedInterface.HookHandle
        handle = hook(callAppOnCreate).intercept { chain ->
            val result = chain.proceed()
            if (!hookedOnce) {
                hookedOnce = true
                handle.unhook()
                val app = chain.getArg(0) as? Application
                if (app != null) {
                    try {
                        val resolved = DexKitResolver.resolve(app, classLoader, sourceApkPath, modNativeLibDir)
                        if (resolved != null) {
                            ThemeRepository.initContext(app)
                            ThemeRepository.ensureReady(app)
                            GboardThemeHook.install(this@GboardParkModule, app, resolved)
                            KeycapNinePatchHook.install(this@GboardParkModule, classLoader, resolved)
                            SamsungHapticsHook.install(this@GboardParkModule, resolved)
                            GboardSettingsHook.install(this@GboardParkModule, resolved.settings)
                            log(Log.INFO, TAG, "GboardPark hooks active for ${param.packageName}")
                        } else {
                            log(Log.ERROR, TAG, "DexKitResolver returned null for ${param.packageName}")
                        }
                    } catch (t: Throwable) {
                        log(Log.ERROR, TAG, "Failed initializing GboardPark in ${param.packageName}", t)
                    }
                }
            }
            result
        }
    }
}
