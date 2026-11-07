package com.keypod.rockbox

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.util.SparseArray

/** What the skin draws text with: a Rockbox font or the system stand-in. */
interface SkinFont {
    val height: Int
    fun width(text: String): Float
    fun draw(c: Canvas, text: String, x: Float, y: Float, color: Int): Float
}

/** The system font sized to a line [height], for fonts a theme names but doesn't ship. */
class SysFont(override val height: Int) : SkinFont {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT; textSize = height * 0.8f }
    override fun width(text: String) = p.measureText(text)
    override fun draw(c: Canvas, text: String, x: Float, y: Float, color: Int): Float {
        p.color = color
        c.drawText(text, x, y + height * 0.78f, p)
        return p.measureText(text)
    }
}

/**
 * A Rockbox bitmap font (.fnt, "RB12"), after firmware/font.c. Glyphs are cut out on first use
 * and drawn as alpha masks, so the canvas scale keeps them pixel-sharp. Characters the font
 * doesn't have (Chinese in a Latin font, emoji) fall back to the system font at the same height.
 */
class RbFont private constructor(
    private val data: ByteArray,
    val maxWidth: Int,
    override val height: Int,
    val ascent: Int,
    private val depth: Int,
    private val firstChar: Int,
    private val defaultChar: Int,
    private val size: Int,
    private val bitsSize: Int,
    private val offsets: IntArray?,
    private val widthAt: Int,
) : SkinFont {
    private val glyphs = SparseArray<Bitmap?>()
    private val paint = Paint().apply { isFilterBitmap = false }
    private val fallback = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT
        textSize = height * 0.8f
    }

    private fun index(c: Int): Int {
        if (c < firstChar || c >= firstChar + size) return -1
        val idx = c - firstChar
        if (offsets != null && idx >= offsets.size) return -1
        // fonts converted with gaps point missing characters at the default glyph
        if (c != defaultChar && offsets != null && defaultChar in firstChar until firstChar + size &&
            offsets[idx] == offsets[defaultChar - firstChar] && width(idx) == width(defaultChar - firstChar)) return -1
        return idx
    }

    private fun width(idx: Int) = if (widthAt >= 0) data[widthAt + idx].toInt() and 0xFF else maxWidth

    private fun glyphBytes(w: Int): Int {
        val r = if (depth != 0) (height * w + 1) / 2 else w * ((height + 7) / 8)
        return (r + 1) and 1.inv()
    }

    fun charWidth(c: Int): Float {
        val idx = index(c)
        return if (idx < 0) fallback.measureText(String(Character.toChars(c))) else width(idx).toFloat()
    }

    override fun width(text: String): Float {
        var w = 0f
        var k = 0
        while (k < text.length) {
            val c = text.codePointAt(k)
            w += charWidth(c)
            k += Character.charCount(c)
        }
        return w
    }

    private fun glyph(idx: Int): Bitmap? {
        val i = glyphs.indexOfKey(idx)
        if (i >= 0) return glyphs.valueAt(i)
        val w = width(idx)
        val b = if (w == 0) null else runCatching {
            val start = 36 + (offsets?.get(idx) ?: (idx * glyphBytes(maxWidth)))
            val px = ByteArray(w * height)
            if (depth == 0) {
                // vertical stripes of 8 rows, one byte per column, low bit on top
                for (x in 0 until w) for (y in 0 until height) {
                    val byte = data[start + (y / 8) * w + x].toInt()
                    if (byte shr (y % 8) and 1 == 1) px[y * w + x] = 0xFF.toByte()
                }
            } else {
                // 4-bit anti-aliased rows, low nibble first; 0 is opaque, 15 transparent
                for (p in 0 until w * height) {
                    val byte = data[start + p / 2].toInt()
                    val v = if (p % 2 == 0) byte and 0xF else (byte shr 4) and 0xF
                    px[p] = ((15 - v) * 17).toByte()
                }
            }
            Bitmap.createBitmap(w, height, Bitmap.Config.ALPHA_8).apply { copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(px)) }
        }.getOrNull()
        glyphs.put(idx, b)
        return b
    }

    override fun draw(c: Canvas, text: String, x: Float, y: Float, color: Int): Float {
        paint.color = color
        fallback.color = color
        var cx = x
        var k = 0
        while (k < text.length) {
            val ch = text.codePointAt(k)
            k += Character.charCount(ch)
            val idx = index(ch)
            if (idx < 0) {
                val str = String(Character.toChars(ch))
                c.drawText(str, cx, y + height * 0.8f, fallback)
                cx += fallback.measureText(str)
            } else {
                glyph(idx)?.let { c.drawBitmap(it, cx, y, paint) }
                cx += width(idx)
            }
        }
        return cx - x
    }

    companion object {
        private fun u16(b: ByteArray, o: Int) = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)
        private fun u32(b: ByteArray, o: Int) = u16(b, o) or (u16(b, o + 2) shl 16)

        fun load(data: ByteArray): RbFont {
            require(data.size >= 36 && String(data, 0, 4, Charsets.US_ASCII) == "RB12") { "not a Rockbox font" }
            val maxWidth = u16(data, 4); val height = u16(data, 6); val ascent = u16(data, 8); val depth = u16(data, 10)
            val first = u32(data, 12); val def = u32(data, 16); val size = u32(data, 20)
            val bitsSize = u32(data, 24); val nOffset = u32(data, 28); val nWidth = u32(data, 32)
            require(height in 1..255 && size in 0..0x110000) { "broken font" }
            var pos = 36 + bitsSize
            val long = bitsSize >= 0xFFDB
            pos = if (long) (pos + 3) and 3.inv() else (pos + 1) and 1.inv()
            val offsets = if (nOffset > 0) IntArray(nOffset) { k ->
                if (long) u32(data, pos + k * 4) else u16(data, pos + k * 2)
            } else null
            if (nOffset > 0) pos += nOffset * if (long) 4 else 2
            val widthAt = if (nWidth > 0) pos else -1
            require(widthAt < 0 || widthAt + nWidth <= data.size) { "broken font" }
            return RbFont(data, maxWidth, height, ascent, depth, first, def, size, bitsSize, offsets, widthAt)
        }
    }
}
