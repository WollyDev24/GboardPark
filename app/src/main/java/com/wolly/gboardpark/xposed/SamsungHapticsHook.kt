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
import android.view.KeyEvent
import android.view.View
import io.github.libxposed.api.XposedInterface
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

object SamsungHapticsHook {
    private const val TAG = "GboardPark"
    private const val KEYCODE_UNSET = Int.MIN_VALUE

    // Verified Samsung Honeyboard HapticFeedbackConstants.semGetVibrationIndex(rawIndex) values
    // (cross-checked against com.samsung.android.honeyboard k90/x0, k90/f, gg/a, id0/d & S24 vibrator_manager):
    private const val RAW_NORMAL = 1         // 50025: standard keys & long-press popup
    private const val RAW_DELETE_FALLBACK = 32 // 50056: fallback tick if 52 unavailable
    private const val RAW_GESTURE_TICK = 41  // 50065: repeat-delete, cursor & popup slide micro-tick
    private const val RAW_FUNCTION = 51      // 50075: Space, Enter, Shift, ?123, Emoji, Globe, Toolbar
    private const val RAW_DELETE = 52        // 50076: Backspace / Delete initial press
    private const val RAW_TYPE1_TAP = 100    // 50124: Type-1 vibration motor tap
    private const val MIN_REPEAT_HAPTIC_INTERVAL_MS = 45L

    private val handler: Handler by lazy {
        val thread = HandlerThread("GboardParkHaptics", Process.THREAD_PRIORITY_URGENT_AUDIO)
        thread.start()
        Handler(thread.looper)
    }

    private val activeKeyCode = ThreadLocal.withInitial { KEYCODE_UNSET }

    private val effectCache = ConcurrentHashMap<Int, VibrationEffect>()
    private val failedRawIndices = ConcurrentHashMap.newKeySet<Int>()

    @Volatile
    private var cachedVibrator: Vibrator? = null
    @Volatile
    private var isType1: Boolean = false
    @Volatile
    private var semGetVibrationIndexMethod: Method? = null
    @Volatile
    private var semCreateWaveformMethod: Method? = null
    @Volatile
    private var semTypeTouch: Any? = null
    @Volatile
    private var semApiInitialized: Boolean = false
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
    @Volatile
    private var lastPxoRef: WeakReference<Any> = WeakReference(null)
    @Volatile
    private var lastContextRef: WeakReference<Context> = WeakReference(null)
    @Volatile
    private var lastRepeatHapticMs: Long = 0L

