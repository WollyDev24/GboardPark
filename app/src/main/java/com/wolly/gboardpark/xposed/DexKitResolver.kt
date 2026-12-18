package com.wolly.gboardpark.xposed

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.util.AttributeSet
import android.util.Log
import org.luckypray.dexkit.DexKitBridge
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

data class SettingsMethods(
    val preferenceHeaderFragmentClass: Class<*>,
    val commonPreferenceFragmentClass: Class<*>,
    val headerPreferenceClass: Class<*>,
    val headerPreferenceCtor: Constructor<*>,
    val preferenceScreenCtor: Constructor<*>,
    val preferenceCategoryCtor: Constructor<*>,
    val switchPreferenceCtor: Constructor<*>,
    val preferenceCtor: Constructor<*>,
    val preferenceClass: Class<*>,
    val preferenceGroupClass: Class<*>,
    val headerPopulateMethod: Method,
    val commonPopulateMethod: Method,
    val fragmentOnResumeMethod: Method,
    val getPreferenceScreenMethod: Method,
    val setPreferenceScreenMethod: Method,
    val getArgumentsMethod: Method,
    val onAttachedToHierarchyMethod: Method,
    val addPreferenceMethod: Method,
    val findPreferenceMethod: Method,
    val getPreferenceCountMethod: Method,
    val getPreferenceAtMethod: Method,
    val setKeyMethod: Method,
    val setTitleMethod: Method,
    val setSummaryMethod: Method,
    val setIconDrawableMethod: Method,
    val getIconDrawableMethod: Method,
    val setOrderMethod: Method,
    val setDependencyMethod: Method,
    val setIconSpaceReservedMethod: Method,
    val setEnabledMethod: Method,
    val setCheckedMethod: Method,
    val onClickListenerField: Field,
    val onChangeListenerField: Field,
    val persistentField: Field,
    val extrasField: Field,
    val parentGroupField: Field,
    val contextField: Field,
    val preferenceManagerField: Field,
    val prefManagerContextField: Field,
)

data class ResolvedMethods(
    val themeSpecClass: Class<*>,
    val resolveThemeMethod: Method,
    val themeSpecStringCtor: Constructor<*>,
    val imsBaseClass: Class<*>,
    val imsSuperClass: Class<*>,
    val reloadThemeMethod: Method,
    val resetInputViewMethod: Method,
    val setShouldResetInputViewMethod: Method,
    val requestResetInputViewMethod: Method,
    val applyThemeMethod: Method,
    val clearBitmapCacheMethod: Method,
    val applyStyleTreeMethod: Method,
    val applyStylesMethod: Method,
    val softKeyInitMethod: Method,
    val performHapticEffectMethod: Method,
    val playPressEffectMethod: Method,
    val performExplicitHapticMethod: Method,
    val vibrateDurationMethod: Method,
    val dispatchSoftKeyEventMethod: Method?,
    val keyDataCodeField: Field?,
    val settings: SettingsMethods?,
)

object DexKitResolver {
    private const val TAG = "GboardPark"
    private const val PREFS_NAME = "gboardpark_dexkit_cache"
    private const val KEY_VERSION = "cache_version_key"

    fun resolve(context: Context, classLoader: ClassLoader, sourceApkPath: String, modNativeLibDir: String?): ResolvedMethods? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val pkgInfo = try {
            context.packageManager.getPackageInfo(context.packageName, 0)
        } catch (_: Throwable) {
            null
        }
        val cacheKey = "${pkgInfo?.longVersionCode ?: 0}_${pkgInfo?.lastUpdateTime ?: 0}_v10"

        if (prefs.getString(KEY_VERSION, null) == cacheKey) {
            tryFromCache(prefs, classLoader)?.let {
                Log.i(TAG, "Loaded DexKit targets from cache ($cacheKey)")
                return it
            }
        }

        if (!ensureDexKitLoaded(modNativeLibDir)) {
            return null
        }

