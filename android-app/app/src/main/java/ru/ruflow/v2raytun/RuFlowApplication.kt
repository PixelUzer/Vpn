package ru.ruflow.v2raytun

import android.app.Application
import ru.ruflow.v2raytun.core.DiagnosticLogger

class RuFlowApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        DiagnosticLogger.init(this)
    }
}
