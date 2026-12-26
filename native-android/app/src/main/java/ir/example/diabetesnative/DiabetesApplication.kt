package ir.example.diabetesnative

import android.app.Application
import ir.example.diabetesnative.platform.AlarmScheduler
import ir.example.diabetesnative.platform.SyncWorker

class DiabetesApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AlarmScheduler.createChannels(this)
        SyncWorker.schedulePeriodic(this)
    }
}
