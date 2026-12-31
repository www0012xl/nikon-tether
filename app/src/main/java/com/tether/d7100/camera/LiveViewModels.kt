package com.tether.d7100.camera

import androidx.compose.ui.graphics.ImageBitmap

enum class LiveViewPhase { OFF, STARTING, STREAMING, ERROR }

/**
 * State of the Nikon live-view stream (0x9201 StartLiveView / 0x9203 GetLiveViewImg / 0x9202
 * EndLiveView). [frame] is the latest decoded frame; [fps] is a smoothed measured rate.
 */
data class LiveViewState(
    val phase: LiveViewPhase = LiveViewPhase.OFF,
    val frame: ImageBitmap? = null,
    val frameWidth: Int = 0,
    val frameHeight: Int = 0,
    val fps: Float = 0f,
    val frames: Int = 0,
    val focusing: Boolean = false,
    val focusMessage: String? = null,
    val error: String? = null,
    val detail: String? = null
)

/**
 * State of in-camera movie recording started from the live view screen (Nikon 0x920A / 0x920B).
 * [startedAt] is elapsedRealtime so the UI can tick the REC timer locally.
 */
data class RecordingState(
    val active: Boolean = false,
    val busy: Boolean = false,
    val startedAt: Long = 0L,
    val resultText: String? = null,
    val resultOk: Boolean = true
)
