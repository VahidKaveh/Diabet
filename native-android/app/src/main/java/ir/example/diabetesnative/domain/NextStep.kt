package ir.example.diabetesnative.domain

import kotlin.math.abs

enum class DueKind { basal, night, twoHour, bedtime }

data class NextStepFuture(
    val titleFa: String,
    val atMs: Long,
    val tomorrow: Boolean
)

data class NextStepDecision(
    val due: List<DueKind>,
    val mealStart: MealKey?,
    val future: NextStepFuture?
)

/**
 * Exact Kotlin port of client/src/next-step.ts.
 * One clear next stage derived from logged records, never guessed from the clock alone.
 */
object NextStepEngine {
    private val MEAL_WINDOWS = listOf(
        Triple(MealKey.breakfast, 6 * 60 + 30, 10 * 60 + 30),
        Triple(MealKey.lunch, 12 * 60, 15 * 60),
        Triple(MealKey.snack, 16 * 60, 18 * 60 + 30),
        Triple(MealKey.dinner, 18 * 60 + 30, 23 * 60)
    )

    private fun toMin(t: String): Int {
        val parts = t.split(":")
        return (parts.getOrNull(0)?.toIntOrNull() ?: 0) * 60 + (parts.getOrNull(1)?.toIntOrNull() ?: 0)
    }

    fun decide(
        nowMs: Long,
        entries: List<DomainEntry>,
        settings: AppSettings,
        nextAlarm: TimedAlarm?
    ): NextStepDecision {
        val active = entries.filter { it.deletedAt == null && !it.queueFailed }
        val parts = JalaliCalendar.tehranParts(nowMs)
        val nowMin = parts.minutesOfDay
        val today = parts.dayKey

        val basalMin = toMin(settings.basalTime)
        val basalToday = active.any { e ->
            if (e.kind != "basal") return@any false
            val p = JalaliCalendar.tehranParts(e.occurredAt) ?: return@any false
            p.dayKey == today && p.minutesOfDay >= basalMin - 240
        }
        val basalDue = settings.reminders.basal && settings.basalUnits > 0.0 && !basalToday && nowMin >= basalMin

        val readings = active
            .filter { (it.kind == "glucose" || it.kind == "meal") && it.glucose != null }
            .mapNotNull { e -> JalaliCalendar.parseIsoMs(e.occurredAt)?.let { it to "${e.occurredAt}${e.kind}" } }

        val twoHourDue = settings.reminders.twoHour && active.any { e ->
            if (e.kind != "meal") return@any false
            if (e.status != "injected" && e.status != "no_insulin" && e.status != "not_injected") return@any false
            if (e.status != "injected" && (e.foodUnits ?: 0.0) <= 0.0) return@any false
            val ms = JalaliCalendar.parseIsoMs(e.occurredAt) ?: return@any false
            val dueMs = ms + settings.twoHourMinutes * 60_000L
            if (nowMs < dueMs - 20 * 60_000L || nowMs > dueMs + 240 * 60_000L) return@any false
            readings.none { (rMs, rKey) -> rKey != "${e.occurredAt}${e.kind}" && rMs >= dueMs - 30 * 60_000L }
        }

        val bedtimeMin = toMin(settings.bedtimeTime)
        val bedtimeDone = active.any { e ->
            if (e.kind != "glucose") return@any false
            val p = JalaliCalendar.tehranParts(e.occurredAt) ?: return@any false
            p.dayKey == today && (e.label == "قبل خواب" || p.minutesOfDay >= bedtimeMin - 30)
        }
        val bedtimeDue = settings.reminders.bedtime && nowMin >= bedtimeMin && !bedtimeDone

        val nightMin = toMin(settings.nightCheckTime)
        val nightDone = active.any { e ->
            if (e.kind != "glucose") return@any false
            val p = JalaliCalendar.tehranParts(e.occurredAt) ?: return@any false
            p.dayKey == today && (e.label == "۳ بامداد" || e.label == "چک شب" || abs(p.minutesOfDay - nightMin) <= 90)
        }
        val nightDue = settings.nightCheckEnabled && settings.reminders.night &&
            nowMin >= nightMin && nowMin < nightMin + 180 && !nightDone

        val due = buildList {
            if (basalDue) add(DueKind.basal)
            if (nightDue) add(DueKind.night)
            if (twoHourDue) add(DueKind.twoHour)
            if (bedtimeDue) add(DueKind.bedtime)
        }
        if (due.isNotEmpty()) return NextStepDecision(due, null, null)

        var mealStart: MealKey? = null
        if (settings.reminders.beforeMeal) {
            for ((meal, from, until) in MEAL_WINDOWS) {
                if (nowMin < from || nowMin >= until) continue
                val logged = active.any { e ->
                    e.kind == "meal" && e.meal == meal.name && JalaliCalendar.tehranDayKey(e.occurredAt) == today
                }
                if (!logged) mealStart = meal
                break
            }
        }
        if (mealStart != null) return NextStepDecision(emptyList(), mealStart, null)

        if (nextAlarm != null && nextAlarm.atMs > nowMs) {
            return NextStepDecision(
                due = emptyList(),
                mealStart = null,
                future = NextStepFuture(
                    titleFa = nextAlarm.titleFa,
                    atMs = nextAlarm.atMs,
                    tomorrow = JalaliCalendar.tehranDayKey(nextAlarm.atMs) != today
                )
            )
        }
        return NextStepDecision(emptyList(), null, null)
    }

    fun smartMealDefault(nowMs: Long, entries: List<DomainEntry>): MealKey {
        val nowMin = JalaliCalendar.tehranParts(nowMs).minutesOfDay
        val today = JalaliCalendar.tehranDayKey(nowMs)
        val clockMeal = when {
            nowMin in (6 * 60 + 30)..(10 * 60 + 29) -> MealKey.breakfast
            nowMin in (12 * 60)..(14 * 60 + 59) -> MealKey.lunch
            nowMin in (18 * 60 + 30)..(22 * 60 + 59) -> MealKey.dinner
            else -> MealKey.snack
        }
        if (clockMeal == MealKey.snack) return MealKey.snack
        val logged = entries.any { e ->
            e.deletedAt == null && e.kind == "meal" && e.meal == clockMeal.name &&
                JalaliCalendar.tehranDayKey(e.occurredAt) == today
        }
        return if (logged) MealKey.snack else clockMeal
    }

    fun smartGlucoseLabel(nowMs: Long, entries: List<DomainEntry>): String {
        val latestMeal = entries
            .filter { it.deletedAt == null && it.kind == "meal" && it.status != "pending" }
            .maxByOrNull { JalaliCalendar.parseIsoMs(it.occurredAt) ?: 0L }
        if (latestMeal != null) {
            val ms = JalaliCalendar.parseIsoMs(latestMeal.occurredAt) ?: 0L
            val mins = (nowMs - ms) / 60_000.0
            if (mins in 90.0..210.0) return "دو ساعت بعد غذا"
        }
        val nowMin = JalaliCalendar.tehranParts(nowMs).minutesOfDay
        return when {
            nowMin in (5 * 60)..(10 * 60 + 29) -> "ناشتا / قبل صبحانه"
            nowMin in (10 * 60 + 30)..(14 * 60 + 29) -> "قبل ناهار"
            nowMin in (14 * 60 + 30)..(17 * 60 + 59) -> "قبل میان‌وعده"
            nowMin in (18 * 60)..(20 * 60 + 59) -> "قبل شام"
            nowMin >= 21 * 60 || nowMin < 1 * 60 -> "قبل خواب"
            else -> "۳ بامداد"
        }
    }
}
