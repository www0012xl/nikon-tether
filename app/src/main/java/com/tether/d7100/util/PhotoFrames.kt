package com.tether.d7100.util

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.min

/** Frame-watermark styles (kept from the photo-frame references the user picked). */
enum class FrameStyle(val label: String) {
    BLUR("模糊背景"),
    WHITE_BAR("白底信息栏"),
    BLACK_BAR("黑底信息栏")
}

/** User-editable text lines drawn by the frame watermark. */
data class FrameSpec(
    val style: FrameStyle = FrameStyle.BLUR,
    val brand: String = "NIKON",
    val model: String = "D7100",
    val params: String = "",
    val date: String = ""
)

/**
 * Draws the photo into a framed "photo frame / watermark" layout on a new bitmap:
 *  - BLUR: the photo itself is blown up, blurred and dimmed as the backdrop; a rounded photo
 *    with a soft shadow sits on top and brand/model + date are centred below it in white.
 *  - WHITE_BAR / BLACK_BAR: the photo on top plus an info bar below (bold brand + model on the
 *    left, exposure parameters + date right aligned).
 */
object PhotoFrames {

    fun render(photo: Bitmap, spec: FrameSpec): Bitmap =
        when (spec.style) {
            FrameStyle.BLUR -> renderBlur(photo, spec)
            FrameStyle.WHITE_BAR -> renderBar(photo, spec, dark = false)
            FrameStyle.BLACK_BAR -> renderBar(photo, spec, dark = true)
        }

