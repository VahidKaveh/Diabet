package ir.example.diabetesnative.domain

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round

data class SnackDecision(
    val applied: Boolean,
    val noSeparate: Boolean,
    val iobEstimated: Double,
    val effectiveIob: Double,
    val iobSubtracted: Double,
    val nextMealWithin2h: Boolean,
    val reasonFa: String,
    val warningsFa: List<String> = emptyList()
)

/**
 * Exact Kotlin port of client/src/snack-rule.ts.
 * Quadratic IOB fade; bedtime is NOT a meal; dose reduction is ONLY allowed when rule.enabled && rule.doctorConfirmed.
 * Learning trust/bias apply ONLY when learning.applyToDose && learning.doctorConfirmed.
 */
object SnackRuleEngine {
    // Tehran main meal wall times in minutes of day: 07:30, 13:00, 19:30 (bedtime is NOT a meal)
    private val MAIN_MEAL_TIMES = intArrayOf(7 * 60 + 30, 13 * 60, 19 * 60 + 30)

    private fun round2(v: Double): Double = round(v * 100.0) / 100.0

    fun activeInsulinQuadratic(
        injections: List<Pair<Double, Long>>,
        nowMs: Long,
        durationHours: Double
    ): Double {
        val durMin = max(60.0, durationHours * 60.0)
        var total = 0.0
        for ((units, atMs) in injections) {
            if (!units.isFinite() || units <= 0.0 || atMs >= nowMs) continue
            val elapsedMin = (nowMs - atMs) / 60_000.0
            if (elapsedMin >= durMin) continue
            val tau = elapsedMin / durMin
            total += units * (1.0 - tau).pow(2)
        }
        return round2(total)
    }

    fun isNextMealWithin2h(nowMs: Long): Boolean {
        val nowMin = JalaliCalendar.tehranParts(nowMs).minutesOfDay
        return MAIN_MEAL_TIMES.any { mealMin ->
            val diff = (mealMin - nowMin + 1440) % 1440
            diff in 1..120
        }
    }

