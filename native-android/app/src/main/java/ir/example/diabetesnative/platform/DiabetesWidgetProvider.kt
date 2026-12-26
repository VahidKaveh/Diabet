package ir.example.diabetesnative.platform

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import ir.example.diabetesnative.MainActivity
import ir.example.diabetesnative.R
import ir.example.diabetesnative.data.AppDatabase
import ir.example.diabetesnative.data.BackupMigration
import ir.example.diabetesnative.data.EntryMapper
import ir.example.diabetesnative.domain.AlarmEngine
import ir.example.diabetesnative.domain.AppSettings
import ir.example.diabetesnative.domain.GlucoseAge
import ir.example.diabetesnative.domain.JalaliCalendar
import ir.example.diabetesnative.domain.PersianDigits
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class DiabetesWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val db = AppDatabase.getInstance(context)
                val entries = db.entryDao().getAllActive().map { EntryMapper.toDomain(it) }
                val latestSettingsRow = db.settingsHistoryDao().getLatest()
                val settings = latestSettingsRow?.let {
                    try {
                        BackupMigration.json.decodeFromString(AppSettings.serializer(), it.settingsJson)
                    } catch (_: Exception) {
                        AppSettings()
                    }
                } ?: AppSettings()

                val nowMs = System.currentTimeMillis()
                val last = GlucoseAge.lastMeasuredReading(entries)
                val nextAlarm = AlarmEngine.upcomingAlarms(nowMs, settings, entries).firstOrNull()

                val lastText = if (last != null) {
                    "آخرین قند: ${PersianDigits.faNumber(last.value, 0)} (${JalaliCalendar.formatTehranTimeFa(last.measuredMs)})"
                } else {
                    "آخرین قند: هنوز ثبت نشده"
                }
                val alarmText = if (nextAlarm != null) {
                    "آلارم بعدی: ${JalaliCalendar.formatTehranTimeFa(nextAlarm.atMs)} — ${nextAlarm.titleFa}"
                } else {
                    "آلارم بعدی: —"
                }

                for (id in appWidgetIds) {
                    val views = RemoteViews(context.packageName, R.layout.widget_diabetes)
                    views.setTextViewText(R.id.widget_last_glucose, lastText)
                    views.setTextViewText(R.id.widget_next_alarm, alarmText)
                    val launchPi = PendingIntent.getActivity(
                        context,
                        id,
                        Intent(context, MainActivity::class.java),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    views.setOnClickPendingIntent(R.id.widget_root, launchPi)
                    appWidgetManager.updateAppWidget(id, views)
                }
            } finally {
                pending.finish()
            }
        }
    }
}
