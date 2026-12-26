package ir.example.diabetesnative.domain

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

enum class AlarmKind {
    twoHour, hypoRetest, lateFatProtein, sickRecheck, ketoneRecheck, highRecheck, daily
}

data class CheckAlarm(
    val id: String,
    val kind: AlarmKind,
    val titleFa: String,
    val action: String,
    val dueAtMs: Long,
    val urgent: Boolean = false
)

data class DueAlarm(
    val id: String,
    val titleFa: String,
    val action: String,
    val dueAtMs: Long,
    val urgent: Boolean = false
)

data class TimedAlarm(
    val id: String,
    val titleFa: String,
    val atMs: Long,
    val urgent: Boolean = false,
    val repeatDaily: Boolean = false
)

/**
 * Exact Kotlin port of client/src/alarms.ts:
 * - R2: successful retest >= hypoThreshold inside same hypo event stops hypo alarm immediately.
 * - Alarm horizons match native repeat schedules: hypoRetest=180m, highRecheck=720m, others=240m.
 * - Nearby non-urgent glucose checks merge within 25 minutes.
 * - Tehran wall clock regardless of device timezone.
 */
object AlarmEngine {
    const val ALARM_MERGE_WINDOW_MINUTES = 25

    fun horizonMinutes(kind: AlarmKind): Int = when (kind) {
        AlarmKind.hypoRetest -> 180
        AlarmKind.highRecheck -> 12 * 60
        else -> 240
    }

    private fun entryKey(e: DomainEntry): String =
        e.clientMutationId?.takeIf { it.isNotBlank() } ?: e.id

    private fun toMinutes(timeHm: String): Int {
        val parts = timeHm.split(":")
        val h = parts.getOrNull(0)?.toIntOrNull() ?: 0
        val m = parts.getOrNull(1)?.toIntOrNull() ?: 0
        return h * 60 + m
    }

    private data class ReadingPoint(val atMs: Long, val key: String, val glucose: Double)

