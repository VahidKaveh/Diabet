package ir.example.diabetesnative.domain

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt

data class LearningSuggestion(
    val id: String,
    val textFa: String,
    val evidenceFa: String,
    val confidence: String, // low | medium | high
    val sampleCount: Int,
    val patternCount: Int,
    val expectedEffectFa: String,
    val riskFa: String,
    val requiresDoctorConfirm: Boolean = true,
    val citationFa: String = Standards.ISPAD_ADA_CITATION_FA
)

data class RobustStats(
    val sampleCount: Int,
    val medianResidual: Int?,
    val madResidual: Int?,
    val weightedMeanResidual: Int?,
    val insufficientMessageFa: String?
)

data class LearningState(
    val enabled: Boolean,
    val iobTrust: Double,
    val certainEpisodes: Int,
    val certainSnackEpisodes: Int,
    val meanAbsError: Int?,
    val confidence: String,
    val mealBias: Map<MealKey, Double>,
    val lateFatProteinBias: Double,
    val hasSimilarHighSnack: Boolean,
    val dataState: String, // insufficient | building | enough
    val suggestions: List<LearningSuggestion>,
    val robustStats: RobustStats,
    val hypoCount14d: Int
)

/**
 * Kotlin port of client/src/learning.ts preserving all safety invariants:
 * - Suggestion-only by default; never alters doctor regimen.
 * - Excludes unverified imports, queue-failed entries, zero-carb meals, and stale/context-only glucose (>30:00 exact ms).
 * - Huber residual cap, daily trust cap (0.10/day, 0.04/obs), hard bounds [0.65, 1.15].
 * - Includes median/MAD robust stats, activity-low-pattern, and bedtime-high-pattern.
 */
object LearningEngine {
    private const val DAY_MS = 86_400_000L
    const val LEARNING_WINDOW_DAYS = 21

    private fun clamp(v: Double, lo: Double, hi: Double): Double = min(hi, max(lo, v))
    private fun round3(v: Double): Double = round(v * 1000.0) / 1000.0

    private fun evidenceConfidence(pattern: Int, sample: Int): String = when {
        pattern >= 4 && sample >= 6 -> "high"
        pattern >= 3 && sample >= 8 -> "high"
        pattern >= 2 -> "medium"
        else -> "low"
    }

