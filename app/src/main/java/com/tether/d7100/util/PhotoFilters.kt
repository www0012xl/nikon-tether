package com.tether.d7100.util

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix as ComposeColorMatrix

/**
 * Look presets approximated with 4x5 colour matrices (channels in 0..255 units).
 * The Nikon Picture Control names (标准 / 自然 / 鲜艳 / 单色 / 人像 / 风景 / 平面) are look-alike
 * approximations — the camera's own Picture Control profiles are not exposed over PTP.
 */
data class FilterPreset(
    val id: String,
    val label: String,
    val saturation: Float = 1f,
    val contrast: Float = 1f,
    val brightness: Float = 0f,
    /** Negative = cooler, positive = warmer. */
    val warmth: Float = 0f,
    /** Lifts blacks a little for a softer, film-like look (0..1). */
    val fade: Float = 0f,
    val monochrome: Boolean = false
)

/** A selected preset plus the manual adjustments below the preset row (each -1..1). */
data class FilterSpec(
    val preset: FilterPreset = ORIGINAL,
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f
) {
    val isIdentity: Boolean
        get() = preset.id == ORIGINAL.id && brightness == 0f && contrast == 0f && saturation == 0f

    companion object {
        val ORIGINAL = FilterPreset(id = "original", label = "原图")
    }
}

object PhotoFilters {

    val presets: List<FilterPreset> = listOf(
        FilterSpec.ORIGINAL,
        FilterPreset("standard", "标准", saturation = 1.06f, contrast = 1.05f),
        FilterPreset("vivid", "鲜艳", saturation = 1.30f, contrast = 1.12f),
        FilterPreset("neutral", "自然", saturation = 0.94f, contrast = 1.0f),
        FilterPreset("portrait", "人像", saturation = 1.04f, contrast = 0.96f, brightness = 0.015f, warmth = 0.05f),
        FilterPreset("landscape", "风景", saturation = 1.22f, contrast = 1.08f, warmth = -0.04f),
        FilterPreset("flat", "平面", saturation = 0.88f, contrast = 0.84f, fade = 0.09f),
        FilterPreset("mono", "单色", saturation = 0f, contrast = 1.08f, monochrome = true),
        FilterPreset("monoHC", "黑白", saturation = 0f, contrast = 1.28f, monochrome = true),
        FilterPreset("film", "胶片", saturation = 0.84f, contrast = 0.94f, warmth = 0.05f, fade = 0.06f),
        FilterPreset("warm", "暖调", saturation = 1.05f, warmth = 0.12f),
        FilterPreset("cool", "冷调", saturation = 1.03f, warmth = -0.12f),
        FilterPreset("sepia", "暖黑白", saturation = 0f, contrast = 1.02f, warmth = 0.24f, fade = 0.03f, monochrome = true),
        FilterPreset("monoFilm", "黑白胶片", saturation = 0f, contrast = 1.10f, fade = 0.07f, monochrome = true),
        FilterPreset("cyanFilm", "青胶片", saturation = 0.92f, contrast = 1.06f, warmth = -0.08f, fade = 0.05f),
        FilterPreset("cinema", "电影", saturation = 0.86f, contrast = 1.15f, warmth = 0.05f, fade = 0.08f),
        FilterPreset("sunset", "暮色", saturation = 1.10f, contrast = 1.04f, warmth = 0.20f, brightness = -0.01f)
    )

    /** 4x5 row-major matrix (offsets in 0..255) for [spec]. Pure float math, unit tested. */
    fun matrixOf(spec: FilterSpec): FloatArray {
        val p = spec.preset
        val sat = (if (p.monochrome) 0f else p.saturation + spec.saturation * 0.9f).coerceAtLeast(0f)
        val contrast = (p.contrast + spec.contrast * 0.8f).coerceAtLeast(0.2f)
        val brightness = p.brightness + spec.brightness * 0.30f
        val warmth = p.warmth

        // saturation (luma-preserving)
        val lr = 0.213f * (1f - sat)
        val lg = 0.715f * (1f - sat)
        val lb = 0.072f * (1f - sat)
        val mSat = floatArrayOf(
            lr + sat, lg, lb, 0f, 0f,
            lr, lg + sat, lb, 0f, 0f,
            lr, lg, lb + sat, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        )

        // contrast around mid grey + brightness + black lift
        val offset = 128f * (1f - contrast) + brightness * 255f + p.fade * 128f
        val mTone = floatArrayOf(
            contrast, 0f, 0f, 0f, offset,
            0f, contrast, 0f, 0f, offset,
            0f, 0f, contrast, 0f, offset,
            0f, 0f, 0f, 1f, 0f
        )

        // white balance (warmth): red up / blue down
        val wr = 1f + 0.14f * warmth
        val wb = 1f - 0.14f * warmth
        val mWarm = floatArrayOf(
            wr, 0f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f, 0f,
            0f, 0f, wb, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        )
        return mul(mWarm, mul(mTone, mSat))
    }

    /** Composes two 4x5 row-major matrices: returns a ∘ b (b applied first). */
    internal fun mul(a: FloatArray, b: FloatArray): FloatArray {
        val r = FloatArray(20)
        for (i in 0 until 4) {
            for (j in 0 until 4) {
                var s = 0f
                for (k in 0 until 4) s += a[i * 5 + k] * b[k * 5 + j]
                r[i * 5 + j] = s
            }
            var s = a[i * 5 + 4]
            for (k in 0 until 4) s += a[i * 5 + k] * b[k * 5 + 4]
            r[i * 5 + 4] = s
        }
        return r
    }

    /** Compose colour filter for live preview; null for the untouched original. */
    fun toColorFilter(spec: FilterSpec): ColorFilter? =
        if (spec.isIdentity) null else ColorFilter.colorMatrix(ComposeColorMatrix(matrixOf(spec)))

    /** Bakes the look into a new ARGB bitmap of the same size (used for "save a filtered copy"). */
    fun render(src: Bitmap, spec: FilterSpec): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        paint.colorFilter = ColorMatrixColorFilter(ColorMatrix(matrixOf(spec)))
        canvas.drawBitmap(src, 0f, 0f, paint)
        return out
    }
}