    fun install(xposed: XposedInterface, methods: ResolvedMethods) {
        // 1. Capture active Gboard keyCode passed to PressEffectPlayerImpl.playSoundAndHaptic (pxo.g)
        xposed.hook(methods.playPressEffectMethod).intercept { chain ->
            val keyCode = chain.getArg(1) as? Int ?: KEYCODE_UNSET
            val prev = activeKeyCode.get() ?: KEYCODE_UNSET
            activeKeyCode.set(keyCode)
            try {
                chain.proceed()
            } finally {
                activeKeyCode.set(prev)
            }
        }

        // 2. Replace Gboard basic tap / long-press / release / scrub-tick haptics (pxo.d)
        xposed.hook(methods.performHapticEffectMethod).intercept { chain ->
            if (!ThemeRepository.isSamsungHapticsEnabled()) {
                return@intercept chain.proceed()
            }
            val view = chain.getArg(0) as? View ?: return@intercept chain.proceed()
            val type = chain.getArg(1) as Int
            val self = chain.thisObject ?: return@intercept chain.proceed()
            ensureFields(self)
            val ctx = (contextField?.get(self) as? Context) ?: view.context
            lastPxoRef = WeakReference(self)
            if (ctx != null) lastContextRef = WeakReference(ctx)

            when (type) {
                0 -> {
                    val keyCode = activeKeyCode.get() ?: KEYCODE_UNSET
                    val rawIndex = resolveKeypressRawIndex(keyCode)
                    if (ctx != null && shouldVibrateOnKeypress(self)) {
                        if (triggerSamsungHaptic(ctx, rawIndex)) {
                            updateLastVibrateMs(self)
                            return@intercept null
                        }
                    }
                    chain.proceed()
                }
                1 -> {
                    // Suppress key-release buzz so press haptics stay crisp like Samsung Keyboard
                    null
                }
                2 -> {
                    if (ctx != null && shouldVibrateOnKeypress(self)) {
                        if (triggerSamsungHaptic(ctx, RAW_NORMAL)) {
                            updateLastVibrateMs(self)
                        }
                    }
                    null
                }
                else -> {
                    // type == 3: PressEffectPlayerImpl.performHapticTextHandleEffect (spacebar cursor / scrub)
                    if (ThemeRepository.isPerKeyHapticsEnabled() && ctx != null && shouldVibrateOnKeypress(self)) {
                        if (triggerSamsungHaptic(ctx, RAW_GESTURE_TICK)) {
                            return@intercept null
                        }
                    }
                    chain.proceed()
                }
            }
        }

        // 3. Intercept explicit View haptic requests routed through PressEffectPlayerImpl.e(View, int)
        xposed.hook(methods.performExplicitHapticMethod).intercept { chain ->
            if (!ThemeRepository.isSamsungHapticsEnabled() || !ThemeRepository.isPerKeyHapticsEnabled()) {
                return@intercept chain.proceed()
            }
            val view = chain.getArg(0) as? View ?: return@intercept chain.proceed()
            val hapticConstant = chain.getArg(1) as Int
            val self = chain.thisObject ?: return@intercept chain.proceed()

            val rawIndex = when (hapticConstant) {
                HapticFeedbackConstants.LONG_PRESS -> RAW_NORMAL
                HapticFeedbackConstants.CLOCK_TICK,
                HapticFeedbackConstants.TEXT_HANDLE_MOVE,
                21, // HapticFeedbackConstants.SEGMENT_TICK
                -> RAW_GESTURE_TICK
                16, // HapticFeedbackConstants.CONFIRM
                -> RAW_FUNCTION
                else -> return@intercept chain.proceed()
            }

            ensureFields(self)
            val ctx = (contextField?.get(self) as? Context) ?: view.context
            lastPxoRef = WeakReference(self)
            if (ctx != null) lastContextRef = WeakReference(ctx)
            if (ctx != null && shouldVibrateOnKeypress(self) && triggerSamsungHaptic(ctx, rawIndex)) {
                return@intercept null
            }
            chain.proceed()
        }

        // 4. Continuous tactile ticks when holding Backspace / Delete (qmd.f repeatCount > 0)
        val dispatchMethod = methods.dispatchSoftKeyEventMethod
        val keyCodeField = methods.keyDataCodeField
        if (dispatchMethod != null && keyCodeField != null) {
            xposed.hook(dispatchMethod).intercept { chain ->
                if (ThemeRepository.isSamsungHapticsEnabled()) {
                    val repeatCount = (chain.getArg(7) as? Int) ?: 0
                    if (repeatCount > 0) {
                        val keyData = chain.getArg(2)
                        val keyCode = if (keyData != null) {
                            try {
                                keyCodeField.getInt(keyData)
                            } catch (_: Throwable) {
                                KEYCODE_UNSET
                            }
                        } else {
                            KEYCODE_UNSET
                        }
                        if (isDeleteKeyCode(keyCode)) {
                            val pxo = lastPxoRef.get()
                            val ctx = lastContextRef.get() ?: GboardThemeHook.currentIms()
                            if (ctx != null &&
                                (pxo == null || shouldVibrateOnKeypress(pxo)) &&
                                hasDeletableText(keyCode)
                            ) {
                                val now = SystemClock.uptimeMillis()
                                if (now - lastRepeatHapticMs >= MIN_REPEAT_HAPTIC_INTERVAL_MS) {
                                    if (triggerSamsungHaptic(ctx, RAW_GESTURE_TICK)) {
                                        lastRepeatHapticMs = now
                                        pxo?.let { updateLastVibrateMs(it) }
                                    }
                                }
                            }
                        }
                    }
                }
                chain.proceed()
            }
        }

        Log.i(TAG, "Installed SamsungHapticsHook (per-key + hold-delete repeat)")
    }

    private fun isDeleteKeyCode(keyCode: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_DEL,
        KeyEvent.KEYCODE_FORWARD_DEL,
        -10133, // DELETE_WORD
        -10134, // DELETE_WORD_OR_PUNCTUATION
        -10135, // DELETE_SENTENCE
        -10136, // DELETE_ALL
        -> true
        else -> false
    }

    private fun hasDeletableText(keyCode: Int): Boolean {
        val ic = GboardThemeHook.currentIms()?.currentInputConnection ?: return true
        return try {
            val selected = ic.getSelectedText(0)
            if (!selected.isNullOrEmpty()) return true
            val adjacent = if (keyCode == KeyEvent.KEYCODE_FORWARD_DEL) {
                ic.getTextAfterCursor(1, 0)
            } else {
                ic.getTextBeforeCursor(1, 0)
            }
            adjacent == null || adjacent.isNotEmpty()
        } catch (_: Throwable) {
            true
        }
    }

