package com.tether.d7100

import android.app.Application
import com.tether.d7100.camera.CameraRepository

class TetherApp : Application() {
    lateinit var repository: CameraRepository
        private set

    override fun onCreate() {
        super.onCreate()
        repository = CameraRepository(this)
    }
}
