package ir.example.diabetesnative.domain

import kotlin.math.max
import kotlin.math.roundToInt

sealed class BedtimeDecision {
    data class Fresh(
        val value: Double,
        val measuredAtIso: String,
        val ageMinutes: Int
    ) : BedtimeDecision()

    data class Test(
        val reason: String, // none | stale | meal_after | merged_two_hour | low | high
        val lastValue: Double?,
        val lastMeasuredAtIso: String?,
        val ageMinutes: Int?
    ) : BedtimeDecision()
}

/**
 * Exact Kotlin port of client/src/bedtime-check.ts (respects configured ketoneThreshold — R7).
 */
object BedtimeCheck {
    const val BEDTIME_FRESH_MINUTES = 60

    fun decide(
        nowMs: Long,
        entries: List<DomainEntry>,
        lastReading: GlucoseAge.MeasuredReading?,
        twoHourMinutes: Int,
        hypoThreshold: Double = 70.0,
        ketoneThreshold: Double = 250.0
    ): BedtimeDecision {
        if (lastReading == null) {
            return BedtimeDecision.Test("none", null, null, null)
        }
        val readMs = lastReading.measuredMs
        val exactAgeMinutes = (nowMs - readMs) / 60_000.0
        val ageMinutes = exactAgeMinutes.roundToInt()

        val carbMealAfter = entries.any { e ->
            if (e.kind != "meal" || e.deletedAt != null) return@any false
            val t = JalaliCalendar.parseIsoMs(e.occurredAt) ?: return@any false
            t > readMs || (t >= readMs && (e.foodUnits ?: 0.0) > 0.0)
        }
        if (carbMealAfter) {
            return BedtimeDecision.Test("meal_after", lastReading.value, lastReading.measuredAtIso, ageMinutes)
        }

        val mergedDue = entries.any { e ->
            if (e.kind != "meal" || e.deletedAt != null) return@any false
            if (e.status != "injected" && e.status != "no_insulin" && e.status != "not_injected") return@any false
            if (e.status != "injected" && (e.foodUnits ?: 0.0) <= 0.0) return@any false
            val mealMs = JalaliCalendar.parseIsoMs(e.occurredAt) ?: return@any false
            val dueMs = mealMs + twoHourMinutes * 60_000L
            readMs < dueMs - 30 * 60_000L &&
                (dueMs - nowMs) <= 30 * 60_000L &&
                (dueMs - nowMs) > -240 * 60_000L
        }
        if (mergedDue) {
            return BedtimeDecision.Test("merged_two_hour", lastReading.value, lastReading.measuredAtIso, ageMinutes)
        }

        if (!exactAgeMinutes.isFinite() || exactAgeMinutes > BEDTIME_FRESH_MINUTES || exactAgeMinutes < -5.0) {
            return BedtimeDecision.Test("stale", lastReading.value, lastReading.measuredAtIso, ageMinutes)
        }
        if (lastReading.value < max(hypoThreshold, 90.0)) {
            return BedtimeDecision.Test("low", lastReading.value, lastReading.measuredAtIso, ageMinutes)
        }
        if (lastReading.value >= ketoneThreshold) {
            return BedtimeDecision.Test("high", lastReading.value, lastReading.measuredAtIso, ageMinutes)
        }
        return BedtimeDecision.Fresh(lastReading.value, lastReading.measuredAtIso, ageMinutes)
    }
}
