package com.tether.d7100.camera

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.SystemClock
import android.view.Surface
import java.io.File

/**
 * Encodes a short synthetic H.264 clip with the platform encoder. Used ONLY by the debug demo
 * mode so the demo library has a playable movie; with a real camera the MOV is downloaded
 * straight from the camera in [CameraRepository.loadVideoFile].
 */
object DemoVideo {
    private const val W = 960
    private const val H = 540
    private const val FPS = 24
    private const val FRAMES = FPS * 3 + 1 // 3 second clip (last frame lands exactly on 3.000 s)
    private const val BITRATE = 2_400_000

    fun encode(out: File, seed: Int = 5): Boolean {
        if (out.exists() && out.length() > 0) return true
        out.parentFile?.mkdirs()
        val tmp = File(out.parentFile, out.name + ".part")
        runCatching { tmp.delete() }
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var surface: Surface? = null
        try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, W, H).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, BITRATE)
                setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec = enc
            enc.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val input = enc.createInputSurface()
            surface = input
            enc.start()
            val mux = MediaMuxer(tmp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mux
            val info = MediaCodec.BufferInfo()
            var track = -1
            var started = false

            // Returns true once the end-of-stream flag has been written (only relevant while draining EOS).
            fun drain(eos: Boolean): Boolean {
                while (true) {
                    val idx = enc.dequeueOutputBuffer(info, 10_000)
                    if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        if (eos) continue else return false
                    } else if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        if (!started) {
                            track = mux.addTrack(enc.outputFormat)
                            mux.start()
                            started = true
                        }
                    } else if (idx == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED) {
                        // deprecated, nothing to do
                    } else if (idx >= 0) {
                        val buf = enc.getOutputBuffer(idx)
                        if (buf != null && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                            info.size = 0
                        }
                        if (buf != null && info.size > 0 && started) {
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            mux.writeSampleData(track, buf, info)
                        }
                        enc.releaseOutputBuffer(idx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return true
                        return false
                    }
                }
            }

            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            // The encoder stamps surface frames with the moment lockCanvas/unlockCanvasAndPost
            // happens, so pace the loop in real time — otherwise the clip's duration collapses.
            val startMs = SystemClock.uptimeMillis()
            for (f in 0 until FRAMES) {
                val target = startMs + (f * 1000L) / FPS
                val wait = target - SystemClock.uptimeMillis()
                if (wait > 0) Thread.sleep(wait)
                val canvas = input.lockCanvas(null) ?: throw IllegalStateException("lockCanvas failed")
                drawFrame(canvas, paint, f, seed)
                input.unlockCanvasAndPost(canvas)
                drain(false)
            }
            enc.signalEndOfInputStream()
            var guard = 0
            while (!drain(true) && guard++ < 300) {
                // keep draining until the encoder emits its EOS buffer
            }
            enc.stop()
            enc.release()
            codec = null
            mux.stop()
            mux.release()
            muxer = null
            runCatching { input.release() }
            surface = null
            if (out.exists()) out.delete()
            if (!tmp.renameTo(out)) {
                tmp.copyTo(out, overwrite = true)
                tmp.delete()
            }
            return out.exists() && out.length() > 0
        } catch (_: Throwable) {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { surface?.release() }
            runCatching { tmp.delete() }
            return false
        }
    }

    private fun drawFrame(c: Canvas, p: Paint, frame: Int, seed: Int) {
        val t = frame / FRAMES.toFloat()
        val tops = intArrayOf(
            0xFF0A84FF.toInt(), 0xFFFF9F0A.toInt(), 0xFF5E5CE6.toInt(), 0xFF1D1D1F.toInt(),
            0xFFFFD60A.toInt(), 0xFF30B0C7.toInt(), 0xFFFF375F.toInt(), 0xFF34C759.toInt()
        )
        val bottoms = intArrayOf(
            0xFF30D158.toInt(), 0xFFFF375F.toInt(), 0xFF64D2FF.toInt(), 0xFF48484A.toInt(),
            0xFFFF9F0A.toInt(), 0xFF5E5CE6.toInt(), 0xFF5E5CE6.toInt(), 0xFF0071E3.toInt()
        )
        val i = ((seed % tops.size) + tops.size) % tops.size
        val a = t * Math.PI * 2
        val w = W.toFloat()
        val h = H.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val dx = (Math.cos(a) * w * 0.28).toFloat()
        val dy = (Math.sin(a) * h * 0.28).toFloat()
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(
            cx - dx, cy - dy, cx + dx + w * 0.32f, cy + dy + h * 0.32f,
            tops[i], bottoms[i], Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null

        val ox = (Math.sin(a) * w * 0.10).toFloat()
        val oy = (Math.cos(a * 1.3) * h * 0.08).toFloat()
        p.color = Color.argb(46, 255, 255, 255)
        c.drawCircle(w * 0.74f + ox, h * 0.32f + oy, w * 0.20f, p)
        p.color = Color.argb(30, 0, 0, 0)
        c.drawCircle(w * 0.22f - ox * 0.6f, h * 0.82f - oy * 0.5f, w * 0.30f, p)

        val pulse = 1f + 0.10f * Math.sin(a * 4).toFloat()
        p.style = Paint.Style.STROKE
        p.strokeWidth = w * 0.008f
        p.color = Color.argb(170, 255, 255, 255)
        c.drawCircle(w * 0.74f + ox, h * 0.32f + oy, w * 0.11f * pulse, p)
        p.style = Paint.Style.FILL
        p.color = Color.argb(235, 255, 255, 255)
        c.drawCircle(w * 0.74f + ox, h * 0.32f + oy, w * 0.028f * pulse, p)

        // a soft travelling light band so the motion is obvious even on a still frame
        val sweep = ((t * 1.5f) % 1f) * (w + 260f) - 130f
        p.shader = LinearGradient(
            sweep, 0f, sweep + 180f, 0f,
            intArrayOf(Color.argb(0, 255, 255, 255), Color.argb(42, 255, 255, 255), Color.argb(0, 255, 255, 255)),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null
    }
}