    fun checkAlarms(
        nowMs: Long,
        settings: AppSettings,
        entries: List<DomainEntry>,
        hypoStartedAtIso: String? = null
    ): List<CheckAlarm> {
        val active = entries.filter { it.deletedAt == null && !it.queueFailed }
        val readings = mutableListOf<ReadingPoint>()
        for (e in active) {
            if ((e.kind == "glucose" || e.kind == "meal") && e.glucose != null && !e.glucoseContextOnly) {
                val ms = JalaliCalendar.parseIsoMs(e.occurredAt) ?: continue
                readings += ReadingPoint(ms, entryKey(e), e.glucose)
            }
            for (r in e.readings) {
                val ms = JalaliCalendar.parseIsoMs(r.at) ?: continue
                readings += ReadingPoint(ms, entryKey(e), r.glucose)
            }
        }
        fun checkedAfter(mealKey: String, fromMs: Long): Boolean =
            readings.any { it.key != mealKey && it.atMs >= fromMs }

        val out = mutableListOf<CheckAlarm>()
        val alarms = settings.alarms

        // 1. Two-hour post-meal check
        if (alarms.twoHourAfterMeal.enabled) {
            for (e in active) {
                if (e.kind != "meal") continue
                if (e.status != "injected" && e.status != "no_insulin" && e.status != "not_injected") continue
                if (e.status != "injected" && (e.foodUnits ?: 0.0) <= 0.0) continue
                val mealMs = JalaliCalendar.parseIsoMs(e.occurredAt) ?: continue
                val dueMs = mealMs + settings.twoHourMinutes * 60_000L
                if (dueMs < nowMs - 240 * 60_000L) continue
                if (checkedAfter(entryKey(e), dueMs - 30 * 60_000L)) continue
                val mealFa = MealKey.fromString(e.meal).fa
                out += CheckAlarm(
                    id = "twoHour:${entryKey(e)}",
                    kind = AlarmKind.twoHour,
                    titleFa = "وقت تست قند دو ساعت بعد $mealFa است.",
                    action = "glucose:دو ساعت بعد غذا",
                    dueAtMs = dueMs
                )
            }
        }

        // 2. Late fat/protein check (3-5 h)
        if (settings.fatProtein.enabled && settings.fatProtein.lateCheckEnabled) {
            for (e in active) {
                if (e.kind != "meal") continue
                if (e.status != "injected" && e.status != "no_insulin" && e.status != "not_injected") continue
                if (!e.fatProteinHigh && e.fatProteinLevel != "high") continue
                val mealMs = JalaliCalendar.parseIsoMs(e.occurredAt) ?: continue
                val mins = (e.lateCheckMinutes ?: settings.fatProtein.lateCheckMinutes).coerceIn(180, 300)
                val dueMs = mealMs + mins * 60_000L
                if (dueMs < nowMs - 240 * 60_000L) continue
                if (checkedAfter(entryKey(e), dueMs - 30 * 60_000L)) continue
                val mealFa = MealKey.fromString(e.meal).fa
                out += CheckAlarm(
                    id = "lateFatProtein:${entryKey(e)}",
                    kind = AlarmKind.lateFatProtein,
                    titleFa = "وقت تست دیررس بعد $mealFa چرب/پرپروتئین است؛ قند ممکن است دیرتر بالا رفته باشد.",
                    action = "glucose:دیررس بعد غذای چرب",
                    dueAtMs = dueMs
                )
            }
        }

        // 3. Hypo retest (R2 recovery fix included)
        if (alarms.hypoRetest.enabled) {
            val hypoMinutes = settings.hypoMinutes
            val hypoThreshold = settings.hypoThreshold
            val sessionStartMs = hypoStartedAtIso?.let { JalaliCalendar.parseIsoMs(it) }
            if (sessionStartMs != null) {
                out += CheckAlarm(
                    id = "hypoRetest:session",
                    kind = AlarmKind.hypoRetest,
                    titleFa = "وقت تست دوباره افت قند است.",
                    action = "hypo",
                    dueAtMs = sessionStartMs + hypoMinutes * 60_000L,
                    urgent = true
                )
            }
            data class LowPoint(val ms: Long, val key: String)
            val lowPoints = mutableListOf<LowPoint>()
            for (e in active) {
                if (e.kind == "glucose" && e.glucose != null && e.glucose < hypoThreshold) {
                    JalaliCalendar.parseIsoMs(e.occurredAt)?.let { lowPoints += LowPoint(it, entryKey(e)) }
                }
                for (r in e.readings) {
                    if (r.glucose < hypoThreshold) {
                        JalaliCalendar.parseIsoMs(r.at)?.let { lowPoints += LowPoint(it, entryKey(e)) }
                    }
                }
            }
            for (low in lowPoints) {
                if (lowPoints.any { it.ms > low.ms && (it.ms - low.ms) <= 30 * 60_000L }) continue
                if (low.ms < nowMs - 180 * 60_000L) continue
                val dueMs = low.ms + hypoMinutes * 60_000L
                // R2: any reading >= hypoThreshold AFTER this low (including same hypo event) clears alarm immediately
                val recovered = readings.any { it.atMs > low.ms && it.glucose >= hypoThreshold }
                if (recovered) continue
                if (checkedAfter(low.key, max(dueMs - 5 * 60_000L, low.ms + 1L))) continue
                if (sessionStartMs != null && abs(sessionStartMs - low.ms) < 30 * 60_000L) continue
                out += CheckAlarm(
                    id = "hypoRetest:${low.key}",
                    kind = AlarmKind.hypoRetest,
                    titleFa = "وقت تست دوباره افت قند است.",
                    action = "hypo",
                    dueAtMs = dueMs,
                    urgent = true
                )
            }
        }

        // 4. Sick day recheck (90 min)
        val latestSick = active.filter { it.sickDay }
            .maxByOrNull { JalaliCalendar.parseIsoMs(it.occurredAt) ?: 0L }
        if (latestSick != null) {
            val ms = JalaliCalendar.parseIsoMs(latestSick.occurredAt) ?: 0L
            val dueMs = ms + Standards.SICK_RECHECK_MINUTES * 60_000L
            if (dueMs >= nowMs - 240 * 60_000L && !checkedAfter(entryKey(latestSick), dueMs - 15 * 60_000L)) {
                out += CheckAlarm(
                    id = "sickRecheck:${entryKey(latestSick)}",
                    kind = AlarmKind.sickRecheck,
                    titleFa = "روز بیماری: وقت چک دوباره قند و کتون است.",
                    action = "glucose:دیگر",
                    dueAtMs = dueMs
                )
            }
        }

        // 5. Ketone recheck (small/moderate positive)
        val ketoneEntries = active.filter { !it.ketoneResult.isNullOrBlank() }
            .sortedBy { JalaliCalendar.parseIsoMs(it.occurredAt) ?: 0L }
        val lastKetone = ketoneEntries.lastOrNull()
        if (lastKetone != null && (lastKetone.ketoneResult == "small" || lastKetone.ketoneResult == "moderate")) {
            val kMs = JalaliCalendar.parseIsoMs(lastKetone.occurredAt) ?: 0L
            val waitMin = if (lastKetone.sickDay) 90 else 120
            val dueMs = kMs + waitMin * 60_000L
            if (dueMs >= nowMs - 240 * 60_000L) {
                out += CheckAlarm(
                    id = "ketoneRecheck:${entryKey(lastKetone)}",
                    kind = AlarmKind.ketoneRecheck,
                    titleFa = "وقت تست دوباره کتون است؛ نتیجه‌اش را در اپ بزن.",
                    action = "glucose:دیگر",
                    dueAtMs = dueMs,
                    urgent = true
                )
            }
        }

        // 6. Single high glucose recheck (720 min / 12 h horizon)
        val lastReading = active
            .filter { (it.kind == "glucose" || it.kind == "meal") && it.glucose != null && !it.glucoseContextOnly }
            .maxByOrNull { JalaliCalendar.parseIsoMs(it.occurredAt) ?: 0L }
        if (lastReading != null && lastReading.glucose != null && lastReading.glucose >= settings.ketoneThreshold &&
            lastReading.ketoneResult.isNullOrBlank() && !lastReading.sickDay
        ) {
            val rMs = JalaliCalendar.parseIsoMs(lastReading.occurredAt) ?: 0L
            val ketoneAfterHigh = ketoneEntries.any { (JalaliCalendar.parseIsoMs(it.occurredAt) ?: 0L) >= rMs }
            if (!ketoneAfterHigh) {
                val dueMs = rMs + settings.ketonePersistenceMinutes * 60_000L
                if (dueMs >= nowMs - 12 * 3_600_000L) {
                    out += CheckAlarm(
                        id = "highRecheck:${entryKey(lastReading)}",
                        kind = AlarmKind.highRecheck,
                        titleFa = "وقت چک دوباره قند است.",
                        action = "glucose:دیگر",
                        dueAtMs = dueMs
                    )
                }
            }
        }

        val deduped = out.distinctBy { it.id }.sortedBy { it.dueAtMs }
        val merged = mergeNearby(
            deduped.map {
                TimedAlarm(it.id, it.titleFa, it.dueAtMs, it.kind == AlarmKind.hypoRetest || it.kind == AlarmKind.ketoneRecheck)
            }
        )
        return merged.map { m ->
            val orig = deduped.firstOrNull { m.id.startsWith(it.id) }
            CheckAlarm(
                id = m.id,
                kind = orig?.kind ?: AlarmKind.twoHour,
                titleFa = m.titleFa,
                action = orig?.action ?: "glucose:دیگر",
                dueAtMs = m.atMs,
                urgent = m.urgent
            )
        }
    }