    private fun sans(bold: Boolean): Typeface =
        Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)

    private fun renderBlur(photo: Bitmap, spec: FrameSpec): Bitmap {
        val w = photo.width.toFloat()
        val h = photo.height.toFloat()
        val out = Bitmap.createBitmap(photo.width, photo.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        // ---- blurred, slightly zoomed background from a tiny copy of the photo
        val target = 180f
        val thumbs = if (w >= h) {
            intArrayOf(target.toInt(), (target * h / w).toInt().coerceAtLeast(24))
        } else {
            intArrayOf((target * w / h).toInt().coerceAtLeast(24), target.toInt())
        }
        val tw = thumbs[0]
        val th = thumbs[1]
        val tiny = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
        Canvas(tiny).drawBitmap(photo, null, RectF(0f, 0f, tw.toFloat(), th.toFloat()), imagePaint)
        val px = IntArray(tw * th)
        tiny.getPixels(px, 0, tw, 0, 0, tw, th)
        val blurred = StackBlur.blur(px, tw, th, (tw / 14).coerceIn(2, 14))
        tiny.setPixels(blurred, 0, tw, 0, 0, tw, th)
        val crop = if (tw.toFloat() / th > w / h) {
            val cw = (th * w / h).toInt()
            Rect((tw - cw) / 2, 0, (tw - cw) / 2 + cw, th)
        } else {
            val ch = (tw * h / w).toInt()
            Rect(0, (th - ch) / 2, tw, (th - ch) / 2 + ch)
        }
        canvas.drawBitmap(tiny, crop, RectF(0f, 0f, w, h), imagePaint)
        tiny.recycle()
        canvas.drawColor(0x52000000) // dim so the white caption stays readable

        // ---- foreground photo: rounded, soft shadow, leaves a caption strip below
        val marginX = w * 0.075f
        val top = h * 0.05f
        val capH = h * 0.155f
        val availW = w - marginX * 2
        val availH = h - top - capH
        val scale = min(availW / photo.width.toFloat(), availH / photo.height.toFloat())
        val fw = photo.width * scale
        val fh = photo.height * scale
        val left = (w - fw) / 2f
        val boxTop = top + (availH - fh) / 2f
        val radius = fw * 0.035f

        val shadow = Paint(Paint.ANTI_ALIAS_FLAG)
        shadow.color = 0xFF000000.toInt()
        for (i in 1..4) {
            val grow = fw * 0.008f * i
            shadow.alpha = 26 - i * 5
            canvas.drawRoundRect(
                RectF(left - grow, boxTop - grow + fh * 0.015f, left + fw + grow, boxTop + fh + grow + fh * 0.015f),
                radius + grow, radius + grow, shadow
            )
        }
        val clip = Path().apply {
            addRoundRect(RectF(left, boxTop, left + fw, boxTop + fh), radius, radius, Path.Direction.CW)
        }
        canvas.save()
        canvas.clipPath(clip)
        canvas.drawBitmap(photo, null, RectF(left, boxTop, left + fw, boxTop + fh), imagePaint)
        canvas.restore()

        // ---- captions: "BRAND MODEL" (bold, letter-spaced) then the date line
        val cx = w / 2f
        val title = listOf(spec.brand.trim(), spec.model.trim()).filter { it.isNotEmpty() }.joinToString(" ")
        val pTitle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textAlign = Paint.Align.CENTER
            textSize = w * 0.040f
            typeface = sans(bold = true)
            letterSpacing = 0.08f
        }
        val pSub = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xD9FFFFFF.toInt()
            textAlign = Paint.Align.CENTER
            textSize = w * 0.022f
            typeface = sans(bold = false)
            letterSpacing = 0.04f
        }
        val titleY = h * 0.918f
        if (title.isNotEmpty()) canvas.drawText(title, cx, titleY, pTitle)
        if (spec.date.isNotBlank()) {
            canvas.drawText(spec.date, cx, titleY + h * 0.042f, pSub)
        }
        return out
    }

    private fun renderBar(photo: Bitmap, spec: FrameSpec, dark: Boolean): Bitmap {
        val w = photo.width.toFloat()
        val h = photo.height.toFloat()
        val barH = (w * 0.17f).coerceAtLeast(h * 0.115f)
        val out = Bitmap.createBitmap(photo.width, photo.height + barH.toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(if (dark) 0xFF101012.toInt() else 0xFFF7F7F5.toInt())
        canvas.drawBitmap(photo, 0f, 0f, null)

        val fg = if (dark) 0xFFFFFFFF.toInt() else 0xFF151517.toInt()
        val sub = if (dark) 0xFF9C9CA4.toInt() else 0xFF85858D.toInt()
        val pad = w * 0.036f
        val top = h

        // left column: bold brand, smaller model below
        val pBrand = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fg
            textSize = barH * 0.255f
            typeface = sans(bold = true)
        }
        val pModel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = sub
            textSize = barH * 0.15f
            typeface = sans(bold = false)
        }
        val brand = spec.brand.trim()
        canvas.drawText(brand, pad, top + barH * 0.44f, pBrand)
        val model = spec.model.trim()
        // the model line starts under the brand (or alongside if the brand is empty)
        if (model.isNotEmpty()) canvas.drawText(model, pad, top + barH * 0.74f, pModel)

        // right column: parameters and date, right aligned
        val pParams = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fg
            textSize = barH * 0.17f
            textAlign = Paint.Align.RIGHT
            typeface = sans(bold = true)
        }
        val pDate = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = sub
            textSize = barH * 0.135f
            textAlign = Paint.Align.RIGHT
            typeface = sans(bold = false)
        }
        if (spec.params.isNotBlank()) canvas.drawText(spec.params.trim(), w - pad, top + barH * 0.40f, pParams)
        if (spec.date.isNotBlank()) canvas.drawText(spec.date.trim(), w - pad, top + barH * 0.74f, pDate)
        return out
    }

    /** "2026-12-30 10:54:17" from a PTP 14-digit capture date, or blank when unusable. */
    fun formatCaptureDate(raw: String): String {
        val d = raw.filter(Char::isDigit)
        return when {
            d.length >= 14 -> "${d.substring(0, 4)}-${d.substring(4, 6)}-${d.substring(6, 8)} ${d.substring(8, 10)}:${d.substring(10, 12)}:${d.substring(12, 14)}"
            d.length >= 8 -> "${d.substring(0, 4)}-${d.substring(4, 6)}-${d.substring(6, 8)}"
            else -> ""
        }
    }
}