    internal fun resolveKeypressRawIndex(keyCode: Int): Int {
        if (!ThemeRepository.isPerKeyHapticsEnabled() || keyCode == KEYCODE_UNSET || keyCode == 0) {
            return RAW_NORMAL
        }
        if (isDeleteKeyCode(keyCode)) {
            return RAW_DELETE
        }
        return when (keyCode) {
            KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            -10018, // IME_ACTION
            -10101, // TRIGGER_MORSE_ENTER
            KeyEvent.KEYCODE_SHIFT_LEFT,
            KeyEvent.KEYCODE_SHIFT_RIGHT,
            KeyEvent.KEYCODE_CAPS_LOCK,
            KeyEvent.KEYCODE_LANGUAGE_SWITCH,
            KeyEvent.KEYCODE_EMOJI_PICKER,
            -10000, // SWITCH_LANGUAGE
            -10004, // SWITCH_KEYBOARD
            -10011, // SWITCH_TO_NEXT_LANGUAGE
            -10012, // LOCK_SHIFT
            -10013, // UNLOCK_SHIFT
            -10022, // SHOW_SYSTEM_IME_PICKER
            -10030, // SWITCH_TO_NON_PRIME_KEYBOARD
            -10042, // LAUNCH_VOICE_IME
            -10058, // OPEN_EXTENSION
            -10059, // OPEN_EXTENSION_WITH_MAP
            -10060, // CLOSE_EXTENSION
            -10104, // SWITCH_KEYBOARD_WITH_PAYLOAD
            -10117, // SWITCH_KEYBOARD_AND_CLOSE_EXTENSION
            -10172, // CAPSLOCK
            -10197, // SWITCH_TO_NEXT_LANGUAGE_ALLOWING_OTHER_IMES
            -> RAW_FUNCTION

            in -40014..-40000 -> RAW_FUNCTION // Access points / toolbar actions

            else -> RAW_NORMAL
        }
    }

    private fun updateLastVibrateMs(pxoInstance: Any) {
        try {
            lastVibrateMsField?.setLong(pxoInstance, SystemClock.uptimeMillis())
        } catch (_: Throwable) {
        }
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

    private fun ensureSemApi(context: Context): Vibrator? {
        if (hapticInitFailed) return null
        cachedVibrator?.let { if (semApiInitialized) return it }

        synchronized(this) {
            if (hapticInitFailed) return null
            cachedVibrator?.let { if (semApiInitialized) return it }

            return try {
                val vibrator = context.getSystemService(Vibrator::class.java) ?: return null
                val supportedType = try {
                    Vibrator::class.java.getMethod("semGetSupportedVibrationType").invoke(vibrator) as? Int ?: 0
                } catch (_: Throwable) {
                    0
                }
                val type1 = supportedType == 1

                val semGetVibIdx = HapticFeedbackConstants::class.java.getMethod(
                    "semGetVibrationIndex",
                    Int::class.javaPrimitiveType,
                )
                val semMagCls = Class.forName("android.os.VibrationEffect\$SemMagnitudeType")
                val typeTouch = semMagCls.getField("TYPE_TOUCH").get(null)
                val semCreateWaveform = VibrationEffect::class.java.getMethod(
                    "semCreateWaveform",
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    semMagCls,
                )

                cachedVibrator = vibrator
                isType1 = type1
                semGetVibrationIndexMethod = semGetVibIdx
                semCreateWaveformMethod = semCreateWaveform
                semTypeTouch = typeTouch
                semApiInitialized = true
                Log.i(TAG, "Initialized Samsung haptic engine: supportedType=$supportedType, isType1=$type1")
                vibrator
            } catch (t: Throwable) {
                hapticInitFailed = true
                Log.e(TAG, "Failed initializing Samsung semCreateWaveform API", t)
                null
            }
        }
    }

    private fun getOrCreateEffect(rawIndex: Int): VibrationEffect? {
        effectCache[rawIndex]?.let { return it }
        if (failedRawIndices.contains(rawIndex)) return null

        val getIdx = semGetVibrationIndexMethod ?: return null
        val createWaveform = semCreateWaveformMethod ?: return null
        val touchType = semTypeTouch ?: return null

        return try {
            val resolvedIdx = getIdx.invoke(null, rawIndex) as Int
            val effect = createWaveform.invoke(null, resolvedIdx, -1, touchType) as VibrationEffect
            effectCache.putIfAbsent(rawIndex, effect)
            Log.i(TAG, "Cached Samsung waveform: rawIndex=$rawIndex -> semIndex=$resolvedIdx")
            effect
        } catch (t: Throwable) {
            failedRawIndices.add(rawIndex)
            Log.w(TAG, "Failed creating waveform for rawIndex=$rawIndex: ${t.message}")
            null
        }
    }

    @Suppress("DEPRECATION")
    private fun triggerSamsungHaptic(context: Context, requestedRawIndex: Int): Boolean {
        val vibrator = ensureSemApi(context) ?: return false

        // Match Honeyboard qj/i.java behavior on legacy Type-1 motors
        if (isType1 && requestedRawIndex == RAW_GESTURE_TICK) {
            return true
        }
        val effectiveIndex = if (isType1) RAW_TYPE1_TAP else requestedRawIndex
        val effect = getOrCreateEffect(effectiveIndex)
            ?: (if (effectiveIndex == RAW_DELETE) getOrCreateEffect(RAW_DELETE_FALLBACK) else null)
            ?: (if (effectiveIndex != RAW_NORMAL) getOrCreateEffect(RAW_NORMAL) else null)
            ?: return false

        handler.post {
            try {
                if (isType1) {
                    vibrator.vibrate(effect)
                } else {
                    vibrator.vibrate(effect, audioAttrs)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Samsung vibrate failed (raw=$effectiveIndex): ${t.message}")
            }
        }
        return true
    }
}
