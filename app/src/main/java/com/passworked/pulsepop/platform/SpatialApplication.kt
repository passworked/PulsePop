package com.passworked.pulsepop.platform

import android.app.Application
import com.pico.spatial.ui.foundation.dsl.launch
import com.passworked.pulsepop.mainApp

class SpatialApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        launch(::mainApp)
    }
}
