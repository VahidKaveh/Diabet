package ir.example.diabetesnative.domain

import kotlin.math.roundToInt

/**
 * Exact-ms stale-glucose gate matching client/src/glucose-age.ts (including 30:00-30:30 boundary).
 */
object GlucoseAge {
    const val GLUCOSE_FRESH_MINUTES: Int = 30
    const val FUTURE_TOLERANCE_MINUTES: Double = 5.0

    data class AgeAssessment(
        val ageMinutes: Int?,
        val exactAgeMinutes: Double?,
        val future: Boolean,
        val stale: Boolean,
        val zeroUnitOk: Boolean,
        val needsNewTest: Boolean,
        val messageFa: String
    )

    fun assess(
        measuredAtIso: String?,
        nowMs: Long,
        foodUnits: Double,
        hasUnknownCarbs: Boolean = false
    ): AgeAssessment {
        val measuredMs = measuredAtIso?.let { JalaliCalendar.parseIsoMs(it) }
        if (measuredMs == null) {
            return AgeAssessment(
                ageMinutes = null,
                exactAgeMinutes = null,
                future = false,
                stale = true,
                zeroUnitOk = false,
                needsNewTest = true,
                messageFa = "زمان اندازه‌گیری این قند مشخص نیست؛ یک تست تازه بگیر."
            )
        }
        val exactAgeMinutes = (nowMs - measuredMs) / 60_000.0
        val ageMinutes = exactAgeMinutes.roundToInt()
        val future = exactAgeMinutes < -FUTURE_TOLERANCE_MINUTES
        val stale = !exactAgeMinutes.isFinite() || future || exactAgeMinutes > GLUCOSE_FRESH_MINUTES.toDouble()
        val zeroUnitOk = foodUnits <= 0.0 && !hasUnknownCarbs && exactAgeMinutes.isFinite() && !future
        val needsNewTest = stale && !zeroUnitOk
        val messageFa = when {
            future -> "ساعت این قند جلوتر از الان است؛ زمان یا تست را بررسی کن."
            stale && zeroUnitOk ->
                "این قند ${PersianDigits.faInt(ageMinutes)} دقیقه پیش بوده؛ چون این خوراکی واحد صفر است فقط برای ثبت سابقه می‌ماند و دوز جدیدی حساب نمی‌شود."
            stale ->
                "از آخرین قند بیشتر از ${PersianDigits.faInt(GLUCOSE_FRESH_MINUTES)} دقیقه گذشته است؛ برای محاسبه دوز یک تست تازه بگیر."
            else -> ""
        }
        return AgeAssessment(
            ageMinutes = ageMinutes,
            exactAgeMinutes = exactAgeMinutes,
            future = future,
            stale = stale,
            zeroUnitOk = zeroUnitOk,
            needsNewTest = needsNewTest,
            messageFa = messageFa
        )
    }

    data class MeasuredReading(
        val value: Double,
        val measuredAtIso: String,
        val measuredMs: Long,
        val label: String
    )

    /**
     * Finds the latest genuinely measured reading, ignoring context-only copies that lack glucoseMeasuredAt.
     */
    fun lastMeasuredReading(entries: List<DomainEntry>): MeasuredReading? {
        var best: MeasuredReading? = null
        for (e in entries) {
            if (e.deletedAt != null || e.queueFailed || e.unverifiedImport) continue
            when (e.kind) {
                "glucose" -> {
                    val g = e.glucose ?: continue
                    val ms = JalaliCalendar.parseIsoMs(e.occurredAt) ?: continue
                    if (best == null || ms > best.measuredMs) {
                        best = MeasuredReading(g, e.occurredAt, ms, e.label)
                    }
                }
                "meal" -> {
                    val g = e.glucose ?: continue
                    val realIso = if (e.glucoseContextOnly || (e.glucoseAgeMinutes ?: 0) > 0) {
                        e.glucoseMeasuredAt ?: continue
                    } else {
                        e.glucoseMeasuredAt ?: e.occurredAt
                    }
                    val ms = JalaliCalendar.parseIsoMs(realIso) ?: continue
                    if (best == null || ms > best.measuredMs) {
                        best = MeasuredReading(g, realIso, ms, e.label)
                    }
                }
                "hypo" -> {
                    for (r in e.readings) {
                        val ms = JalaliCalendar.parseIsoMs(r.at) ?: continue
                        if (best == null || ms > best.measuredMs) {
                            best = MeasuredReading(r.glucose, r.at, ms, "افت قند")
                        }
                    }
                }
            }
        }
        return best
    }
}
