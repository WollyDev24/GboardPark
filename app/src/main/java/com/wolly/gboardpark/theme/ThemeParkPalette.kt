package com.wolly.gboardpark.theme

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

data class ThemeParkPalette(
    val isOpenThemeInstalled: Boolean,
    val overlayTag: String,
    val fingerprint: String,
    val useColorNormalKeyBg: Boolean,
    val useColorNumberKeyBg: Boolean,
    val useColorFunctionKeyBg: Boolean,
    val useColorPressedKeyBg: Boolean,
    val lightColors: Map<String, Int>,
    val darkColors: Map<String, Int>,
    val normalKeyLight: ByteArray?,
    val normalKeyDark: ByteArray?,
    val numberKeyLight: ByteArray?,
    val numberKeyDark: ByteArray?,
    val functionKeyLight: ByteArray?,
    val functionKeyDark: ByteArray?,
) {
    fun colorsFor(isDark: Boolean): Map<String, Int> = if (isDark) darkColors else lightColors

    fun color(isDark: Boolean, key: String, fallback: Int): Int {
        return colorsFor(isDark)[key] ?: fallback
    }

    fun hasKeycapNinePatches(): Boolean {
        return normalKeyLight != null || normalKeyDark != null ||
            functionKeyLight != null || functionKeyDark != null
    }

    fun toBytes(): ByteArray {
        val baos = ByteArrayOutputStream(32768)
        DataOutputStream(baos).use { out ->
            out.writeInt(MAGIC)
            out.writeInt(VERSION)
            out.writeBoolean(isOpenThemeInstalled)
            out.writeUTF(overlayTag)
            out.writeUTF(fingerprint)
            out.writeBoolean(useColorNormalKeyBg)
            out.writeBoolean(useColorNumberKeyBg)
            out.writeBoolean(useColorFunctionKeyBg)
            out.writeBoolean(useColorPressedKeyBg)
            writeColorMap(out, lightColors)
            writeColorMap(out, darkColors)
            writeBlob(out, normalKeyLight)
            writeBlob(out, normalKeyDark)
            writeBlob(out, numberKeyLight)
            writeBlob(out, numberKeyDark)
            writeBlob(out, functionKeyLight)
            writeBlob(out, functionKeyDark)
        }
        return baos.toByteArray()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ThemeParkPalette) return false
        return fingerprint == other.fingerprint && isOpenThemeInstalled == other.isOpenThemeInstalled
    }

    override fun hashCode(): Int = fingerprint.hashCode() * 31 + isOpenThemeInstalled.hashCode()

    companion object {
        private const val MAGIC = 0x4742504B // "GBPK"
        private const val VERSION = 1

        private fun writeColorMap(out: DataOutputStream, map: Map<String, Int>) {
            out.writeInt(map.size)
            for ((k, v) in map) {
                out.writeUTF(k)
                out.writeInt(v)
            }
        }

        private fun readColorMap(inp: DataInputStream): Map<String, Int> {
            val count = inp.readInt().coerceIn(0, 512)
            val map = LinkedHashMap<String, Int>(count)
            repeat(count) {
                val k = inp.readUTF()
                val v = inp.readInt()
                map[k] = v
            }
            return map
        }

        private fun writeBlob(out: DataOutputStream, bytes: ByteArray?) {
            if (bytes == null) {
                out.writeInt(-1)
            } else {
                out.writeInt(bytes.size)
                out.write(bytes)
            }
        }

        private fun readBlob(inp: DataInputStream): ByteArray? {
            val len = inp.readInt()
            if (len < 0) return null
            if (len > 4 * 1024 * 1024) throw IllegalStateException("Blob too large: $len")
            val buf = ByteArray(len)
            inp.readFully(buf)
            return buf
        }

        fun fromBytes(bytes: ByteArray): ThemeParkPalette? {
            return try {
                DataInputStream(ByteArrayInputStream(bytes)).use { inp ->
                    if (inp.readInt() != MAGIC) return null
                    if (inp.readInt() != VERSION) return null
                    ThemeParkPalette(
                        isOpenThemeInstalled = inp.readBoolean(),
                        overlayTag = inp.readUTF(),
                        fingerprint = inp.readUTF(),
                        useColorNormalKeyBg = inp.readBoolean(),
                        useColorNumberKeyBg = inp.readBoolean(),
                        useColorFunctionKeyBg = inp.readBoolean(),
                        useColorPressedKeyBg = inp.readBoolean(),
                        lightColors = readColorMap(inp),
                        darkColors = readColorMap(inp),
                        normalKeyLight = readBlob(inp),
                        normalKeyDark = readBlob(inp),
                        numberKeyLight = readBlob(inp),
                        numberKeyDark = readBlob(inp),
                        functionKeyLight = readBlob(inp),
                        functionKeyDark = readBlob(inp),
                    )
                }
            } catch (_: Throwable) {
                null
            }
        }
    }
}