    fun mergeNearby(alarms: List<TimedAlarm>): List<TimedAlarm> {
        val sorted = alarms.sortedBy { it.atMs }
        val out = mutableListOf<TimedAlarm>()
        for (alarm in sorted) {
            val last = out.lastOrNull()
            if (last != null && !last.urgent && !alarm.urgent &&
                (alarm.atMs - last.atMs) <= ALARM_MERGE_WINDOW_MINUTES * 60_000L
            ) {
                val titles = last.titleFa.split(" + ").toMutableList()
                if (!titles.contains(alarm.titleFa)) titles += alarm.titleFa
                val ids = last.id.split("+")
                val mergedId = if (ids.contains(alarm.id)) last.id else "${last.id}+${alarm.id}"
                out[out.lastIndex] = last.copy(id = mergedId, titleFa = titles.joinToString(" + "))
            } else {
                out += alarm
            }
        }
        return out
    }

    fun upcomingDailyAlarms(settings: AppSettings, nowMs: Long): List<TimedAlarm> {
        val today = JalaliCalendar.tehranDayKey(nowMs)
        fun nextAt(timeHm: String): Long {
            val todayMs = JalaliCalendar.tehranSlotInstant(today, timeHm) ?: nowMs
            return if (todayMs > nowMs) todayMs else todayMs + 86_400_000L
        }
        val alarms = settings.alarms
        val slots = listOf(
            Triple("fasting", alarms.fasting, "وقت تست قند ناشتاست."),
            Triple("beforeLunch", alarms.beforeLunch, "وقت تست قند قبل ناهار است."),
            Triple("beforeSnack", alarms.beforeSnack, "وقت تست قند قبل میان‌وعده است."),
            Triple("beforeDinner", alarms.beforeDinner, "وقت تست قند قبل شام است."),
            Triple("bedtime", alarms.bedtime, "قبل خواب قند را بگیر."),
            Triple("night", alarms.night, "وقت تست قند شب است (طبق برنامه پزشک).")
        )
        val out = slots
            .filter { (id, slot, _) -> slot.enabled && (id != "night" || settings.nightCheckEnabled) }
            .map { (id, slot, title) -> TimedAlarm(id, title, nextAt(slot.time), repeatDaily = true) }
            .toMutableList()
        if (alarms.basal.enabled && settings.basalUnits > 0.0) {
            out += TimedAlarm("basal", "وقت انسولین پایه است.", nextAt(settings.basalTime), repeatDaily = true)
        }
        return out.sortedBy { it.atMs }
    }

