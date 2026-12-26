package ir.example.diabetesnative.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import ir.example.diabetesnative.data.AppDatabase
import ir.example.diabetesnative.data.EntryMapper
import ir.example.diabetesnative.data.PreferencesStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    AlarmScheduler.ACTION_ALARM_FIRE -> {
                        val id = intent.getStringExtra(AlarmScheduler.EXTRA_ALARM_ID) ?: "check"
                        val title = intent.getStringExtra(AlarmScheduler.EXTRA_TITLE) ?: "وقت تست قند است."
                        val action = intent.getStringExtra(AlarmScheduler.EXTRA_ACTION) ?: "glucose"
                        val urgent = intent.getBooleanExtra(AlarmScheduler.EXTRA_URGENT, false)
                        val fullScreen = intent.getBooleanExtra(AlarmScheduler.EXTRA_CRITICAL_FULLSCREEN, false)
                        AlarmScheduler.showAlarmNotification(context, id, title, action, urgent, fullScreen)
                    }
                    AlarmScheduler.ACTION_SNOOZE_15 -> {
                        val id = intent.getStringExtra(AlarmScheduler.EXTRA_ALARM_ID) ?: return@launch
                        PreferencesStore(context).snoozeAlarm(id, System.currentTimeMillis() + 15 * 60_000L)
                        NotificationManagerCompat.from(context).cancel(id.hashCode())
                    }
                    AlarmScheduler.ACTION_MEAL_INJECTED, AlarmScheduler.ACTION_MEAL_NOT_INJECTED -> {
                        val entryId = intent.getStringExtra(AlarmScheduler.EXTRA_MEAL_ENTRY_ID) ?: return@launch
                        val alarmId = intent.getStringExtra(AlarmScheduler.EXTRA_ALARM_ID) ?: entryId
                        val db = AppDatabase.getInstance(context)
                        val row = db.entryDao().getById(entryId) ?: return@launch
                        // Safety: direct notification action only confirms a PENDING meal (never modifies already-injected).
                        if (row.kind == "meal" && row.status == "pending") {
                            val newStatus = if (intent.action == AlarmScheduler.ACTION_MEAL_INJECTED) "injected" else "not_injected"
                            db.entryDao().upsert(
                                row.copy(
                                    status = newStatus,
                                    syncState = "pending_upload",
                                    updatedAtMs = System.currentTimeMillis()
                                )
                            )
                            SyncWorker.enqueueNow(context)
                            NotificationManagerCompat.from(context).cancel(alarmId.hashCode())
                        }
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }
}
