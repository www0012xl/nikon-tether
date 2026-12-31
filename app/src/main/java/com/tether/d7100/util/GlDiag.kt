package com.tether.d7100.util

/**
 * Tiny bridge between the 3D GL view and the app operation log: the GL view reports session
 * lifecycle events (surface created / context ready / destroyed / failures) and its current
 * frame counters here so every log line's state snapshot can tell whether the 3D stage is
 * alive (`gl=1080x420f12` = session 1080x420, 12 frames drawn) or dead (`gl=off`), and why.
 */
object GlDiag {
    /** Set once by the UI layer; forwards messages into CameraRepository's in-app log. */
    @Volatile var log: ((String) -> Unit)? = null

    @Volatile var active: Boolean = false
    @Volatile var width: Int = 0
    @Volatile var height: Int = 0
    @Volatile var frames: Int = 0
    @Volatile var sessions: Int = 0
    @Volatile var failures: Int = 0
    @Volatile var lastError: String? = null

    fun describe(): String {
        val base = if (active) "${width}x${height}f$frames#s$sessions" else "off#s$sessions"
        val err = lastError?.let { "!$it" } ?: ""
        return base + err
    }
}