    fun upcomingAlarms(
        nowMs: Long,
        settings: AppSettings,
        entries: List<DomainEntry>,
        hypoStartedAtIso: String? = null
    ): List<TimedAlarm> {
        val daily = upcomingDailyAlarms(settings, nowMs)
        val checks = checkAlarms(nowMs, settings, entries, hypoStartedAtIso)
            .filter { it.dueAtMs > nowMs }
            .map { TimedAlarm(it.id, it.titleFa, it.dueAtMs, it.urgent) }
        return mergeNearby(daily + checks)
    }

    fun dueAlarms(
        nowMs: Long,
        settings: AppSettings,
        entries: List<DomainEntry>,
        snoozedUntil: Map<String, Long>,
        hypoStartedAtIso: String? = null
    ): List<DueAlarm> {
        val active = entries.filter { it.deletedAt == null && !it.queueFailed }
        val parts = JalaliCalendar.tehranParts(nowMs)
        val nowMin = parts.minutesOfDay
        val due = mutableListOf<DueAlarm>()

        fun push(id: String, titleFa: String, action: String, atMs: Long, urgent: Boolean = false) {
            if ((snoozedUntil[id] ?: 0L) > nowMs) return
            due += DueAlarm(id, titleFa, action, atMs, urgent)
        }

        fun glucoseAfter(minutes: Int, grace: Int = 30): Boolean {
            val elapsed = (nowMin - minutes + 1440) % 1440
            val fromMs = nowMs - (elapsed + grace) * 60_000L
            return active.any { e ->
                val direct = (e.kind == "glucose" || (e.kind == "meal" && e.glucose != null)) &&
                    !e.glucoseContextOnly && (JalaliCalendar.parseIsoMs(e.occurredAt) ?: 0L) >= fromMs
                val hypoRead = e.readings.any { (JalaliCalendar.parseIsoMs(it.at) ?: 0L) >= fromMs }
                direct || hypoRead
            }
        }

        val alarms = settings.alarms
        val slots = listOf(
            listOf("fasting", alarms.fasting.enabled.toString(), alarms.fasting.time, "وقت تست قند ناشتاست.", "glucose:ناشتا / قبل صبحانه"),
            listOf("beforeLunch", alarms.beforeLunch.enabled.toString(), alarms.beforeLunch.time, "وقت تست قند قبل ناهار است.", "glucose:قبل ناهار"),
            listOf("beforeSnack", alarms.beforeSnack.enabled.toString(), alarms.beforeSnack.time, "وقت تست قند قبل میان‌وعده است.", "glucose:قبل میان‌وعده"),
            listOf("beforeDinner", alarms.beforeDinner.enabled.toString(), alarms.beforeDinner.time, "وقت تست قند قبل شام است.", "glucose:قبل شام"),
            listOf("bedtime", alarms.bedtime.enabled.toString(), alarms.bedtime.time, "قبل خواب قند را بگیر.", "glucose:قبل خواب"),
            listOf("night", alarms.night.enabled.toString(), alarms.night.time, "وقت تست قند شب است (طبق برنامه پزشک).", "glucose:۳ بامداد")
        )
        for (slot in slots) {
            val id = slot[0]
            val enabled = slot[1] == "true"
            val timeHm = slot[2]
            if (!enabled) continue
            if (id == "night" && !settings.nightCheckEnabled) continue
            val t = toMinutes(timeHm)
            val elapsed = (nowMin - t + 1440) % 1440
            val inWindow = elapsed < if (id == "night") 180 else 240
            if (inWindow && !glucoseAfter(t, if (id == "night") 60 else 30)) {
                val atMs = JalaliCalendar.tehranSlotInstant(parts.dayKey, timeHm) ?: nowMs
                push(id, slot[3], slot[4], atMs)
            }
        }

        val basalMin = toMinutes(settings.basalTime)
        val basalElapsed = (nowMin - basalMin + 1440) % 1440
        if (alarms.basal.enabled && settings.basalUnits > 0.0 && basalElapsed < 720) {
            val basalDone = active.any { e ->
                e.kind == "basal" && (JalaliCalendar.parseIsoMs(e.occurredAt) ?: 0L) >= nowMs - (basalElapsed + 240) * 60_000L
            }
            if (!basalDone) {
                push("basal", "انسولین پایه هنوز ثبت نشده است.", "home", nowMs - basalElapsed * 60_000L)
            }
        }

        val lastReadingMs = active
            .filter { (it.kind == "glucose" || it.kind == "meal") && it.glucose != null && !it.glucoseContextOnly }
            .maxOfOrNull { JalaliCalendar.parseIsoMs(it.occurredAt) ?: 0L } ?: 0L
        val staleMs = max(5 * 3_600_000L, settings.twoHourMinutes * 60_000L + 30 * 60_000L)
        if (lastReadingMs > 0L && nowMin in (7 * 60)..(22 * 60 + 30) && (nowMs - lastReadingMs) > staleMs) {
            push("staleGlucose", "از آخرین تست قند بیشتر از ۵ ساعت گذشته است؛ همین حالا قند را بگیر.", "glucose:دیگر", lastReadingMs + staleMs)
        }

        for (alarm in checkAlarms(nowMs, settings, active, hypoStartedAtIso)) {
            if (alarm.dueAtMs <= nowMs) {
                push(alarm.id, alarm.titleFa, alarm.action, alarm.dueAtMs, alarm.kind == AlarmKind.hypoRetest)
            }
        }
        return due.sortedBy { it.dueAtMs }
    }

    /** Native repeat schedule matching checkAlarms' horizon (180m hypo, 720m highRecheck, 240m others). */
    fun nativeCheckRepeatTimes(dueAtMs: Long, nowMs: Long, repeatMinutes: Int, kind: AlarmKind): List<Long> {
        val horizonMs = horizonMinutes(kind) * 60_000L
        val stepMs = max(1, repeatMinutes) * 60_000L
        val out = mutableListOf<Long>()
        var at = dueAtMs
        while (at <= dueAtMs + horizonMs) {
            if (at > nowMs) out += at
            at += stepMs
        }
        return out
    }
}