        Log.i(TAG, "Running DexKit scan on $sourceApkPath ($cacheKey)...")
        val start = System.currentTimeMillis()
        val resolved = DexKitBridge.create(sourceApkPath).use { bridge ->
            // 1. ThemeSpec (rrp.a)
            val themeSpecData = bridge.findClass {
                matcher { usingStrings("darkMode", "lightMode", "themeName") }
            }.single()
            val resolveThemeData = themeSpecData.findMethod {
                matcher {
                    returnType(themeSpecData.name)
                    paramTypes("android.content.Context", "boolean")
                    addInvoke { declaredClass = "android.text.TextUtils"; name = "isEmpty" }
                }
            }.single()

            // 2. ThemePackageManager (rsp.a & rsp.i) - verified presence
            val themePkgMgrData = bridge.findClass {
                matcher {
                    usingStrings(
                        "com/google/android/libraries/inputmethod/theme/inflater/ThemePackageManager",
                        "System theme directory is not available.",
                    )
                }
            }.single()
            themePkgMgrData.findMethod {
                matcher {
                    usingStrings("Material3 Light", "assets:", "files:")
                    paramTypes("android.content.Context", themeSpecData.name)
                }
            }.single()
            themePkgMgrData.findMethod {
                matcher {
                    usingStrings("System theme directory is not available.")
                    paramTypes("android.content.Context", "java.lang.String")
                    returnType("boolean")
                }
            }.single()

            // 3. ZipThemePackage cache key (rsu.d) - verified presence
            val zipThemePkgData = bridge.findClass {
                matcher {
                    usingStrings(
                        "com/google/android/libraries/inputmethod/theme/inflater/ZipThemePackage",
                        "metadata.binarypb",
                    )
                }
            }.single()
            zipThemePkgData.findMethod {
                matcher {
                    usingStrings("zip_")
                    paramCount(0)
                    returnType("java.lang.String")
                }
            }.single()

            // 4. KeyboardThemeProvider (rrd.a), LatinIMS reload (eva.m), ThemeBitmapCache (rvc.b)
            val themeProviderData = bridge.findClass {
                matcher {
                    usingStrings(
                        "com/google/android/libraries/inputmethod/theme/core/KeyboardThemeProvider",
                        "Apply keyboard theme: %s",
                    )
                }
            }.single()
            val applyThemeData = themeProviderData.findMethod {
                matcher {
                    usingStrings("Apply keyboard theme: %s")
                    paramCount(1)
                    returnType("void")
                }
            }.single()

            val imsBaseData = bridge.findClass {
                matcher {
                    usingStrings(
                        "com/google/android/apps/inputmethod/latin/LatinInputMethodServiceBase",
                        "Update input view padding, isNavbarOverInputWindow=%b, bottom inset=%d",
                    )
                }
            }.single()
            val reloadThemeData = imsBaseData.findMethod {
                matcher {
                    paramCount(0)
                    returnType("void")
                    addInvoke { name = "getLayoutInflater" }
                    addInvoke { declaredClass = themeProviderData.name; name = applyThemeData.name }
                }
            }.single()

            val imsSuperData = bridge.findClass {
                matcher {
                    usingStrings(
                        "com/google/android/libraries/inputmethod/inputservice/impl/GoogleInputMethodService",
                        "Reset input view at next onStartInput()",
                    )
                }
            }.single()
            val resetInputViewData = imsSuperData.findMethod {
                matcher {
                    usingStrings("resetInputView")
                    paramCount(0)
                    returnType("void")
                    addInvoke { name = "setInputView" }
                }
            }.single()
            val setShouldResetInputViewData = imsSuperData.findMethod {
                matcher {
                    usingStrings("Reset input view at next onStartInput()")
                    paramTypes("boolean")
                    returnType("void")
                }
            }.single()
            val requestResetInputViewData = bridge.findMethod {
                matcher {
                    usingStrings("ResetInputViewNotification.requestResetInputView->NotificationCenter.notify")
                    modifiers(Modifier.STATIC)
                    paramCount(0)
                    returnType("void")
                }
            }.single()

            val scaleBitmapCreatorData = bridge.findClass {
                matcher { usingStrings("com/google/android/libraries/inputmethod/theme/inflater/property/ScaleBitmapDrawableCreator") }
            }.single()
            val bitmapCacheData = scaleBitmapCreatorData.findMethod {
                matcher {
                    paramTypes("android.content.Context")
                    returnType("android.graphics.drawable.Drawable")
                }
            }.single().invokes.first {
                it.returnTypeName == "android.graphics.Bitmap" && it.paramTypeNames.size == 5
            }.declaredClass!!
            val clearBitmapCacheData = bitmapCacheData.findMethod {
                matcher {
                    modifiers(Modifier.STATIC)
                    paramCount(0)
                    returnType("void")
                    addInvoke { declaredClass = bitmapCacheData.name }
                }
            }.single { it.name != "<clinit>" }

            // 5. StylePropertyManager (rrw.d), StyledLayoutInflater (rsm.j), SoftKeyView (SoftKeyView.w)
            val stylePropMgrData = bridge.findClass {
                matcher { usingStrings("StylePropertyManager.parseTagImpl") }
            }.single()
            val applyStyleTreeData = stylePropMgrData.findMethod {
                matcher {
                    paramTypes("android.view.View", "java.util.List")
                    returnType("void")
                    addInvoke { declaredClass = "android.view.ViewGroup"; name = "getChildCount" }
                }
            }.single()

            val styledInflaterData = bridge.findClass {
                matcher { usingStrings("StyledLayoutInflater.applyStyles") }
            }.single()
            val applyStylesData = styledInflaterData.findMethod {
                matcher {
                    usingStrings("StyledLayoutInflater.applyStyles")
                    paramTypes("android.view.View")
                    returnType("void")
                }
            }.single()

            val softKeyInitData = bridge.findMethod {
                matcher {
                    declaredClass = "com.google.android.libraries.inputmethod.widgets.SoftKeyView"
                    usingStrings("Failed to inflate SoftKeyView: ")
                    paramCount(0)
                    returnType("void")
                }
            }.single()

            // 6. PressEffectPlayerImpl (pxo.d, pxo.e, pxo.f, pxo.g)
            val pressEffectData = bridge.findClass {
                matcher {
                    usingStrings(
                        "com/google/android/libraries/inputmethod/keypresseffect/module/PressEffectPlayerImpl",
                        "PressEffectPlayerImpl.performBasicTapEffect",
                    )
                }
            }.single()
            val performHapticEffectData = pressEffectData.findMethod {
                matcher {
                    usingStrings("PressEffectPlayerImpl.performBasicTapEffect")
                    paramTypes("android.view.View", "int")
                    returnType("void")
                }
            }.single()
            val playPressEffectData = pressEffectData.findMethod {
                matcher {
                    usingStrings("PressEffectPlayerImpl.playSound")
                    paramTypes("android.view.View", "int")
                    returnType("void")
                }
            }.single()
            val performExplicitHapticData = pressEffectData.findMethod {
                matcher {
                    paramTypes("android.view.View", "int")
                    returnType("void")
                    addInvoke { declaredClass = "android.view.View"; name = "performHapticFeedback" }
                }
            }.single { it.name != performHapticEffectData.name && it.name != playPressEffectData.name }
            val vibrateDurationData = pressEffectData.findMethod {
                matcher {
                    paramTypes("int")
                    returnType("void")
                }
            }.single { !it.isConstructor }

            // 7. Key dispatch hook for hold-Backspace repeat haptics (qmd.f & qey.c)
            var dispatchSoftKeyClsName: String? = null
            var dispatchSoftKeyName: String? = null
            var dispatchSoftKeyParams: List<String>? = null
            var keyDataClsName: String? = null
            var dispatchSoftKeyMethod: Method? = null
            var keyDataCodeField: Field? = null
            try {
                val basicMotionDispatchData = bridge.findMethod {
                    matcher {
                        declaredClass = "com.google.android.libraries.inputmethod.motioneventhandler.BasicMotionEventHandler"
                        paramCount(11)
                        returnType("void")
                    }
                }.single { it.paramTypeNames[3] == "com.google.android.libraries.inputmethod.metadata.SoftKeyDef" }

                val dispatchSoftKeyData = bridge.findMethod {
                    matcher {
                        paramTypes(*basicMotionDispatchData.paramTypeNames.toTypedArray())
                        returnType("void")
                        modifiers(Modifier.PUBLIC)
                    }
                }.toList().single { m ->
                    !Modifier.isAbstract(m.modifiers) &&
                        !m.declaredClassName.startsWith("com.google.android.libraries.inputmethod.motioneventhandler.")
                }

                val paramTypes = dispatchSoftKeyData.paramTypeNames
                val cls = classLoader.loadClass(dispatchSoftKeyData.declaredClassName)
                val paramClasses = paramTypes.map { loadType(classLoader, it) }.toTypedArray()
                val method = cls.getDeclaredMethod(dispatchSoftKeyData.name, *paramClasses).apply {
                    isAccessible = true
                }
                val kdClsName = basicMotionDispatchData.paramTypeNames[2]
                val kdCls = classLoader.loadClass(kdClsName)
                val codeField = resolveKeyDataCodeField(kdCls)

                dispatchSoftKeyClsName = dispatchSoftKeyData.declaredClassName
                dispatchSoftKeyName = dispatchSoftKeyData.name
                dispatchSoftKeyParams = paramTypes
                keyDataClsName = kdClsName
                dispatchSoftKeyMethod = method
                keyDataCodeField = codeField
            } catch (t: Throwable) {
                Log.w(TAG, "Optional key-dispatch repeat resolution failed: ${t.message}")
            }

            val themeSpecCls = classLoader.loadClass(themeSpecData.name)
            val imsBaseCls = classLoader.loadClass(imsBaseData.name)
            val imsSuperCls = classLoader.loadClass(imsSuperData.name)
            val requestResetCls = classLoader.loadClass(requestResetInputViewData.declaredClassName)
            val themeProviderCls = classLoader.loadClass(themeProviderData.name)
            val bitmapCacheCls = classLoader.loadClass(bitmapCacheData.name)
            val stylePropMgrCls = classLoader.loadClass(stylePropMgrData.name)
            val styledInflaterCls = classLoader.loadClass(styledInflaterData.name)
            val softKeyViewCls = classLoader.loadClass(softKeyInitData.declaredClassName)
            val pressEffectCls = classLoader.loadClass(pressEffectData.name)

            val applyThemeParamCls = classLoader.loadClass(applyThemeData.paramTypeNames.single())

            val settingsNames = resolveSettingsNames(bridge)
            val settingsMethods = settingsNames?.let { buildSettingsMethods(classLoader, it) }

            val result = ResolvedMethods(
                themeSpecClass = themeSpecCls,
                resolveThemeMethod = themeSpecCls.getDeclaredMethod(
                    resolveThemeData.name,
                    Context::class.java,
                    Boolean::class.javaPrimitiveType,
                ).apply { isAccessible = true },
                themeSpecStringCtor = themeSpecCls.getDeclaredConstructor(String::class.java).apply {
                    isAccessible = true
                },
                imsBaseClass = imsBaseCls,
                imsSuperClass = imsSuperCls,
                reloadThemeMethod = imsBaseCls.getDeclaredMethod(reloadThemeData.name).apply {
                    isAccessible = true
                },
                resetInputViewMethod = imsSuperCls.getDeclaredMethod(resetInputViewData.name).apply {
                    isAccessible = true
                },
                setShouldResetInputViewMethod = imsSuperCls.getDeclaredMethod(
                    setShouldResetInputViewData.name,
                    Boolean::class.javaPrimitiveType,
                ).apply { isAccessible = true },
                requestResetInputViewMethod = requestResetCls.getDeclaredMethod(
                    requestResetInputViewData.name,
                ).apply { isAccessible = true },
                applyThemeMethod = themeProviderCls.getDeclaredMethod(
                    applyThemeData.name,
                    applyThemeParamCls,
                ).apply { isAccessible = true },
                clearBitmapCacheMethod = bitmapCacheCls.getDeclaredMethod(clearBitmapCacheData.name).apply {
                    isAccessible = true
                },
                applyStyleTreeMethod = stylePropMgrCls.getDeclaredMethod(
                    applyStyleTreeData.name,
                    android.view.View::class.java,
                    List::class.java,
                ).apply { isAccessible = true },
                applyStylesMethod = styledInflaterCls.getDeclaredMethod(
                    applyStylesData.name,
                    android.view.View::class.java,
                ).apply { isAccessible = true },
                softKeyInitMethod = softKeyViewCls.getDeclaredMethod(softKeyInitData.name).apply {
                    isAccessible = true
                },
                performHapticEffectMethod = pressEffectCls.getDeclaredMethod(
                    performHapticEffectData.name,
                    android.view.View::class.java,
                    Int::class.javaPrimitiveType,
                ).apply { isAccessible = true },
                playPressEffectMethod = pressEffectCls.getDeclaredMethod(
                    playPressEffectData.name,
                    android.view.View::class.java,
                    Int::class.javaPrimitiveType,
                ).apply { isAccessible = true },
                performExplicitHapticMethod = pressEffectCls.getDeclaredMethod(
                    performExplicitHapticData.name,
                    android.view.View::class.java,
                    Int::class.javaPrimitiveType,
                ).apply { isAccessible = true },
                vibrateDurationMethod = pressEffectCls.getDeclaredMethod(
                    vibrateDurationData.name,
                    Int::class.javaPrimitiveType,
                ).apply { isAccessible = true },
                dispatchSoftKeyEventMethod = dispatchSoftKeyMethod,
                keyDataCodeField = keyDataCodeField,
                settings = settingsMethods,
            )

            saveToCache(
                prefs = prefs,
                cacheKey = cacheKey,
                themeSpecClsName = themeSpecData.name,
                resolveThemeName = resolveThemeData.name,
                imsBaseClsName = imsBaseData.name,
                imsSuperClsName = imsSuperData.name,
                reloadThemeName = reloadThemeData.name,
                resetInputViewName = resetInputViewData.name,
                setShouldResetInputViewName = setShouldResetInputViewData.name,
                requestResetClsName = requestResetInputViewData.declaredClassName,
                requestResetName = requestResetInputViewData.name,
                themeProviderClsName = themeProviderData.name,
                applyThemeName = applyThemeData.name,
                applyThemeParamName = applyThemeData.paramTypeNames.single(),
                bitmapCacheClsName = bitmapCacheData.name,
                clearBitmapCacheName = clearBitmapCacheData.name,
                stylePropMgrClsName = stylePropMgrData.name,
                applyStyleTreeName = applyStyleTreeData.name,
                styledInflaterClsName = styledInflaterData.name,
                applyStylesName = applyStylesData.name,
                softKeyClsName = softKeyInitData.declaredClassName,
                softKeyInitName = softKeyInitData.name,
                pressEffectClsName = pressEffectData.name,
                performHapticName = performHapticEffectData.name,
                playPressEffectName = playPressEffectData.name,
                performExplicitHapticName = performExplicitHapticData.name,
                vibrateDurationName = vibrateDurationData.name,
                dispatchSoftKeyClsName = dispatchSoftKeyClsName,
                dispatchSoftKeyName = dispatchSoftKeyName,
                dispatchSoftKeyParams = dispatchSoftKeyParams,
                keyDataClsName = keyDataClsName,
                settingsNames = settingsNames,
            )

            Log.i(
                TAG,
                "DexKit resolved core + settings(${settingsMethods != null}) targets in ${System.currentTimeMillis() - start}ms",
            )
            result
        }
        return resolved
    }

    private fun loadType(cl: ClassLoader, typeName: String): Class<*> = when (typeName) {
        "boolean" -> Boolean::class.javaPrimitiveType!!
        "byte" -> Byte::class.javaPrimitiveType!!
        "short" -> Short::class.javaPrimitiveType!!
        "char" -> Char::class.javaPrimitiveType!!
        "int" -> Int::class.javaPrimitiveType!!
        "long" -> Long::class.javaPrimitiveType!!
        "float" -> Float::class.javaPrimitiveType!!
        "double" -> Double::class.javaPrimitiveType!!
        "void" -> Void.TYPE
        else -> cl.loadClass(typeName)
    }

    private fun resolveKeyDataCodeField(keyDataCls: Class<*>): Field {
        return keyDataCls.declaredFields.single { f ->
            !Modifier.isStatic(f.modifiers) &&
                Modifier.isPublic(f.modifiers) &&
                Modifier.isFinal(f.modifiers) &&
                f.type == Int::class.javaPrimitiveType
        }.apply { isAccessible = true }
    }

    private fun ensureDexKitLoaded(modNativeLibDir: String?): Boolean {
        try {
            System.loadLibrary("dexkit")
            return true
        } catch (_: UnsatisfiedLinkError) {
        }
        if (!modNativeLibDir.isNullOrEmpty()) {
            try {
                System.load("$modNativeLibDir/libdexkit.so")
                return true
            } catch (t: Throwable) {
                Log.e(TAG, "Failed loading libdexkit.so from $modNativeLibDir", t)
            }
        }
        Log.e(TAG, "Unable to load libdexkit.so")
        return false
    }

    private data class SettingsMethodNames(
        val addPreference: String,
        val findPreference: String,
        val getPreferenceCount: String,
        val getPreferenceAt: String,
        val setKey: String,
        val setTitle: String,
        val setSummary: String,
        val setIconDrawable: String,
        val getIconDrawable: String,
        val setOrder: String,
        val setDependency: String,
        val setIconSpaceReserved: String,
        val setEnabled: String,
        val setChecked: String,
        val persistentField: String,
        val headerPopulate: String,
        val fragmentOnResume: String,
    )

    private fun resolveSettingsNames(bridge: DexKitBridge): SettingsMethodNames? {
        return try {
            val prefGroupCls = "androidx.preference.PreferenceGroup"
            val prefCls = "androidx.preference.Preference"
            val twoStateCls = "androidx.preference.TwoStatePreference"
            val headerFragCls = "com.google.android.libraries.inputmethod.preferencewidgets.PreferenceHeaderFragment"
            val commonFragCls = "com.google.android.libraries.inputmethod.preferencewidgets.CommonPreferenceFragment"

            val addPreferenceData = bridge.findMethod {
                matcher {
                    declaredClass = prefGroupCls
                    usingStrings("Found duplicated key: \"")
                    paramTypes(prefCls)
                    returnType("void")
                }
            }.single()

            val findPreferenceData = bridge.findMethod {
                matcher {
                    declaredClass = prefGroupCls
                    paramTypes("java.lang.CharSequence")
                    returnType(prefCls)
                }
            }.single()

            val getPreferenceCountData = bridge.findMethod {
                matcher {
                    declaredClass = prefGroupCls
                    paramCount(0)
                    returnType("int")
                }
            }.single()

            val getPreferenceAtData = bridge.findMethod {
                matcher {
                    declaredClass = prefGroupCls
                    paramTypes("int")
                    returnType(prefCls)
                }
            }.single()

            val setKeyData = bridge.findMethod {
                matcher {
                    declaredClass = prefCls
                    usingStrings("Preference does not have a key assigned.")
                    paramTypes("java.lang.String")
                    returnType("void")
                }
            }.single()

            val setDependencyData = bridge.findMethod {
                matcher {
                    declaredClass = prefCls
                    paramTypes("java.lang.String")
                    returnType("void")
                }
            }.single { it.name != setKeyData.name }

            val setSummaryData = bridge.findMethod {
                matcher {
                    declaredClass = prefCls
                    usingStrings("Preference already has a SummaryProvider set.")
                    paramTypes("java.lang.CharSequence")
                    returnType("void")
                }
            }.single()

            val setTitleData = bridge.findMethod {
                matcher {
                    declaredClass = prefCls
                    paramTypes("java.lang.CharSequence")
                    returnType("void")
                }
            }.single { it.name != setSummaryData.name }

            val setIconDrawableData = bridge.findMethod {
                matcher {
                    declaredClass = prefCls
                    paramTypes("android.graphics.drawable.Drawable")
                    returnType("void")
                }
            }.single()

            val getIconDrawableData = bridge.findMethod {
                matcher {
                    declaredClass = prefCls
                    paramCount(0)
                    returnType("android.graphics.drawable.Drawable")
                }
            }.single()

            val setOrderMethodName = addPreferenceData.invokes.first {
                it.declaredClassName == prefCls &&
                    it.paramTypeNames.size == 1 &&
                    it.paramTypeNames[0] == "int" &&
                    it.returnTypeName == "void"
            }.name

            val disableIconsHelper = bridge.findMethod {
                matcher {
                    declaredClass = commonFragCls
                    paramTypes("int", prefGroupCls)
                    returnType("void")
                }
            }.single { m ->
                m.invokes.any {
                    it.declaredClassName == prefCls &&
                        it.paramTypeNames.size == 1 &&
                        it.paramTypeNames[0] == "boolean" &&
                        it.returnTypeName == "void"
                }
            }
            val setIconSpaceReservedMethodName = disableIconsHelper.invokes.first {
                it.declaredClassName == prefCls &&
                    it.paramTypeNames.size == 1 &&
                    it.paramTypeNames[0] == "boolean" &&
                    it.returnTypeName == "void"
            }.name

            val setCheckedData = bridge.findMethod {
                matcher {
                    declaredClass = twoStateCls
                    paramTypes("boolean")
                    returnType("void")
                }
            }.single()

            val setEnabledData = bridge.findMethod {
                matcher {
                    declaredClass = prefCls
                    paramTypes("boolean")
                    returnType("void")
                    addInvoke { declaredClass = prefCls; paramCount(0); returnType("boolean") }
                }
            }.toList().single { !Modifier.isFinal(it.modifiers) }

            val saveStateData = bridge.findMethod {
                matcher {
                    declaredClass = twoStateCls
                    paramCount(0)
                    returnType("android.os.Parcelable")
                }
            }.single()
            val persistentFieldName = saveStateData.usingFields.first {
                it.field.declaredClassName == prefCls && it.field.typeName == "boolean"
            }.field.name

            val headerPopulateData = bridge.findMethod {
                matcher {
                    declaredClass = headerFragCls
                    paramCount(0)
                    returnType("void")
                    addInvoke { name = findPreferenceData.name }
                }
            }.single()

            val fragmentOnResumeData = bridge.findMethod {
                matcher {
                    declaredClass = commonFragCls
                    paramCount(0)
                    returnType("void")
                    usingNumbers(600L)
                    addInvoke { name = "postDelayed" }
                }
            }.single()

            SettingsMethodNames(
                addPreference = addPreferenceData.name,
                findPreference = findPreferenceData.name,
                getPreferenceCount = getPreferenceCountData.name,
                getPreferenceAt = getPreferenceAtData.name,
                setKey = setKeyData.name,
                setTitle = setTitleData.name,
                setSummary = setSummaryData.name,
                setIconDrawable = setIconDrawableData.name,
                getIconDrawable = getIconDrawableData.name,
                setOrder = setOrderMethodName,
                setDependency = setDependencyData.name,
                setIconSpaceReserved = setIconSpaceReservedMethodName,
                setEnabled = setEnabledData.name,
                setChecked = setCheckedData.name,
                persistentField = persistentFieldName,
                headerPopulate = headerPopulateData.name,
                fragmentOnResume = fragmentOnResumeData.name,
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Optional settings entry resolution failed: ${t.message}")
            null
        }
    }

    private fun buildSettingsMethods(cl: ClassLoader, names: SettingsMethodNames): SettingsMethods? {
        return try {
            val headerFragCls = cl.loadClass("com.google.android.libraries.inputmethod.preferencewidgets.PreferenceHeaderFragment")
            val commonFragCls = cl.loadClass("com.google.android.libraries.inputmethod.preferencewidgets.CommonPreferenceFragment")
            val headerPrefCls = cl.loadClass("com.google.android.libraries.inputmethod.settings.widget.HeaderPreference")
            val prefCls = cl.loadClass("androidx.preference.Preference")
            val prefGroupCls = cl.loadClass("androidx.preference.PreferenceGroup")
            val prefScreenCls = cl.loadClass("androidx.preference.PreferenceScreen")
            val prefCatCls = cl.loadClass("androidx.preference.PreferenceCategory")
            val switchPrefCls = cl.loadClass("androidx.preference.SwitchPreferenceCompat")
            val twoStateCls = cl.loadClass("androidx.preference.TwoStatePreference")

            var getScreenMethod: Method? = null
            var prefMgrField: Field? = null
            var cur: Class<*>? = headerFragCls
            while (cur != null && cur != Any::class.java) {
                if (getScreenMethod == null) {
                    getScreenMethod = cur.declaredMethods.firstOrNull { m ->
                        m.parameterCount == 0 && m.returnType == prefScreenCls
                    }
                }
                if (prefMgrField == null) {
                    prefMgrField = cur.declaredFields.firstOrNull { f ->
                        f.type.declaredFields.any { it.type == prefScreenCls }
                    }
                }
                if (getScreenMethod != null && prefMgrField != null) break
                cur = cur.superclass
            }
            val resolvedGetScreen = getScreenMethod?.apply { isAccessible = true }
                ?: throw NoSuchMethodException("No 0-arg PreferenceScreen method found on ${headerFragCls.name}")
            val resolvedPrefMgrField = prefMgrField?.apply { isAccessible = true }
                ?: throw NoSuchFieldException("No PreferenceManager field found on ${headerFragCls.name}")
            val prefMgrCls = resolvedPrefMgrField.type
            val prefMgrCtxField = prefMgrCls.declaredFields.first { it.type == Context::class.java }.apply {
                isAccessible = true
            }
            val onAttachedToHierarchyMethod = prefCls.declaredMethods.first { m ->
                m.parameterCount == 1 && m.parameterTypes[0] == prefMgrCls && m.returnType == Void.TYPE
            }.apply { isAccessible = true }

            val setPreferenceScreenMethod = commonFragCls.declaredMethods.first { m ->
                m.parameterCount == 1 && m.parameterTypes[0] == prefScreenCls && m.returnType == Void.TYPE
            }.apply { isAccessible = true }

            val onClickListenerField = prefCls.declaredFields.first { f ->
                f.type.isInterface && f.type.declaredMethods.let { ms ->
                    ms.size == 1 &&
                        ms[0].parameterCount == 1 &&
                        ms[0].parameterTypes[0] == prefCls &&
                        ms[0].returnType == Boolean::class.javaPrimitiveType
                }
            }.apply { isAccessible = true }
            val onChangeListenerField = prefCls.declaredFields.first { f ->
                f.type.isInterface && f.type.declaredMethods.let { ms ->
                    ms.size == 1 &&
                        ms[0].parameterCount == 1 &&
                        ms[0].parameterTypes[0] == Any::class.java &&
                        ms[0].returnType == Boolean::class.javaPrimitiveType
                }
            }.apply { isAccessible = true }
            val persistentField = prefCls.getDeclaredField(names.persistentField).apply { isAccessible = true }
            val extrasField = prefCls.declaredFields.first { it.type == Bundle::class.java }.apply {
                isAccessible = true
            }
            val parentGroupField = prefCls.declaredFields.first { it.type == prefGroupCls }.apply {
                isAccessible = true
            }
            val contextField = prefCls.declaredFields.first { it.type == Context::class.java }.apply {
                isAccessible = true
            }

            SettingsMethods(
                preferenceHeaderFragmentClass = headerFragCls,
                commonPreferenceFragmentClass = commonFragCls,
                headerPreferenceClass = headerPrefCls,
                headerPreferenceCtor = headerPrefCls.getConstructor(Context::class.java, AttributeSet::class.java).apply {
                    isAccessible = true
                },
                preferenceScreenCtor = prefScreenCls.getConstructor(Context::class.java, AttributeSet::class.java).apply {
                    isAccessible = true
                },
                preferenceCategoryCtor = prefCatCls.getConstructor(Context::class.java).apply {
                    isAccessible = true
                },
                switchPreferenceCtor = switchPrefCls.getConstructor(Context::class.java).apply {
                    isAccessible = true
                },
                preferenceCtor = prefCls.getConstructor(Context::class.java).apply {
                    isAccessible = true
                },
                preferenceClass = prefCls,
                preferenceGroupClass = prefGroupCls,
                headerPopulateMethod = headerFragCls.getDeclaredMethod(names.headerPopulate).apply {
                    isAccessible = true
                },
                commonPopulateMethod = commonFragCls.getDeclaredMethod(names.headerPopulate).apply {
                    isAccessible = true
                },
                fragmentOnResumeMethod = commonFragCls.getDeclaredMethod(names.fragmentOnResume).apply {
                    isAccessible = true
                },
                getPreferenceScreenMethod = resolvedGetScreen,
                setPreferenceScreenMethod = setPreferenceScreenMethod,
                getArgumentsMethod = commonFragCls.getMethod("getArguments"),
                onAttachedToHierarchyMethod = onAttachedToHierarchyMethod,
                addPreferenceMethod = prefGroupCls.getDeclaredMethod(names.addPreference, prefCls).apply {
                    isAccessible = true
                },
                findPreferenceMethod = prefGroupCls.getDeclaredMethod(names.findPreference, CharSequence::class.java).apply {
                    isAccessible = true
                },
                getPreferenceCountMethod = prefGroupCls.getDeclaredMethod(names.getPreferenceCount).apply {
                    isAccessible = true
                },
                getPreferenceAtMethod = prefGroupCls.getDeclaredMethod(names.getPreferenceAt, Int::class.javaPrimitiveType).apply {
                    isAccessible = true
                },
                setKeyMethod = prefCls.getDeclaredMethod(names.setKey, String::class.java).apply {
                    isAccessible = true
                },
                setTitleMethod = prefCls.getDeclaredMethod(names.setTitle, CharSequence::class.java).apply {
                    isAccessible = true
                },
                setSummaryMethod = prefCls.getDeclaredMethod(names.setSummary, CharSequence::class.java).apply {
                    isAccessible = true
                },
                setIconDrawableMethod = prefCls.getDeclaredMethod(names.setIconDrawable, Drawable::class.java).apply {
                    isAccessible = true
                },
                getIconDrawableMethod = prefCls.getDeclaredMethod(names.getIconDrawable).apply {
                    isAccessible = true
                },
                setOrderMethod = prefCls.getDeclaredMethod(names.setOrder, Int::class.javaPrimitiveType).apply {
                    isAccessible = true
                },
                setDependencyMethod = prefCls.getDeclaredMethod(names.setDependency, String::class.java).apply {
                    isAccessible = true
                },
                setIconSpaceReservedMethod = prefCls.getDeclaredMethod(
                    names.setIconSpaceReserved,
                    Boolean::class.javaPrimitiveType,
                ).apply { isAccessible = true },
                setEnabledMethod = prefCls.getDeclaredMethod(
                    names.setEnabled,
                    Boolean::class.javaPrimitiveType,
                ).apply { isAccessible = true },
                setCheckedMethod = twoStateCls.getDeclaredMethod(
                    names.setChecked,
                    Boolean::class.javaPrimitiveType,
                ).apply { isAccessible = true },
                onClickListenerField = onClickListenerField,
                onChangeListenerField = onChangeListenerField,
                persistentField = persistentField,
                extrasField = extrasField,
                parentGroupField = parentGroupField,
                contextField = contextField,
                preferenceManagerField = resolvedPrefMgrField,
                prefManagerContextField = prefMgrCtxField,
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Optional settings entry reflection failed: ${t.message}")
            null
        }
    }

    private fun saveToCache(
        prefs: SharedPreferences,
        cacheKey: String,
        themeSpecClsName: String,
        resolveThemeName: String,
        imsBaseClsName: String,
        imsSuperClsName: String,
        reloadThemeName: String,
        resetInputViewName: String,
        setShouldResetInputViewName: String,
        requestResetClsName: String,
        requestResetName: String,
        themeProviderClsName: String,
        applyThemeName: String,
        applyThemeParamName: String,
        bitmapCacheClsName: String,
        clearBitmapCacheName: String,
        stylePropMgrClsName: String,
        applyStyleTreeName: String,
        styledInflaterClsName: String,
        applyStylesName: String,
        softKeyClsName: String,
        softKeyInitName: String,
        pressEffectClsName: String,
        performHapticName: String,
        playPressEffectName: String,
        performExplicitHapticName: String,
        vibrateDurationName: String,
        dispatchSoftKeyClsName: String?,
        dispatchSoftKeyName: String?,
        dispatchSoftKeyParams: List<String>?,
        keyDataClsName: String?,
        settingsNames: SettingsMethodNames?,
    ) {
        val editor = prefs.edit()
            .putString(KEY_VERSION, cacheKey)
            .putString("themeSpecCls", themeSpecClsName)
            .putString("resolveTheme", resolveThemeName)
            .putString("imsBaseCls", imsBaseClsName)
            .putString("imsSuperCls", imsSuperClsName)
            .putString("reloadTheme", reloadThemeName)
            .putString("resetInputView", resetInputViewName)
            .putString("setShouldResetInputView", setShouldResetInputViewName)
            .putString("requestResetCls", requestResetClsName)
            .putString("requestReset", requestResetName)
            .putString("themeProviderCls", themeProviderClsName)
            .putString("applyTheme", applyThemeName)
            .putString("applyThemeParam", applyThemeParamName)
            .putString("bitmapCacheCls", bitmapCacheClsName)
            .putString("clearBitmapCache", clearBitmapCacheName)
            .putString("stylePropMgrCls", stylePropMgrClsName)
            .putString("applyStyleTree", applyStyleTreeName)
            .putString("styledInflaterCls", styledInflaterClsName)
            .putString("applyStyles", applyStylesName)
            .putString("softKeyCls", softKeyClsName)
            .putString("softKeyInit", softKeyInitName)
            .putString("pressEffectCls", pressEffectClsName)
            .putString("performHaptic", performHapticName)
            .putString("playPressEffect", playPressEffectName)
            .putString("performExplicitHaptic", performExplicitHapticName)
            .putString("vibrateDuration", vibrateDurationName)
            .putString("dispatchSoftKeyCls", dispatchSoftKeyClsName)
            .putString("dispatchSoftKeyName", dispatchSoftKeyName)
            .putString("dispatchSoftKeyParams", dispatchSoftKeyParams?.joinToString(","))
            .putString("keyDataCls", keyDataClsName)

        if (settingsNames != null) {
            editor
                .putBoolean("settings_present", true)
                .putString("settings_addPreference", settingsNames.addPreference)
                .putString("settings_findPreference", settingsNames.findPreference)
                .putString("settings_getPreferenceCount", settingsNames.getPreferenceCount)
                .putString("settings_getPreferenceAt", settingsNames.getPreferenceAt)
                .putString("settings_setKey", settingsNames.setKey)
                .putString("settings_setTitle", settingsNames.setTitle)
                .putString("settings_setSummary", settingsNames.setSummary)
                .putString("settings_setIconDrawable", settingsNames.setIconDrawable)
                .putString("settings_getIconDrawable", settingsNames.getIconDrawable)
                .putString("settings_setOrder", settingsNames.setOrder)
                .putString("settings_setDependency", settingsNames.setDependency)
                .putString("settings_setIconSpaceReserved", settingsNames.setIconSpaceReserved)
                .putString("settings_setEnabled", settingsNames.setEnabled)
                .putString("settings_setChecked", settingsNames.setChecked)
                .putString("settings_persistentField", settingsNames.persistentField)
                .putString("settings_headerPopulate", settingsNames.headerPopulate)
                .putString("settings_fragmentOnResume", settingsNames.fragmentOnResume)
        } else {
            editor.putBoolean("settings_present", false)
        }
        editor.apply()
    }

    private fun tryFromCache(prefs: SharedPreferences, cl: ClassLoader): ResolvedMethods? {
        return try {
            fun req(k: String): String = prefs.getString(k, null) ?: throw IllegalStateException("Missing $k")
            val themeSpecCls = cl.loadClass(req("themeSpecCls"))
            val imsBaseCls = cl.loadClass(req("imsBaseCls"))
            val imsSuperCls = cl.loadClass(req("imsSuperCls"))
            val requestResetCls = cl.loadClass(req("requestResetCls"))
            val themeProviderCls = cl.loadClass(req("themeProviderCls"))
            val applyThemeParamCls = cl.loadClass(req("applyThemeParam"))
            val bitmapCacheCls = cl.loadClass(req("bitmapCacheCls"))
            val stylePropMgrCls = cl.loadClass(req("stylePropMgrCls"))
            val styledInflaterCls = cl.loadClass(req("styledInflaterCls"))
            val softKeyViewCls = cl.loadClass(req("softKeyCls"))
            val pressEffectCls = cl.loadClass(req("pressEffectCls"))

            val settingsMethods = if (prefs.getBoolean("settings_present", false)) {
                val names = SettingsMethodNames(
                    addPreference = req("settings_addPreference"),
                    findPreference = req("settings_findPreference"),
                    getPreferenceCount = req("settings_getPreferenceCount"),
                    getPreferenceAt = req("settings_getPreferenceAt"),
                    setKey = req("settings_setKey"),
                    setTitle = req("settings_setTitle"),
                    setSummary = req("settings_setSummary"),
                    setIconDrawable = req("settings_setIconDrawable"),
                    getIconDrawable = req("settings_getIconDrawable"),
                    setOrder = req("settings_setOrder"),
                    setDependency = req("settings_setDependency"),
                    setIconSpaceReserved = req("settings_setIconSpaceReserved"),
                    setEnabled = req("settings_setEnabled"),
                    setChecked = req("settings_setChecked"),
                    persistentField = req("settings_persistentField"),
                    headerPopulate = req("settings_headerPopulate"),
                    fragmentOnResume = req("settings_fragmentOnResume"),
                )
                buildSettingsMethods(cl, names) ?: return null
            } else {
                null
            }

            val dispatchClsName = prefs.getString("dispatchSoftKeyCls", null)
            val dispatchMethodName = prefs.getString("dispatchSoftKeyName", null)
            val dispatchParamsStr = prefs.getString("dispatchSoftKeyParams", null)
            val keyDataClsName = prefs.getString("keyDataCls", null)
            val (dispatchMethod, keyCodeField) = if (
                !dispatchClsName.isNullOrEmpty() &&
                !dispatchMethodName.isNullOrEmpty() &&
                !dispatchParamsStr.isNullOrEmpty() &&
                !keyDataClsName.isNullOrEmpty()
            ) {
                val dCls = cl.loadClass(dispatchClsName)
                val dParamClasses = dispatchParamsStr.split(",").map { loadType(cl, it) }.toTypedArray()
                val dMethod = dCls.getDeclaredMethod(dispatchMethodName, *dParamClasses).apply {
                    isAccessible = true
                }
                val kdField = resolveKeyDataCodeField(cl.loadClass(keyDataClsName))
                dMethod to kdField
            } else {
                null to null
            }

            ResolvedMethods(
                themeSpecClass = themeSpecCls,
                resolveThemeMethod = themeSpecCls.getDeclaredMethod(
                    req("resolveTheme"),
                    Context::class.java,
                    Boolean::class.javaPrimitiveType,
                ).apply { isAccessible = true },
                themeSpecStringCtor = themeSpecCls.getDeclaredConstructor(String::class.java).apply {
                    isAccessible = true
                },
                imsBaseClass = imsBaseCls,
                imsSuperClass = imsSuperCls,
                reloadThemeMethod = imsBaseCls.getDeclaredMethod(req("reloadTheme")).apply {
                    isAccessible = true
                },
                resetInputViewMethod = imsSuperCls.getDeclaredMethod(req("resetInputView")).apply {
                    isAccessible = true
                },
                setShouldResetInputViewMethod = imsSuperCls.getDeclaredMethod(
                    req("setShouldResetInputView"),
                    Boolean::class.javaPrimitiveType,
                ).apply { isAccessible = true },
                requestResetInputViewMethod = requestResetCls.getDeclaredMethod(
                    req("requestReset"),
                ).apply { isAccessible = true },
                applyThemeMethod = themeProviderCls.getDeclaredMethod(
                    req("applyTheme"),
                    applyThemeParamCls,
                ).apply { isAccessible = true },
                clearBitmapCacheMethod = bitmapCacheCls.getDeclaredMethod(req("clearBitmapCache")).apply {
                    isAccessible = true
                },
                applyStyleTreeMethod = stylePropMgrCls.getDeclaredMethod(
                    req("applyStyleTree"),
                    android.view.View::class.java,
                    List::class.java,
                ).apply { isAccessible = true },
                applyStylesMethod = styledInflaterCls.getDeclaredMethod(
                    req("applyStyles"),
                    android.view.View::class.java,
                ).apply { isAccessible = true },
                softKeyInitMethod = softKeyViewCls.getDeclaredMethod(req("softKeyInit")).apply {
                    isAccessible = true
                },
                performHapticEffectMethod = pressEffectCls.getDeclaredMethod(
                    req("performHaptic"),
                    android.view.View::class.java,
                    Int::class.javaPrimitiveType,
                ).apply { isAccessible = true },
                playPressEffectMethod = pressEffectCls.getDeclaredMethod(
                    req("playPressEffect"),
                    android.view.View::class.java,
                    Int::class.javaPrimitiveType,
                ).apply { isAccessible = true },
                performExplicitHapticMethod = pressEffectCls.getDeclaredMethod(
                    req("performExplicitHaptic"),
                    android.view.View::class.java,
                    Int::class.javaPrimitiveType,
                ).apply { isAccessible = true },
                vibrateDurationMethod = pressEffectCls.getDeclaredMethod(
                    req("vibrateDuration"),
                    Int::class.javaPrimitiveType,
                ).apply { isAccessible = true },
                dispatchSoftKeyEventMethod = dispatchMethod,
                keyDataCodeField = keyCodeField,
                settings = settingsMethods,
            )
        } catch (_: Throwable) {
            null
        }
    }
}
