package ir.example.diabetesnative.platform

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import ir.example.diabetesnative.MainActivity
import ir.example.diabetesnative.R
import ir.example.diabetesnative.domain.AlarmEngine
import ir.example.diabetesnative.domain.AlarmKind
import ir.example.diabetesnative.domain.AppSettings
import ir.example.diabetesnative.domain.DomainEntry
import ir.example.diabetesnative.ui.CriticalAlarmActivity

object AlarmScheduler {
    const val CHANNEL_HYPO = "diabetes_hypo_critical"
    const val CHANNEL_KETONE = "diabetes_ketone_sick"
    const val CHANNEL_CHECK = "diabetes_check_reminder"
    const val CHANNEL_NIGHT = "diabetes_night_check"
    const val CHANNEL_SYNC = "diabetes_sync_quiet"

    const val ACTION_ALARM_FIRE = "ir.example.diabetesnative.ACTION_ALARM_FIRE"
    const val ACTION_MEAL_INJECTED = "ir.example.diabetesnative.ACTION_MEAL_INJECTED"
    const val ACTION_MEAL_NOT_INJECTED = "ir.example.diabetesnative.ACTION_MEAL_NOT_INJECTED"
    const val ACTION_SNOOZE_15 = "ir.example.diabetesnative.ACTION_SNOOZE_15"

    const val EXTRA_ALARM_ID = "alarm_id"
    const val EXTRA_TITLE = "alarm_title"
    const val EXTRA_ACTION = "alarm_action"
    const val EXTRA_URGENT = "alarm_urgent"
    const val EXTRA_CRITICAL_FULLSCREEN = "alarm_fullscreen"
    const val EXTRA_MEAL_ENTRY_ID = "meal_entry_id"

    fun createChannels(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        val audioAttr = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val hypoChannel = NotificationChannel(
            CHANNEL_HYPO,
            context.getString(R.string.channel_hypo_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.channel_hypo_desc)
            enableVibration(true)
            setSound(alarmSound, audioAttr)
            setBypassDnd(true)
            lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
        }

        val ketoneChannel = NotificationChannel(
            CHANNEL_KETONE,
            context.getString(R.string.channel_ketone_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.channel_ketone_desc)
            enableVibration(true)
            setSound(alarmSound, audioAttr)
        }

        val checkChannel = NotificationChannel(
            CHANNEL_CHECK,
            context.getString(R.string.channel_check_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.channel_check_desc)
            enableVibration(true)
        }

        val nightChannel = NotificationChannel(
            CHANNEL_NIGHT,
            context.getString(R.string.channel_night_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.channel_night_desc)
            enableVibration(true)
            setSound(alarmSound, audioAttr)
        }

        val syncChannel = NotificationChannel(
            CHANNEL_SYNC,
            context.getString(R.string.channel_sync_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.channel_sync_desc)
            setShowBadge(false)
        }

        nm.createNotificationChannels(listOf(hypoChannel, ketoneChannel, checkChannel, nightChannel, syncChannel))
    }