    fun decide(
        glucose: Double,
        foodUnits: Double,
        rawDose: Double,
        nowMs: Long,
        injections: List<Pair<Double, Long>>,
        rule: SnackRuleSettings,
        learningSettings: LearningSettings,
        learningIobTrust: Double = 1.0,
        learningBiasUnits: Double = 0.0,
        hasSimilarHighSnack: Boolean = false,
        sickDay: Boolean = false,
        hasUnknownCarbs: Boolean = false,
        highFatProtein: Boolean = false
    ): SnackDecision {
        val iob = activeInsulinQuadratic(injections, nowMs, rule.insulinDurationHours)
        val latestInjectMs = injections.filter { it.first > 0.0 && it.second < nowMs }.maxOfOrNull { it.second }
        val minsSinceLast = latestInjectMs?.let { ((nowMs - it) / 60_000.0).toInt() }
        val nextMealSoon = isNextMealWithin2h(nowMs)
        val doseReducingAllowed = rule.enabled && rule.doctorConfirmed

        // Learning never touches dose unless explicitly enabled AND doctor-confirmed
        val applyLearning = learningSettings.enabled && learningSettings.applyToDose && learningSettings.doctorConfirmed
        val trust = if (applyLearning) learningIobTrust.coerceIn(0.65, 1.15) else 1.0
        val bias = if (applyLearning) learningBiasUnits.coerceIn(-0.5, 1.0) else 0.0

        // Taper IOB credit above glucoseMax over +70 mg/dL
        val taper = if (glucose <= rule.glucoseMax) 1.0 else max(0.0, 1.0 - (glucose - rule.glucoseMax) / 70.0)
        val effectiveIob = round2(max(0.0, iob * trust * taper - max(0.0, bias)))
        val warnings = mutableListOf<String>()

        if (!rule.enabled) {
            return SnackDecision(false, false, iob, effectiveIob, 0.0, nextMealSoon, "")
        }
        if (hasUnknownCarbs || sickDay) {
            return SnackDecision(
                applied = false,
                noSeparate = false,
                iobEstimated = iob,
                effectiveIob = effectiveIob,
                iobSubtracted = 0.0,
                nextMealWithin2h = nextMealSoon,
                reasonFa = if (sickDay) "در روز بیماری قاعده کسر میان‌وعده اعمال نمی‌شود." else "چون کربوهیدرات نامشخص است، کسر خودکار انجام نشد."
            )
        }
        if (!doseReducingAllowed) {
            val hint = if (iob > 0.0 && foodUnits <= rule.maxFoodUnits && glucose in rule.glucoseMin..rule.glucoseMax) {
                "انسولین فعال حدود ${PersianDigits.faNumber(iob, 2)} واحد تخمین زده می‌شود، اما چون قاعده میان‌وعده هنوز توسط پزشک تأیید نشده، کسر خودکار انجام نشد."
            } else ""
            return SnackDecision(false, false, iob, effectiveIob, 0.0, nextMealSoon, hint)
        }
        if (foodUnits > rule.maxFoodUnits) {
            return SnackDecision(
                false, false, iob, effectiveIob, 0.0, nextMealSoon,
                "حجم میان‌وعده بیشتر از سقف تأییدشده پزشک (${PersianDigits.faNumber(rule.maxFoodUnits, 2)} واحد) است؛ دوز کامل حساب شد."
            )
        }
        if (glucose < rule.glucoseMin || glucose > rule.glucoseMax) {
            return SnackDecision(
                false, false, iob, effectiveIob, 0.0, nextMealSoon,
                "قند بیرون از بازه قاعده میان‌وعده (${PersianDigits.faNumber(rule.glucoseMin, 0)} تا ${PersianDigits.faNumber(rule.glucoseMax, 0)}) است."
            )
        }
        if (minsSinceLast == null || minsSinceLast < rule.minMinutesSinceRapid) {
            return SnackDecision(
                false, false, iob, effectiveIob, 0.0, nextMealSoon,
                "کمتر از ${PersianDigits.faInt(rule.minMinutesSinceRapid)} دقیقه از تزریق قبلی گذشته یا تزریقی ثبت نشده؛ کسر ایمنی اعمال نشد."
            )
        }
        if (hasSimilarHighSnack) {
            warnings += "میان‌وعده مشابه اخیر باعث بالا رفتن قند شده بود؛ احتیاط بیشتری لازم است."
            return SnackDecision(
                applied = false,
                noSeparate = false,
                iobEstimated = iob,
                effectiveIob = effectiveIob,
                iobSubtracted = 0.0,
                nextMealWithin2h = nextMealSoon,
                reasonFa = "چون میان‌وعده مشابه اخیر با قند بالا تمام شد، پیشنهاد «بدون انسولین» داده نشد.",
                warningsFa = warnings
            )
        }
        if (highFatProtein) {
            warnings += "این میان‌وعده پرچرب/پرپروتئین است؛ تست دیررس را نگه دار."
        }
        if (rule.mode == "free" && effectiveIob >= rawDose * 0.5) {
            return SnackDecision(
                applied = true,
                noSeparate = true,
                iobEstimated = iob,
                effectiveIob = effectiveIob,
                iobSubtracted = rawDose,
                nextMealWithin2h = nextMealSoon,
                reasonFa = "طبق قاعده تأییدشده پزشک و انسولین فعال (${PersianDigits.faNumber(effectiveIob, 2)} واحد)، تزریق جدا لازم نیست.",
                warningsFa = warnings
            )
        }
        val subtracted = round2(min(rawDose, effectiveIob))
        val noSeparate = subtracted >= rawDose - 0.01 && rawDose > 0.0
        return SnackDecision(
            applied = true,
            noSeparate = noSeparate,
            iobEstimated = iob,
            effectiveIob = effectiveIob,
            iobSubtracted = subtracted,
            nextMealWithin2h = nextMealSoon,
            reasonFa = if (noSeparate) {
                "انسولین فعال باقی‌مانده (${PersianDigits.faNumber(effectiveIob, 2)} واحد) طبق قاعده تأییدشده این میان‌وعده را پوشش می‌دهد."
            } else {
                "مقدار ${PersianDigits.faNumber(subtracted, 2)} واحد از انسولین فعال باقی‌مانده کسر شد."
            },
            warningsFa = warnings
        )
    }
}
