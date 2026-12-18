package com.wolly.gboardpark.xposed

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.View
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Field

object SamsungHapticsHook {
    private const val TAG = "GboardPark"

    private val handler: Handler by lazy {
        val thread = HandlerThread("GboardParkHaptics", Process.THREAD_PRIORITY_URGENT_AUDIO)
        thread.start()
        Handler(thread.looper)
    }

    @Volatile
    private var cachedVibrator: Vibrator? = null
    @Volatile
    private var cachedTouchEffect: VibrationEffect? = null
    @Volatile
    private var isType1: Boolean = true
    @Volatile
    private var hapticInitFailed: Boolean = false

    private val audioAttrs: AudioAttributes by lazy {
        AudioAttributes.Builder()
            .setContentType(AudioAttributes.CONTENT_TYPE_UNKNOWN)
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .build()
    }

    // Reflective caches for pxo fields verified in ANALYSIS / jadx:
    // pxo.d (boolean vibrateOnPressEnabled), pxo.h (Context), pxo.p (long lastHapticMs)
    @Volatile
    private var contextField: Field? = null
    @Volatile
    private var vibrateEnabledField: Field? = null
    @Volatile
    private var lastVibrateMsField: Field? = null
    @Volatile
    private var fieldsResolved = false

    fun install(xposed: XposedInterface, methods: ResolvedMethods) {
        xposed.hook(methods.performHapticEffectMethod).intercept { chain ->
            if (!ThemeRepository.isSamsungHapticsEnabled()) {
                return@intercept chain.proceed()
            }
            val view = chain.getArg(0) as? View ?: return@intercept chain.proceed()
            val type = chain.getArg(1) as Int
            val self = chain.thisObject ?: return@intercept chain.proceed()

            when (type) {
                0 -> {
                    ensureFields(self)
                    val ctx = (contextField?.get(self) as? Context) ?: view.context
                    if (ctx != null && shouldVibrateOnKeypress(self)) {
                        if (triggerSamsungTouch(ctx)) {
                            try {
                                lastVibrateMsField?.setLong(self, SystemClock.uptimeMillis())
                            } catch (_: Throwable) {
                            }
                            return@intercept null
                        }
                    }
                    chain.proceed()
                }
                1 -> {
                    // Suppress key-release buzz so press haptics stay crisp like Samsung Keyboard
                    null
                }
                else -> chain.proceed()
            }
        }
        Log.i(TAG, "Installed SamsungHapticsHook")
    }

    private fun ensureFields(pxoInstance: Any) {
        if (fieldsResolved) return
        synchronized(this) {
            if (fieldsResolved) return
            try {
                val cls = pxoInstance.javaClass
                contextField = cls.declaredFields.firstOrNull { it.type == Context::class.java }?.apply {
                    isAccessible = true
                }
                // pxo boolean fields: d (vibrateOnPress), e (soundOnPress), g (systemHaptic)
                vibrateEnabledField = try {
                    cls.getDeclaredField("d").apply { isAccessible = true }
                } catch (_: Throwable) {
                    cls.declaredFields.firstOrNull { it.type == Boolean::class.javaPrimitiveType }?.apply {
                        isAccessible = true
                    }
                }
                lastVibrateMsField = try {
                    cls.getDeclaredField("p").apply { isAccessible = true }
                } catch (_: Throwable) {
                    cls.declaredFields.firstOrNull { it.type == Long::class.javaPrimitiveType }?.apply {
                        isAccessible = true
                    }
                }
            } catch (_: Throwable) {
            }
            fieldsResolved = true
        }
    }

    private fun shouldVibrateOnKeypress(pxoInstance: Any): Boolean {
        return try {
            val f = vibrateEnabledField ?: return true
            f.getBoolean(pxoInstance)
        } catch (_: Throwable) {
            true
        }
    }

    private fun ensureSamsungEffect(context: Context): Pair<Vibrator, VibrationEffect>? {
        if (hapticInitFailed) return null
        val vib = cachedVibrator
        val eff = cachedTouchEffect
        if (vib != null && eff != null) return vib to eff

        synchronized(this) {
            if (hapticInitFailed) return null
            val v2 = cachedVibrator
            val e2 = cachedTouchEffect
            if (v2 != null && e2 != null) return v2 to e2

            return try {
                val vibrator = context.getSystemService(Vibrator::class.java) ?: return null
                val supportedType = try {
                    Vibrator::class.java.getMethod("semGetSupportedVibrationType").invoke(vibrator) as? Int ?: 0
                } catch (_: Throwable) {
                    0
                }
                val type1 = supportedType == 1
                val indexArg = if (type1) 100 else 1

                val semGetVibIdx = HapticFeedbackConstants::class.java.getMethod(
                    "semGetVibrationIndex",
                    Int::class.javaPrimitiveType,
                )
                val resolvedIdx = semGetVibIdx.invoke(null, indexArg) as Int

                val semMagCls = Class.forName("android.os.VibrationEffect\$SemMagnitudeType")
                val typeTouch = semMagCls.getField("TYPE_TOUCH").get(null)

                val semCreateWaveform = VibrationEffect::class.java.getMethod(
                    "semCreateWaveform",
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    semMagCls,
                )
                val effect = semCreateWaveform.invoke(null, resolvedIdx, -1, typeTouch) as VibrationEffect

                cachedVibrator = vibrator
                cachedTouchEffect = effect
                isType1 = type1
                Log.i(TAG, "Initialized Samsung touch haptic: supportedType=$supportedType, rawIndex=$indexArg, semIndex=$resolvedIdx")
                vibrator to effect
            } catch (t: Throwable) {
                hapticInitFailed = true
                Log.e(TAG, "Failed initializing Samsung semCreateWaveform", t)
                null
            }
        }
    }

    private fun triggerSamsungTouch(context: Context): Boolean {
        val (vibrator, effect) = ensureSamsungEffect(context) ?: return false
        handler.post {
            try {
                if (isType1) {
                    vibrator.vibrate(effect)
                } else {
                    vibrator.vibrate(effect, audioAttrs)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Samsung vibrate failed: ${t.message}")
            }
        }
        return true
    }
}
