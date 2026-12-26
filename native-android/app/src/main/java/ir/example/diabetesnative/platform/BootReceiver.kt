package ir.example.diabetesnative.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import ir.example.diabetesnative.data.AppDatabase
import ir.example.diabetesnative.data.BackupMigration
import ir.example.diabetesnative.data.EntryMapper
import ir.example.diabetesnative.domain.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Restores all scheduled alarms after device reboot, app install-over update, timezone/clock change,
 * or exact-alarm permission grant.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                AlarmScheduler.createChannels(context)
                val db = AppDatabase.getInstance(context)
                val latest = db.settingsHistoryDao().getLatest()
                val settings = latest?.let {
                    try {
                        BackupMigration.json.decodeFromString(AppSettings.serializer(), it.settingsJson)
                    } catch (_: Exception) {
                        AppSettings()
                    }
                } ?: AppSettings()
                val entries = db.entryDao().getAllActive().map { EntryMapper.toDomain(it) }
                AlarmScheduler.scheduleAll(context, settings, entries)
                SyncWorker.schedulePeriodic(context)
            } finally {
                pending.finish()
            }
        }
    }
}
