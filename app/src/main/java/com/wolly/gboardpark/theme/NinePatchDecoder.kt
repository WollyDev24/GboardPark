package com.wolly.gboardpark.theme

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlendMode
import android.graphics.BlendModeColorFilter
import android.graphics.NinePatch
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableWrapper
import android.graphics.drawable.NinePatchDrawable
import android.graphics.drawable.StateListDrawable
import android.util.DisplayMetrics
import android.util.Log
import android.util.StateSet
import kotlin.math.roundToInt

object NinePatchDecoder {
    private const val TAG = "GboardPark"
    private val PNG_SIGNATURE = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    )

    data class DecodedKeycap(
        val bitmap: Bitmap,
        val npTcChunk: ByteArray,
        val opticalInsets: Rect,
    ) {
        fun createStateListDrawable(
            resources: Resources,
            pressedColor: Int,
            baseInset: Rect,
            opticalScale: Float,
        ): Drawable {
            val normalDrawable = NinePatchDrawable(resources, bitmap, npTcChunk, Rect(), null)
            val pressedDrawable = NinePatchDrawable(resources, bitmap, npTcChunk, Rect(), null).apply {
                colorFilter = BlendModeColorFilter(pressedColor, BlendMode.SRC_ATOP)
            }

            val states = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), pressedDrawable)
                addState(StateSet.WILD_CARD, normalDrawable)
            }

            val optL = (opticalInsets.left * opticalScale).roundToInt()
            val optT = (opticalInsets.top * opticalScale).roundToInt()
            val optR = (opticalInsets.right * opticalScale).roundToInt()
            val optB = (opticalInsets.bottom * opticalScale).roundToInt()

            return OpticalInsetDrawable(
                wrapped = states,
                insetLeft = baseInset.left - optL,
                insetTop = baseInset.top - optT,
                insetRight = baseInset.right - optR,
                insetBottom = baseInset.bottom - optB,
                contentPadding = Rect(baseInset),
            )
        }
    }

    class OpticalInsetDrawable(
        wrapped: Drawable,
        private val insetLeft: Int,
        private val insetTop: Int,
        private val insetRight: Int,
        private val insetBottom: Int,
        private val contentPadding: Rect,
    ) : DrawableWrapper(wrapped) {

        override fun onBoundsChange(bounds: Rect) {
            val l = bounds.left + insetLeft
            val t = bounds.top + insetTop
            val r = bounds.right - insetRight
            val b = bounds.bottom - insetBottom
            if (l < r && t < b) {
                drawable?.setBounds(l, t, r, b)
            } else {
                drawable?.setBounds(bounds)
            }
        }

        override fun getPadding(padding: Rect): Boolean {
            padding.set(contentPadding)
            return (contentPadding.left or contentPadding.top or contentPadding.right or contentPadding.bottom) != 0
        }
    }

    fun decode(pngBytes: ByteArray?): DecodedKeycap? {
        if (pngBytes == null || pngBytes.size < 33) return null
        for (i in PNG_SIGNATURE.indices) {
            if (pngBytes[i] != PNG_SIGNATURE[i]) return null
        }

        var npTc: ByteArray? = null
        val opticalInsets = Rect()

        var pos = 8
        while (pos + 12 <= pngBytes.size) {
            val len = readIntBE(pngBytes, pos)
            if (len < 0 || pos + 12 + len > pngBytes.size) break
            val type = String(pngBytes, pos + 4, 4, Charsets.US_ASCII)
            val dataStart = pos + 8
            if (type == "npTc") {
                npTc = pngBytes.copyOfRange(dataStart, dataStart + len)
            } else if (type == "npOl" && len >= 16) {
                opticalInsets.set(
                    readIntLE(pngBytes, dataStart),
                    readIntLE(pngBytes, dataStart + 4),
                    readIntLE(pngBytes, dataStart + 8),
                    readIntLE(pngBytes, dataStart + 12),
                )
            } else if (type == "IEND") {
                break
            }
            pos += 12 + len
        }

        val opts = BitmapFactory.Options().apply {
            inScaled = false
            inDensity = DisplayMetrics.DENSITY_XXHIGH
            inTargetDensity = DisplayMetrics.DENSITY_XXHIGH
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size, opts) ?: return null
        bitmap.density = DisplayMetrics.DENSITY_XXHIGH

        val bmChunk = bitmap.ninePatchChunk
        val chunkSource: String
        val chunk: ByteArray
        if (bmChunk != null && NinePatch.isNinePatchChunk(bmChunk)) {
            chunk = bmChunk
            chunkSource = "bitmap"
        } else if (npTc != null) {
            chunk = deserializeNpTcToLittleEndian(npTc)
            chunkSource = "fallback"
        } else {
            return null
        }

        if (!NinePatch.isNinePatchChunk(chunk)) return null

        val xDiv0 = if (chunk.size >= 36) readIntLE(chunk, 32) else -1
        val xDiv1 = if (chunk.size >= 40) readIntLE(chunk, 36) else -1
        Log.i(
            TAG,
            "Decoded 9-patch: src=$chunkSource size=${bitmap.width}x${bitmap.height} " +
                "density=${bitmap.density} optical=$opticalInsets xDivs=($xDiv0,$xDiv1)",
        )
        return DecodedKeycap(bitmap = bitmap, npTcChunk = chunk, opticalInsets = opticalInsets)
    }

    /**
     * Converts a raw Big-Endian PNG `npTc` chunk into host Little-Endian `Res_png_9patch` bytes
     * expected by `NinePatch` JNI if `Bitmap.ninePatchChunk` wasn't populated.
     */
    private fun deserializeNpTcToLittleEndian(raw: ByteArray): ByteArray {
        val out = raw.copyOf()
        if (out.size < 32) return out
        out[0] = 1 // wasDeserialized = true
        val numX = out[1].toInt() and 0xFF
        val numY = out[2].toInt() and 0xFF
        val numColors = out[3].toInt() and 0xFF
        val numInts = 7 + numX + numY + numColors // 4 padding + 3 offsets? offsets start at 4
        // Convert BE int32s starting at byte offset 12 (padding) and divs/colors at 32..
        // Leave bytes 4..11 (offsets) as 32, 32+4*numX, 32+4*(numX+numY) in LE
        writeIntLE(out, 4, 32)
        writeIntLE(out, 8, 32 + 4 * numX)
        writeIntLE(out, 28, 32 + 4 * (numX + numY))
        var off = 12
        while (off < 28 && off + 4 <= out.size) {
            writeIntLE(out, off, readIntBE(raw, off))
            off += 4
        }
        off = 32
        val total = minOf(out.size - 3, 32 + 4 * (numX + numY + numColors))
        while (off < total) {
            writeIntLE(out, off, readIntBE(raw, off))
            off += 4
        }
        return out
    }

    private fun writeIntLE(b: ByteArray, o: Int, v: Int) {
        b[o] = (v and 0xFF).toByte()
        b[o + 1] = ((v ushr 8) and 0xFF).toByte()
        b[o + 2] = ((v ushr 16) and 0xFF).toByte()
        b[o + 3] = ((v ushr 24) and 0xFF).toByte()
    }

    private fun readIntBE(b: ByteArray, o: Int): Int {
        return ((b[o].toInt() and 0xFF) shl 24) or
            ((b[o + 1].toInt() and 0xFF) shl 16) or
            ((b[o + 2].toInt() and 0xFF) shl 8) or
            (b[o + 3].toInt() and 0xFF)
    }

    private fun readIntLE(b: ByteArray, o: Int): Int {
        return (b[o].toInt() and 0xFF) or
            ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or
            ((b[o + 3].toInt() and 0xFF) shl 24)
    }
}
