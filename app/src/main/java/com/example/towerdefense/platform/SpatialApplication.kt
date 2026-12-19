package com.example.towerdefense.platform

import android.app.Application
import com.pico.spatial.ui.foundation.dsl.launch
import com.example.towerdefense.mainApp

class SpatialApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        launch(::mainApp)
    }
}