    private fun medianOf(values: List<Int>): Int? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else ((sorted[mid - 1] + sorted[mid]) / 2.0).roundToInt()
    }

    private data class ReadingPoint(val glucose: Double, val atMs: Long, val label: String, val entryId: String)
    private data class Episode(
        val meal: MealKey,
        val atMs: Long,
        val startGlucose: Double,
        val endGlucose: Double?,
        val carbsG: Double,
        val insulinGiven: Double,
        val rawDose: Double,
        val activity: Boolean,
        val illness: Boolean,
        val residual: Double?,
        val certain: Boolean,
        val quality: Double,
        val outcome: String
    )

    fun compute(entriesIn: List<DomainEntry>, settings: AppSettings, beforeMs: Long): LearningState {
        val resetMs = settings.learning.resetAt?.let { JalaliCalendar.parseIsoMs(it) }
        val windowStart = beforeMs - LEARNING_WINDOW_DAYS * DAY_MS

        val seenKeys = mutableSetOf<String>()
        val entries = entriesIn.filter { e ->
            if (e.deletedAt != null || e.unverifiedImport || e.queueFailed) return@filter false
            val key = e.clientMutationId?.takeIf { it.isNotBlank() }?.let { "mut:$it" }
                ?: if (e.kind == "meal") "meal:${e.occurredAt}:${e.status}:${e.glucose}:${e.foodUnits}" else null
            if (key != null && !seenKeys.add(key)) return@filter false
            val t = JalaliCalendar.parseIsoMs(e.occurredAt) ?: return@filter false
            t < beforeMs && t >= windowStart - DAY_MS
        }.sortedBy { JalaliCalendar.parseIsoMs(it.occurredAt) ?: 0L }

        // Extract readings (ignoring context-only readings without glucoseMeasuredAt)
        val rawReadings = mutableListOf<ReadingPoint>()
        for (e in entries) {
            val atMs = JalaliCalendar.parseIsoMs(e.occurredAt) ?: continue
            when (e.kind) {
                "glucose", "meal" -> {
                    val g = e.glucose ?: continue
                    val measuredMs = e.glucoseMeasuredAt?.let { JalaliCalendar.parseIsoMs(it) }
                    val contextOnly = e.kind == "meal" && (
                        e.glucoseContextOnly ||
                            (measuredMs != null && atMs - measuredMs > 60_000L) ||
                            (e.glucoseAgeMinutes ?: 0.0) > 0.0
                        )
                    if (contextOnly && measuredMs == null) continue
                    rawReadings += ReadingPoint(g, if (contextOnly) measuredMs!! else atMs, if (contextOnly) "" else e.label, e.id)
                }
                "hypo" -> {
                    for (r in e.readings) {
                        val ms = JalaliCalendar.parseIsoMs(r.at) ?: continue
                        rawReadings += ReadingPoint(r.glucose, ms, "افت قند", e.id)
                    }
                }
            }
        }
        rawReadings.sortBy { it.atMs }
        val readings = mutableListOf<ReadingPoint>()
        for (r in rawReadings) {
            if (readings.none { it.glucose == r.glucose && r.atMs - it.atMs <= 60_000L }) readings += r
        }

        val durationMinutes = settings.snackRule.insulinDurationHours * 60.0
        var trust = 1.0
        val trustDayUse = mutableMapOf<String, Double>()
        val mealBias = mutableMapOf(
            MealKey.breakfast to 0.0,
            MealKey.lunch to 0.0,
            MealKey.dinner to 0.0,
            MealKey.snack to 0.0
        )
        val biasCount = mutableMapOf(
            MealKey.breakfast to 0,
            MealKey.lunch to 0,
            MealKey.dinner to 0,
            MealKey.snack to 0
        )
        var lateBias = 0.0
        var lateBiasCount = 0
        val episodes = mutableListOf<Episode>()
        val claimed = mutableSetOf<String>()

        for (e in entries) {
            if (e.kind != "meal") continue
            if (e.status != "injected" && e.status != "no_insulin" && e.status != "not_injected") continue
            val startGlucose = e.glucose ?: continue
            val foodUnits = e.foodUnits ?: continue
            if (foodUnits == 0.0 && !e.hasUnknownCarbs) continue
            val atMs = JalaliCalendar.parseIsoMs(e.occurredAt) ?: continue

            // Exact-ms stale exclusion: >30:00 or future >5m never teaches
            val measuredMs = e.glucoseMeasuredAt?.let { JalaliCalendar.parseIsoMs(it) }
            val isStaleStart = if (measuredMs != null) {
                (atMs - measuredMs > 30 * 60_000L) || (measuredMs > atMs + 5 * 60_000L)
            } else {
                (e.glucoseAgeMinutes ?: 0.0) > 30.0
            }
            if (e.glucoseContextOnly || isStaleStart) continue
            if (atMs < windowStart) continue
            if (resetMs != null && atMs <= resetMs) continue

            val meal = MealKey.fromString(e.meal)
            val insulinGiven = if (e.status == "injected") (e.actualUnits ?: e.finalUnits ?: 0.0) else 0.0
            val coeff = e.coefficient ?: if (settings.useFixedCoefficient) settings.fixedCoefficient else settings.coefficients.forMeal(meal)
            val rawDose = e.rawDose ?: (foodUnits * coeff)
            val prevInj = entries.filter {
                it.kind == "meal" && it.status == "injected" && it.id != e.id &&
                    (JalaliCalendar.parseIsoMs(it.occurredAt) ?: Long.MAX_VALUE) < atMs
            }.maxByOrNull { JalaliCalendar.parseIsoMs(it.occurredAt) ?: 0L }
            val prevUnits = prevInj?.let { it.actualUnits ?: it.finalUnits } ?: 0.0
            val prevMs = prevInj?.let { JalaliCalendar.parseIsoMs(it.occurredAt) }
            val activeAtMeal = if (prevUnits > 0.0 && prevMs != null) {
                prevUnits * max(0.0, 1.0 - ((atMs - prevMs) / 60_000.0) / durationMinutes).pow(2)
            } else 0.0

            val (loMin, hiMin) = if (meal == MealKey.snack) 60 to 240 else 90 to 210
            val endpoint = readings.firstOrNull { r ->
                r.entryId != e.id &&
                    !claimed.contains("${r.entryId}:${r.atMs}") &&
                    r.atMs in (atMs + loMin * 60_000L)..(atMs + hiMin * 60_000L) &&
                    r.atMs < beforeMs
            }
            if (endpoint != null) claimed += "${endpoint.entryId}:${endpoint.atMs}"

            val otherFood = endpoint != null && entries.any { o ->
                o.kind == "meal" && o.id != e.id &&
                    (JalaliCalendar.parseIsoMs(o.occurredAt) ?: 0L) in (atMs + 10 * 60_000L + 1) until endpoint.atMs &&
                    ((o.foodUnits ?: 0.0) > 0.0 || o.hasUnknownCarbs)
            }
            val hypoBetween = endpoint != null && entries.any { o ->
                o.kind == "hypo" && (JalaliCalendar.parseIsoMs(o.occurredAt) ?: 0L) in (atMs + 1) until endpoint.atMs
            }
            val certain = endpoint != null && !otherFood && !hypoBetween && !e.hasUnknownCarbs
            val perUnit = settings.correctionDivisor / max(0.1, coeff)
            val predicted = e.predictedEndGlucose ?: clamp(
                startGlucose + foodUnits * settings.correctionDivisor - insulinGiven * perUnit -
                    activeAtMeal * trust * 0.8 * perUnit + (mealBias[meal] ?: 0.0),
                40.0, 500.0
            )
            val residual = endpoint?.let { it.glucose - predicted }
            val endGlucose = endpoint?.glucose
            val outcome = when {
                endGlucose == null -> "unknown"
                endGlucose > 180.0 && (endGlucose - startGlucose > 40.0 || (residual ?: 0.0) >= 50.0) -> "high"
                endGlucose < 90.0 -> "low"
                else -> "ok"
            }
            var quality = if (certain) 1.0 else 0.0
            if (certain && (e.activity || e.illness)) quality = 0.3
            if (certain && residual != null && abs(residual) > 80.0) quality *= 0.35

            if (settings.learning.enabled && e.fatProteinHigh) {
                val late = readings.firstOrNull { r ->
                    r.entryId != e.id && r.atMs in (atMs + 180 * 60_000L)..(atMs + 300 * 60_000L) && r.atMs < beforeMs
                }
                if (late != null) {
                    val predLate = e.predictedLateGlucose ?: (startGlucose + FatProteinEngine.lateRisePredictionMgDl(e.knownFatG ?: 0.0, e.knownProteinG ?: 0.0, true, lateBias))
                    lateBias = round3(clamp(lateBias + 0.12 * clamp(late.glucose - predLate, -50.0, 50.0), -30.0, 70.0))
                    lateBiasCount += 1
                }
            }

            if (settings.learning.enabled && certain && residual != null) {
                val bounded = clamp(residual, -40.0, 40.0)
                if (!e.illness && !e.activity) {
                    mealBias[meal] = round3(clamp((mealBias[meal] ?: 0.0) + 0.2 * quality * bounded, -60.0, 60.0))
                    biasCount[meal] = (biasCount[meal] ?: 0) + 1
                }
                val trustedIob = meal == MealKey.snack && insulinGiven < rawDose - 0.01 && activeAtMeal > 0.0
                if (trustedIob && !e.illness && !e.activity) {
                    val dayKey = JalaliCalendar.tehranDayKey(atMs)
                    val used = trustDayUse[dayKey] ?: 0.0
                    val cap = min(0.04, max(0.0, 0.10 - used))
                    val delta = when (outcome) {
                        "high" -> -cap * quality
                        "low" -> cap * quality
                        else -> min(cap, (1.0 - trust) * 0.15) * quality
                    }
                    trustDayUse[dayKey] = used + abs(delta)
                    trust = round3(clamp(trust + delta, 0.65, 1.15))
                }
            }

            episodes += Episode(
                meal = meal,
                atMs = atMs,
                startGlucose = startGlucose,
                endGlucose = endGlucose,
                carbsG = foodUnits * 15.0,
                insulinGiven = insulinGiven,
                rawDose = rawDose,
                activity = e.activity,
                illness = e.illness,
                residual = residual,
                certain = certain,
                quality = quality,
                outcome = outcome
            )
        }

        val certainEps = episodes.filter { it.certain }
        val certainSnack = certainEps.filter { it.meal == MealKey.snack }
        val recentErrors = certainEps.mapNotNull { it.residual?.let { r -> abs(r).roundToInt() } }.takeLast(20)
        val mae = if (recentErrors.isNotEmpty()) recentErrors.average().roundToInt() else null
        val confidence = when {
            certainEps.size >= 8 && mae != null && mae < 45 -> "high"
            certainEps.size >= 3 -> "medium"
            else -> "low"
        }

        // Suggestions (always suggestion-only, require doctor confirmation)
        val suggestions = mutableListOf<LearningSuggestion>()
        for (meal in listOf(MealKey.breakfast, MealKey.lunch, MealKey.dinner)) {
            val eps = certainEps.filter { it.meal == meal && !it.illness && !it.activity }.takeLast(8)
            val highs = eps.filter { it.outcome == "high" }
            val lows = eps.filter { it.outcome == "low" }
            val meanRes = if (eps.isNotEmpty()) eps.mapNotNull { it.residual }.average().roundToInt() else 0
            if (highs.size >= 3 && highs.size >= eps.size * 0.4 && meanRes >= 15) {
                suggestions += LearningSuggestion(
                    id = "coef-up-${meal.name}",
                    textFa = "درباره بیشتر شدن ضریب ${meal.fa} با دکتر صحبت کنید؛ خودتان تغییرش ندهید.",
                    evidenceFa = "از ${PersianDigits.faInt(eps.size)} وعده اخیر، ${PersianDigits.faInt(highs.size)} وعده بالای ۱۸۰ تمام شد (میانگین اختلاف +${PersianDigits.faInt(meanRes)}).",
                    confidence = evidenceConfidence(highs.size, eps.size),
                    sampleCount = eps.size,
                    patternCount = highs.size,
                    expectedEffectFa = "بهبود کنترل قند دو ساعت پس از ${meal.fa}.",
                    riskFa = "تغییر خودسرانه ضریب ممکن است باعث افت قند شود."
                )
            }
            if (lows.size >= 2 && lows.size >= eps.size * 0.3 && meanRes <= -15) {
                suggestions += LearningSuggestion(
                    id = "coef-down-${meal.name}",
                    textFa = "درباره کمتر شدن ضریب ${meal.fa} با دکتر صحبت کنید؛ خودتان تغییرش ندهید.",
                    evidenceFa = "از ${PersianDigits.faInt(eps.size)} وعده اخیر، ${PersianDigits.faInt(lows.size)} وعده زیر ۹۰ تمام شد.",
                    confidence = evidenceConfidence(lows.size, eps.size),
                    sampleCount = eps.size,
                    patternCount = lows.size,
                    expectedEffectFa = "کاهش خطر افت قند پس از ${meal.fa}.",
                    riskFa = "کاهش ضریب بدون هماهنگی پزشک ممکن است قند را بالا ببرد."
                )
            }
        }

        // Activity-related low pattern (ISPAD 2022 Exercise)
        val actEps = episodes.filter { it.activity && it.endGlucose != null && !it.illness }.takeLast(8)
        val lowGate = max(settings.hypoThreshold + 20.0, 90.0)
        val actLows = actEps.filter { (it.endGlucose ?: 999.0) < lowGate }
        if (actEps.size >= 2 && actLows.size >= 2 && actLows.size >= actEps.size * 0.5) {
            suggestions += LearningSuggestion(
                id = "activity-low-pattern",
                textFa = "پس از بازی یا فعالیت، قند چند بار پایین رفته است؛ درباره کاهش موقت انسولین یا میان‌وعده قبل فعالیت با دکتر صحبت کنید.",
                evidenceFa = "از ${PersianDigits.faInt(actEps.size)} وعده اخیر همراه با فعالیت، ${PersianDigits.faInt(actLows.size)} مورد زیر ${PersianDigits.faNumber(lowGate, 0)} تمام شد.",
                confidence = evidenceConfidence(actLows.size, actEps.size),
                sampleCount = actEps.size,
                patternCount = actLows.size,
                expectedEffectFa = "کاهش خطر افت قند حین یا بعد از فعالیت بدنی.",
                riskFa = "کاهش بدون هماهنگی پزشک ممکن است قند را بالا ببرد.",
                citationFa = "ISPAD 2022 Exercise Guidelines"
            )
        }

        // Bedtime high pattern
        val recentReadings = readings.filter { it.atMs >= beforeMs - 14 * DAY_MS }
        val bedtimeRecent = recentReadings.filter { it.label == "قبل خواب" }.takeLast(7)
        val bedtimeHighs = bedtimeRecent.filter { it.glucose > 180.0 }
        if (bedtimeRecent.size >= 3 && bedtimeHighs.size >= 3 && !bedtimeRecent.takeLast(3).all { it.glucose <= 180.0 }) {
            suggestions += LearningSuggestion(
                id = "bedtime-high-pattern",
                textFa = "قند قبل خواب چند شب بالاست؛ وعده شام و میان‌وعده آخر شب را با دکتر بررسی کنید.",
                evidenceFa = "از ${PersianDigits.faInt(bedtimeRecent.size)} تست قبل خواب اخیر، ${PersianDigits.faInt(bedtimeHighs.size)} تست بالای ۱۸۰ بوده است.",
                confidence = evidenceConfidence(bedtimeHighs.size, bedtimeRecent.size),
                sampleCount = bedtimeRecent.size,
                patternCount = bedtimeHighs.size,
                expectedEffectFa = "کمک به شروع آرام‌تر قند در ابتدای شب.",
                riskFa = "تغییر خودسرانه شام یا انسولین شب خطر افت قند شبانه دارد."
            )
        }

        val hypoCount14d = entries.count {
            it.kind == "hypo" && (JalaliCalendar.parseIsoMs(it.occurredAt) ?: 0L) >= beforeMs - 14 * DAY_MS
        }

        val resInts = certainEps.mapNotNull { it.residual?.roundToInt() }
        val med = medianOf(resInts)
        val mad = med?.let { m -> medianOf(resInts.map { abs(it - m) }) }
        var wSum = 0.0
        var wTotal = 0.0
        for (ep in certainEps) {
            val r = ep.residual ?: continue
            val ageDays = max(0.0, (beforeMs - ep.atMs) / DAY_MS.toDouble())
            val w = 0.5.pow(ageDays / 10.0) * ep.quality
            wSum += r * w
            wTotal += w
        }
        val dataState = when {
            certainEps.size >= 8 -> "enough"
            certainEps.size >= 3 -> "building"
            else -> "insufficient"
        }
        val shrunkMealBias = mealBias.mapValues { (m, b) ->
            val n = biasCount[m] ?: 0
            round3(b * n / (n + 2.0))
        }
        val hasSimilarHigh = certainSnack.takeLast(5).any {
            it.quality >= 0.9 && it.insulinGiven < it.rawDose - 0.01 &&
                it.outcome == "high" && beforeMs - it.atMs <= 14 * DAY_MS
        }

        return LearningState(
            enabled = settings.learning.enabled,
            iobTrust = if (settings.learning.enabled) trust else 1.0,
            certainEpisodes = certainEps.size,
            certainSnackEpisodes = certainSnack.size,
            meanAbsError = mae,
            confidence = confidence,
            mealBias = shrunkMealBias,
            lateFatProteinBias = if (lateBiasCount > 0) round3(lateBias * lateBiasCount / (lateBiasCount + 2.0)) else 0.0,
            hasSimilarHighSnack = hasSimilarHigh,
            dataState = dataState,
            suggestions = if (settings.learning.enabled) suggestions else emptyList(),
            robustStats = RobustStats(
                sampleCount = resInts.size,
                medianResidual = med,
                madResidual = mad,
                weightedMeanResidual = if (wTotal > 0.0) (wSum / wTotal).roundToInt() else null,
                insufficientMessageFa = if (dataState == "insufficient") {
                    "هنوز داده کافی برای نتیجه‌گیری وجود ندارد (حداقل ۳ وعده کامل با تست بعدی لازم است). فعلاً فقط با دستور پزشک ادامه دهید."
                } else null
            ),
            hypoCount14d = hypoCount14d
        )
    }

    fun snackBiasUnits(state: LearningState, correctionDivisor: Double, snackCoefficient: Double): Double {
        if (state.certainSnackEpisodes < 2) return 0.0
        val perUnit = correctionDivisor / max(0.1, snackCoefficient)
        return clamp((state.mealBias[MealKey.snack] ?: 0.0) / perUnit, -0.5, 1.0)
    }
}
