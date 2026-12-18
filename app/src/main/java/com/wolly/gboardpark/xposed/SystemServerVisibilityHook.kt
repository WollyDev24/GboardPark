package com.wolly.gboardpark.xposed

import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Method

object SystemServerVisibilityHook {
    private const val TAG = "GboardParkSys"
    private const val HONEYBOARD_PKG = "com.samsung.android.honeyboard"
    private const val MODULE_PKG = "com.wolly.gboardpark"
    private val GBOARD_PKGS = setOf(
        "dev.jason.com.google.android.inputmethod.latin",
        "com.google.android.inputmethod.latin",
    )

    @Volatile
    private var getPkgNameMethod: Method? = null
    @Volatile
    private var getPackagesMethod: Method? = null

    fun install(xposed: XposedInterface, classLoader: ClassLoader) {
        try {
            val appsFilterBaseCls = classLoader.loadClass("com.android.server.pm.AppsFilterBase")
            val hookTarget = appsFilterBaseCls.declaredMethods.firstOrNull { m ->
                m.name == "shouldFilterApplication" &&
                    m.parameterCount == 5 &&
                    m.returnType == Boolean::class.javaPrimitiveType &&
                    m.parameterTypes[1] == Int::class.javaPrimitiveType &&
                    m.parameterTypes[4] == Int::class.javaPrimitiveType
            }

            if (hookTarget == null) {
                xposed.log(android.util.Log.WARN, TAG, "shouldFilterApplication(5 args) not found on AppsFilterBase")
                return
            }

            xposed.hook(hookTarget).intercept { chain ->
                val targetSetting = chain.getArg(3)
                if (targetSetting != null) {
                    val targetPkg = extractPackageName(targetSetting)
                    if (targetPkg == HONEYBOARD_PKG || targetPkg == MODULE_PKG) {
                        val callingSetting = chain.getArg(2)
                        if (callingSetting != null && isGboardCaller(callingSetting)) {
                            return@intercept false
                        }
                    }
                }
                chain.proceed()
            }
            xposed.log(android.util.Log.INFO, TAG, "Hooked AppsFilterBase.shouldFilterApplication successfully")
        } catch (t: Throwable) {
            xposed.log(android.util.Log.ERROR, TAG, "Failed to install SystemServerVisibilityHook", t)
        }
    }

    private fun extractPackageName(pkgState: Any): String? {
        return try {
            var m = getPkgNameMethod
            if (m == null) {
                m = pkgState.javaClass.getMethod("getPackageName")
                getPkgNameMethod = m
            }
            m.invoke(pkgState) as? String
        } catch (_: Throwable) {
            null
        }
    }

    private fun isGboardCaller(callingSetting: Any): Boolean {
        val single = extractPackageName(callingSetting)
        if (single != null) {
            return single in GBOARD_PKGS
        }
        // Handle SharedUserSetting or collection-backed caller
        return try {
            var m = getPackagesMethod
            if (m == null) {
                m = callingSetting.javaClass.methods.firstOrNull {
                    it.name == "getPackages" && it.parameterCount == 0
                }
                getPackagesMethod = m
            }
            val pkgs = m?.invoke(callingSetting) as? Iterable<*> ?: return false
            for (entry in pkgs) {
                if (entry != null && extractPackageName(entry) in GBOARD_PKGS) {
                    return true
                }
            }
            false
        } catch (_: Throwable) {
            false
        }
    }
}