    fun canScheduleExact(context: Context): Boolean {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) am.canScheduleExactAlarms() else true
    }

    fun canUseFullScreenIntent(context: Context): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            nm.canUseFullScreenIntent()
        } else true
    }

    fun scheduleAll(
        context: Context,
        settings: AppSettings,
        entries: List<DomainEntry>,
        hypoStartedAtIso: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val useExact = canScheduleExact(context)

        // 1. Daily repeating slots (next Tehran occurrence)
        val daily = AlarmEngine.upcomingDailyAlarms(settings, nowMs)
        for (alarm in daily) {
            val isNight = alarm.id == "night"
            scheduleOne(
                context = context,
                am = am,
                useExact = useExact,
                requestCode = alarm.id.hashCode(),
                triggerAtMs = alarm.atMs,
                alarmId = alarm.id,
                titleFa = alarm.titleFa,
                action = if (alarm.id == "basal") "home" else "glucose:${alarm.id}",
                urgent = isNight,
                allowFullScreen = isNight && settings.nightCheckEnabled
            )
        }

        // 2. Log-derived follow-up checks with horizon-matched repeats
        val checks = AlarmEngine.checkAlarms(nowMs, settings, entries, hypoStartedAtIso)
        for (check in checks) {
            val isHypo = check.kind == AlarmKind.hypoRetest
            val repeats = AlarmEngine.nativeCheckRepeatTimes(
                dueAtMs = check.dueAtMs,
                nowMs = nowMs,
                repeatMinutes = settings.alarms.repeatMinutes,
                kind = check.kind
            ).take(4) // Schedule next 4 repeats to respect Android alarm quota
            repeats.forEachIndexed { idx, atMs ->
                val reqId = "${check.id}#$idx".hashCode()
                scheduleOne(
                    context = context,
                    am = am,
                    useExact = useExact,
                    requestCode = reqId,
                    triggerAtMs = atMs,
                    alarmId = check.id,
                    titleFa = check.titleFa,
                    action = check.action,
                    urgent = check.urgent,
                    allowFullScreen = isHypo
                )
            }
        }
    }

    private fun scheduleOne(
        context: Context,
        am: AlarmManager,
        useExact: Boolean,
        requestCode: Int,
        triggerAtMs: Long,
        alarmId: String,
        titleFa: String,
        action: String,
        urgent: Boolean,
        allowFullScreen: Boolean
    ) {
        if (triggerAtMs <= System.currentTimeMillis()) return
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            this.action = ACTION_ALARM_FIRE
            putExtra(EXTRA_ALARM_ID, alarmId)
            putExtra(EXTRA_TITLE, titleFa)
            putExtra(EXTRA_ACTION, action)
            putExtra(EXTRA_URGENT, urgent)
            putExtra(EXTRA_CRITICAL_FULLSCREEN, allowFullScreen)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try {
            if (useExact) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
            }
        } catch (_: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
        }
    }

    fun showAlarmNotification(
        context: Context,
        alarmId: String,
        titleFa: String,
        action: String,
        urgent: Boolean,
        allowFullScreen: Boolean,
        pendingMealEntryId: String? = null
    ) {
        val channelId = when {
            alarmId.startsWith("hypo") -> CHANNEL_HYPO
            alarmId.startsWith("ketone") || alarmId.startsWith("sick") -> CHANNEL_KETONE
            alarmId == "night" -> CHANNEL_NIGHT
            else -> CHANNEL_CHECK
        }
        val openRoute = when {
            action == "hypo" -> "hypo"
            action.startsWith("glucose") -> "glucose"
            else -> "home"
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            alarmId.hashCode(),
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("route", openRoute)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(titleFa)
            .setStyle(NotificationCompat.BigTextStyle().bigText(titleFa))
            .setPriority(if (urgent) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_HIGH)
            .setCategory(if (urgent) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .addAction(0, "ثبت قند", contentIntent)

        // Safe direct notification action ONLY when there is a single unambiguous pending meal id
        if (!pendingMealEntryId.isNullOrBlank()) {
            val injectedPi = PendingIntent.getBroadcast(
                context,
                ("inj:$pendingMealEntryId").hashCode(),
                Intent(context, AlarmReceiver::class.java).apply {
                    this.action = ACTION_MEAL_INJECTED
                    putExtra(EXTRA_MEAL_ENTRY_ID, pendingMealEntryId)
                    putExtra(EXTRA_ALARM_ID, alarmId)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notInjectedPi = PendingIntent.getBroadcast(
                context,
                ("not:$pendingMealEntryId").hashCode(),
                Intent(context, AlarmReceiver::class.java).apply {
                    this.action = ACTION_MEAL_NOT_INJECTED
                    putExtra(EXTRA_MEAL_ENTRY_ID, pendingMealEntryId)
                    putExtra(EXTRA_ALARM_ID, alarmId)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, "زدم", injectedPi)
            builder.addAction(0, "نزدم", notInjectedPi)
        } else {
            val snoozePi = PendingIntent.getBroadcast(
                context,
                ("snooze:$alarmId").hashCode(),
                Intent(context, AlarmReceiver::class.java).apply {
                    this.action = ACTION_SNOOZE_15
                    putExtra(EXTRA_ALARM_ID, alarmId)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, "۱۵ دقیقه بعد", snoozePi)
        }

        if (allowFullScreen && canUseFullScreenIntent(context)) {
            val fsIntent = PendingIntent.getActivity(
                context,
                ("fs:$alarmId").hashCode(),
                Intent(context, CriticalAlarmActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION
                    putExtra(EXTRA_TITLE, titleFa)
                    putExtra(EXTRA_ACTION, action)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.setFullScreenIntent(fsIntent, true)
        }

        try {
            NotificationManagerCompat.from(context).notify(alarmId.hashCode(), builder.build())
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS not granted yet; UI banner still shows inside the app.
        }
    }
}
