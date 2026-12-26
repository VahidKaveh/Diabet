package ir.example.diabetesnative.domain

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.round

enum class DoseOutcome { hypo, no_separate, normal, recheck, ask }

data class DoseExplanation(
    val countedFa: String,
    val formulaFa: String,
    val whyFa: String,
    val uncertainFa: String,
    val citationFa: String
)

data class DoseContext(
    val activeInsulin: Double = 0.0,
    val fatProteinExtraUnits: Double = 0.0,
    val glucoseContextOnly: Boolean = false,
    val glucoseMeasuredAtIso: String? = null,
    val sickDay: Boolean = false,
    val activity: Boolean = false,
    val hasUnknownCarbs: Boolean = false,
    val freeAllowanceCarbsG: Double = 0.0,
    val snackNoSeparateMessageFa: String? = null
)

data class DoseResult(
    val outcome: DoseOutcome,
    val meal: MealKey,
    val glucose: Double,
    val foodUnits: Double,
    val coefficient: Double,
    val foodDose: Double,
    val correctionUnits: Double,
    val rawDose: Double,
    val activeSubtracted: Double,
    val roundedBaseUnits: Double,
    val fatExtraUnits: Double,
    val finalUnits: Double,
    val titleFa: String,
    val messageFa: String,
    val warningsFa: List<String>,
    val ketoneWarningFa: String?,
    val duplicateWarningFa: String?,
    val askReasonFa: String?,
    val explanation: DoseExplanation
)

/**
 * Exact Kotlin port of client/src/dose-engine.ts.
 * Includes ISPAD/ADA Persian explanations, pen-step rounding, exact-threshold confirmation guard,
 * fat/protein extra units added AFTER rounding (exempt from snack IOB subtraction), and >400 typo guard.
 */
object DoseEngine {
    const val GRAMS_PER_FOOD_UNIT = 15.0

    /** Converts nutrition-label total carbohydrate into food units (15 g = 1 unit). Explicit 0 allowed. */
    fun labelFoodUnits(carbsG: Double?, labelAmount: Double?, eatenAmount: Double?): Double? {
        if (carbsG == null || labelAmount == null || eatenAmount == null) return null
        if (!carbsG.isFinite() || !labelAmount.isFinite() || !eatenAmount.isFinite()) return null
        if (carbsG < 0.0 || carbsG > 1000.0 || labelAmount <= 0.0 || eatenAmount <= 0.0) return null
        val eatenCarbs = carbsG * (eatenAmount / labelAmount)
        return round((eatenCarbs / GRAMS_PER_FOOD_UNIT) * 100.0) / 100.0
    }

    private fun round2(v: Double): Double = round(v * 100.0) / 100.0

    private fun roundToStep(value: Double, step: Double, roundUpExact: Boolean): Double {
        if (value <= 0.0) return 0.0
        val safeStep = if (step.isFinite() && step > 0.0) step else 0.5
        val ratio = value / safeStep
        val nearestHalf = floor(ratio) + 0.5
        val units = if (abs(ratio - nearestHalf) < 1e-9) {
            if (roundUpExact) ceil(ratio) else floor(ratio)
        } else {
            round(ratio)
        }
        return round2(max(0.0, units * safeStep))
    }

    fun calculate(
        glucose: Double,
        foodUnits: Double,
        meal: MealKey,
        settings: AppSettings,
        ctx: DoseContext = DoseContext(),
        recentInjectionMinutesAgo: Int? = null,
        snackDecision: SnackDecision? = null
    ): DoseResult {
        val warnings = mutableListOf<String>()
        val safeStep = if (settings.roundingStep.isFinite() && settings.roundingStep > 0.0) settings.roundingStep else 0.5
        val coeff = if (settings.useFixedCoefficient) settings.fixedCoefficient else settings.coefficients.forMeal(meal)
        val corrCoeff = settings.correctionCoefficient ?: coeff
        val safeDivisor = if (settings.correctionDivisor.isFinite() && settings.correctionDivisor > 0.0) settings.correctionDivisor else 50.0
        val roundUpExact = settings.exactThresholdBehavior == "up" && settings.exactThresholdDoctorConfirmed

        // Basic sanity / typo alerts
        if (!glucose.isFinite() || glucose < 20.0 || glucose > 800.0) {
            return DoseResult(
                outcome = DoseOutcome.ask,
                meal = meal,
                glucose = glucose,
                foodUnits = foodUnits,
                coefficient = coeff,
                foodDose = 0.0,
                correctionUnits = 0.0,
                rawDose = 0.0,
                activeSubtracted = 0.0,
                roundedBaseUnits = 0.0,
                fatExtraUnits = 0.0,
                finalUnits = 0.0,
                titleFa = "قند واردشده معتبر نیست",
                messageFa = "عدد قند را دوباره بررسی کن و یک مقدار بین ۲۰ تا ۸۰۰ وارد کن.",
                warningsFa = listOf("قند نامعتبر است؛ محاسبه انجام نشد."),
                ketoneWarningFa = null,
                duplicateWarningFa = null,
                askReasonFa = "عدد قند خارج از بازه واقعی است.",
                explanation = DoseExplanation(
                    countedFa = "عدد قند قابل قبول نیست.",
                    formulaFa = "محاسبه متوقف شد.",
                    whyFa = "برای ایمنی کودک با عدد نامعتبر دوز پیشنهاد نمی‌شود.",
                    uncertainFa = "قند واقعی هنوز مشخص نیست.",
                    citationFa = Standards.ISPAD_ADA_CITATION_FA
                )
            )
        }
        if (glucose > 400.0) {
            warnings += "قند بالای ۴۰۰ ثبت شده؛ یک بار دیگر عدد دستگاه را بررسی کن که اشتباه تایپی نباشد."
        }
        if (ctx.hasUnknownCarbs) {
            warnings += "کربوهیدرات یکی از خوراکی‌ها نامشخص است و صفر حساب نشده؛ دوز کامل نیست."
        }
        if (ctx.sickDay) {
            warnings += "روز بیماری فعال است؛ کتون را بررسی کن و با برنامه پزشک پیش برو."
        }
        if (ctx.activity) {
            warnings += "فعالیت بدنی علامت‌گذاری شده؛ خطر افت قند حین یا بعد از بازی را در نظر بگیر."
        }

        val dupMinutes = (settings.duplicateHours * 60.0).toInt()
        val duplicateWarning = if (recentInjectionMinutesAgo != null && recentInjectionMinutesAgo in 0 until dupMinutes) {
            "هشدار دوز تکراری: ${PersianDigits.faInt(recentInjectionMinutesAgo)} دقیقه پیش انسولین سریع ثبت شده است."
        } else null

        val ketoneWarning = if (glucose >= settings.ketoneThreshold) {
            if (ctx.glucoseContextOnly) {
                "قند قبلی (${PersianDigits.faNumber(glucose, 0)}) در محدوده بالای آستانه کتون بوده؛ چون این تست تازه نیست، برای تصمیم درباره کتون یک قند تازه بگیر."
            } else {
                "قند به آستانه بررسی کتون (${PersianDigits.faInt(settings.ketoneThreshold)}) رسیده است؛ راهنمای کتون را در صفحه قند ببین."
            }
        } else null

        // Hypo always overrides food calculation
        if (glucose < settings.hypoThreshold) {
            val treatGrams = Standards.hypoTreatmentGrams(settings.childWeightKg)
            val sickHypoNote = if (ctx.sickDay) " چون روز بیماری است، پس از رفع افت قند، کتون را هم بررسی کن." else ""
            return DoseResult(
                outcome = DoseOutcome.hypo,
                meal = meal,
                glucose = glucose,
                foodUnits = foodUnits,
                coefficient = coeff,
                foodDose = 0.0,
                correctionUnits = 0.0,
                rawDose = 0.0,
                activeSubtracted = 0.0,
                roundedBaseUnits = 0.0,
                fatExtraUnits = 0.0,
                finalUnits = 0.0,
                titleFa = "افت قند! اول قند را بالا بیاور",
                messageFa = "الان انسولین نزن. حدود ${PersianDigits.faInt(treatGrams)} گرم کربوهیدرات سریع‌اثر بده (طبق برنامه پزشک) و ${PersianDigits.faInt(settings.hypoMinutes)} دقیقه دیگر قند را دوباره بگیر.$sickHypoNote",
                warningsFa = warnings,
                ketoneWarningFa = if (ctx.sickDay) "در روز بیماری حتی با افت قند، کتون را بررسی کن." else null,
                duplicateWarningFa = duplicateWarning,
                askReasonFa = null,
                explanation = DoseExplanation(
                    countedFa = "قند ${PersianDigits.faNumber(glucose, 0)} پایین‌تر از حد افت پزشک (${PersianDigits.faNumber(settings.hypoThreshold, 0)}) است.",
                    formulaFa = "در افت قند: ۰ واحد انسولین؛ درمان سریع حدود ۰٫۳ گرم به‌ازای هر کیلوگرم (حداکثر ۱۵ گرم).",
                    whyFa = "بالا آوردن سریع قند همیشه بر تزریق وعده اولویت دارد.",
                    uncertainFa = if (settings.childWeightKg == null) "وزن کودک ثبت نشده؛ ۱۵ گرم استاندارد در نظر گرفته شد." else "پس از ${PersianDigits.faInt(settings.hypoMinutes)} دقیقه حتماً تست دوباره بگیر.",
                    citationFa = Standards.ISPAD_ADA_CITATION_FA
                )
            )
        }

        // Unknown carb never silently becomes zero
        if (ctx.hasUnknownCarbs && foodUnits <= 0.0) {
            return DoseResult(
                outcome = DoseOutcome.ask,
                meal = meal,
                glucose = glucose,
                foodUnits = foodUnits,
                coefficient = coeff,
                foodDose = 0.0,
                correctionUnits = 0.0,
                rawDose = 0.0,
                activeSubtracted = 0.0,
                roundedBaseUnits = 0.0,
                fatExtraUnits = 0.0,
                finalUnits = 0.0,
                titleFa = "کربوهیدرات نامشخص است",
                messageFa = "چون کربوهیدرات خوراکی مشخص نیست و صفر حساب نمی‌شود، قبل از تزریق از ${settings.askContactName.ifBlank { "مدیر یا پزشک" }} بپرس یا مقدار برچسب را وارد کن.",
                warningsFa = warnings,
                ketoneWarningFa = ketoneWarning,
                duplicateWarningFa = duplicateWarning,
                askReasonFa = "کربوهیدرات نامشخص است.",
                explanation = DoseExplanation(
                    countedFa = "مقدار کربوهیدرات مشخص نشده است.",
                    formulaFa = "محاسبه دوز غذا تا مشخص‌شدن کربوهیدرات متوقف شد.",
                    whyFa = "فرض صفر برای کربوهیدرات نامعلوم ممکن است باعث قند بالای شدید شود.",
                    uncertainFa = "برچسب یا مقدار دقیق غذا را اضافه کن.",
                    citationFa = Standards.ISPAD_ADA_CITATION_FA
                )
            )
        }

        val foodDose = round2(max(0.0, foodUnits) * coeff)
        val correctionUnits = if (ctx.glucoseContextOnly) {
            0.0
        } else if (glucose > settings.threshold) {
            round2(((glucose - settings.threshold) / safeDivisor) * corrCoeff)
        } else {
            0.0
        }
        val rawDose = round2(foodDose + correctionUnits)

        // Fat/protein extra insulin is rounded UP to pen step and added AFTER main rounding,
        // exempt from snack active-insulin subtraction.
        val fatExtraStep = if (ctx.fatProteinExtraUnits > 0.0 && ctx.fatProteinExtraUnits.isFinite()) {
            round2(ceil(ctx.fatProteinExtraUnits / safeStep - 1e-9) * safeStep)
        } else 0.0

        // Zero food and zero correction -> no separate insulin
        if (foodUnits <= 0.0 && correctionUnits <= 0.0 && fatExtraStep <= 0.0) {
            return DoseResult(
                outcome = DoseOutcome.no_separate,
                meal = meal,
                glucose = glucose,
                foodUnits = 0.0,
                coefficient = coeff,
                foodDose = 0.0,
                correctionUnits = 0.0,
                rawDose = 0.0,
                activeSubtracted = 0.0,
                roundedBaseUnits = 0.0,
                fatExtraUnits = 0.0,
                finalUnits = 0.0,
                titleFa = "انسولین جدا لازم نیست",
                messageFa = if (ctx.glucoseContextOnly) {
                    "این خوراکی واحد صفر است و اصلاحی هم حساب نشد."
                } else {
                    "قند در بازه بدون اصلاحی است و کربوهیدرات حساب‌شده صفر است."
                },
                warningsFa = warnings,
                ketoneWarningFa = ketoneWarning,
                duplicateWarningFa = duplicateWarning,
                askReasonFa = null,
                explanation = DoseExplanation(
                    countedFa = "${PersianDigits.faNumber(foodUnits, 2)} واحد غذا؛ قند ${PersianDigits.faNumber(glucose, 0)}.",
                    formulaFa = "۰ × ${PersianDigits.faNumber(coeff, 2)} + ۰ اصلاحی = ۰ واحد.",
                    whyFa = "نه کربوهیدرات حساب‌شده وجود دارد و نه نیاز به اصلاحی.",
                    uncertainFa = if (ctx.freeAllowanceCarbsG > 0.0) "مجموع کربوهیدرات خوراکی‌های کم‌کربوهیدرات (${PersianDigits.faNumber(ctx.freeAllowanceCarbsG, 1)} گرم) زیر سقف آزاد بوده است." else "اگر خوراکی دیگری اضافه می‌شود، کل را با هم ثبت کن.",
                    citationFa = Standards.ISPAD_ADA_CITATION_FA
                )
            )
        }

        // Snack rule integration (suggestion or doctor-confirmed subtraction)
        if (meal == MealKey.snack && snackDecision != null && snackDecision.applied && !ctx.hasUnknownCarbs) {
            if (snackDecision.noSeparate) {
                val finalUnits = fatExtraStep
                return DoseResult(
                    outcome = if (finalUnits > 0.0) DoseOutcome.normal else DoseOutcome.no_separate,
                    meal = meal,
                    glucose = glucose,
                    foodUnits = foodUnits,
                    coefficient = coeff,
                    foodDose = foodDose,
                    correctionUnits = correctionUnits,
                    rawDose = rawDose,
                    activeSubtracted = rawDose,
                    roundedBaseUnits = 0.0,
                    fatExtraUnits = fatExtraStep,
                    finalUnits = finalUnits,
                    titleFa = if (finalUnits > 0.0) "دوز پیشنهادی: ${PersianDigits.faNumber(finalUnits, 2)} واحد" else "انسولین جدا لازم نیست",
                    messageFa = snackDecision.reasonFa,
                    warningsFa = warnings + snackDecision.warningsFa,
                    ketoneWarningFa = ketoneWarning,
                    duplicateWarningFa = duplicateWarning,
                    askReasonFa = null,
                    explanation = DoseExplanation(
                        countedFa = "${PersianDigits.faNumber(foodUnits, 2)} واحد غذا (${PersianDigits.faNumber(foodUnits * GRAMS_PER_FOOD_UNIT, 1)} گرم کربوهیدرات)؛ قند ${PersianDigits.faNumber(glucose, 0)}؛ انسولین فعال حدود ${PersianDigits.faNumber(snackDecision.effectiveIob, 2)} واحد.",
                        formulaFa = "خام ${PersianDigits.faNumber(rawDose, 2)} واحد؛ تحت پوشش انسولین فعال طبق قاعده تأییدشده میان‌وعده.",
                        whyFa = snackDecision.reasonFa,
                        uncertainFa = if (snackDecision.warningsFa.isNotEmpty()) snackDecision.warningsFa.joinToString(" ") else "دو ساعت بعد قند را دوباره بگیر.",
                        citationFa = Standards.ISPAD_ADA_CITATION_FA
                    )
                )
            }
            val reducedBase = max(0.0, rawDose - snackDecision.iobSubtracted)
            val roundedBase = roundToStep(reducedBase, safeStep, roundUpExact)
            val finalUnits = round2(roundedBase + fatExtraStep)
            return DoseResult(
                outcome = if (finalUnits > 0.0) DoseOutcome.normal else DoseOutcome.no_separate,
                meal = meal,
                glucose = glucose,
                foodUnits = foodUnits,
                coefficient = coeff,
                foodDose = foodDose,
                correctionUnits = correctionUnits,
                rawDose = rawDose,
                activeSubtracted = snackDecision.iobSubtracted,
                roundedBaseUnits = roundedBase,
                fatExtraUnits = fatExtraStep,
                finalUnits = finalUnits,
                titleFa = "دوز پیشنهادی میان‌وعده: ${PersianDigits.faNumber(finalUnits, 2)} واحد",
                messageFa = snackDecision.reasonFa,
                warningsFa = warnings + snackDecision.warningsFa,
                ketoneWarningFa = ketoneWarning,
                duplicateWarningFa = duplicateWarning,
                askReasonFa = null,
                explanation = DoseExplanation(
                    countedFa = "${PersianDigits.faNumber(foodUnits, 2)} واحد غذا؛ ضریب ${PersianDigits.faNumber(coeff, 2)}؛ اصلاحی ${PersianDigits.faNumber(correctionUnits, 2)}؛ کسر انسولین فعال ${PersianDigits.faNumber(snackDecision.iobSubtracted, 2)}.",
                    formulaFa = "(${PersianDigits.faNumber(foodUnits, 2)} × ${PersianDigits.faNumber(coeff, 2)} + ${PersianDigits.faNumber(correctionUnits, 2)} - ${PersianDigits.faNumber(snackDecision.iobSubtracted, 2)}) گرد‌شده با گام ${PersianDigits.faNumber(safeStep, 2)}" +
                        if (fatExtraStep > 0.0) " + ${PersianDigits.faNumber(fatExtraStep, 2)} اثر دیررس" else "",
                    whyFa = snackDecision.reasonFa,
                    uncertainFa = if (ctx.hasUnknownCarbs) "کربوهیدرات نامشخص دارد." else "تست دو ساعت بعد برای ارزیابی واقعی مهم است.",
                    citationFa = Standards.ISPAD_ADA_CITATION_FA
                )
            )
        }

        // Standard main-meal or unreduced snack calculation
        val roundedBase = roundToStep(rawDose, safeStep, roundUpExact)
        val finalUnits = round2(roundedBase + fatExtraStep)
        val askReason = if (finalUnits > 15.0) "دوز پیشنهادی بالاتر از ۱۵ واحد است؛ قبل از تزریق با پزشک یا مدیر بررسی کن." else null
        val outcome = when {
            askReason != null -> DoseOutcome.ask
            finalUnits <= 0.0 -> DoseOutcome.no_separate
            else -> DoseOutcome.normal
        }
        val extraWarnings = if (snackDecision != null && !snackDecision.applied && snackDecision.reasonFa.isNotBlank()) {
            warnings + snackDecision.reasonFa
        } else warnings

        val countedFa = "${PersianDigits.faNumber(foodUnits, 2)} واحد غذا (${PersianDigits.faNumber(foodUnits * GRAMS_PER_FOOD_UNIT, 1)} گرم کربوهیدرات)؛ قند ${PersianDigits.faNumber(glucose, 0)}" +
            if (ctx.glucoseContextOnly) " (قند قبلی؛ در اصلاحی حساب نشد)" else ""
        val formulaFa = buildString {
            append("${PersianDigits.faNumber(foodUnits, 2)} × ${PersianDigits.faNumber(coeff, 2)} = ${PersianDigits.faNumber(foodDose, 2)}")
            if (correctionUnits > 0.0) {
                append(" + اصلاحی ((${PersianDigits.faNumber(glucose, 0)} - ${PersianDigits.faNumber(settings.threshold, 0)}) ÷ ${PersianDigits.faNumber(safeDivisor, 0)} × ${PersianDigits.faNumber(corrCoeff, 2)} = ${PersianDigits.faNumber(correctionUnits, 2)})")
            }
            append(" ← گرد‌شده با گام ${PersianDigits.faNumber(safeStep, 2)}: ${PersianDigits.faNumber(roundedBase, 2)}")
            if (fatExtraStep > 0.0) append(" + ${PersianDigits.faNumber(fatExtraStep, 2)} اثر دیررس")
            append(" = ${PersianDigits.faNumber(finalUnits, 2)} واحد")
        }

        return DoseResult(
            outcome = outcome,
            meal = meal,
            glucose = glucose,
            foodUnits = foodUnits,
            coefficient = coeff,
            foodDose = foodDose,
            correctionUnits = correctionUnits,
            rawDose = rawDose,
            activeSubtracted = 0.0,
            roundedBaseUnits = roundedBase,
            fatExtraUnits = fatExtraStep,
            finalUnits = finalUnits,
            titleFa = when (outcome) {
                DoseOutcome.ask -> "قبل از تزریق بررسی کن (${PersianDigits.faNumber(finalUnits, 2)} واحد)"
                DoseOutcome.no_separate -> "انسولین جدا لازم نیست"
                else -> "دوز پیشنهادی: ${PersianDigits.faNumber(finalUnits, 2)} واحد"
            },
            messageFa = when {
                askReason != null -> askReason
                ctx.glucoseContextOnly -> "این دوز فقط برای غذا حساب شده و قند قبلی در اصلاحی وارد نشده است."
                else -> "مقدار غذا و قند طبق برنامه پزشک حساب شد؛ ${PersianDigits.formatDurationFa(settings.twoHourMinutes)} بعد قند را دوباره بگیر."
            },
            warningsFa = extraWarnings,
            ketoneWarningFa = ketoneWarning,
            duplicateWarningFa = duplicateWarning,
            askReasonFa = askReason,
            explanation = DoseExplanation(
                countedFa = countedFa,
                formulaFa = formulaFa,
                whyFa = if (correctionUnits > 0.0) "هم کربوهیدرات غذا و هم بخش اصلاحی قند بالای مرز حساب شد." else "دوز فقط بر اساس کربوهیدرات غذا و ضریب ${meal.fa} حساب شد.",
                uncertainFa = if (ctx.hasUnknownCarbs) "بخشی از کربوهیدرات نامشخص بوده است." else if (ctx.glucoseContextOnly) "قند تازه برای بخش اصلاحی موجود نبود." else "همیشه به حال عمومی کودک و زمان تست بعدی توجه کن.",
                citationFa = Standards.ISPAD_ADA_CITATION_FA
            )
        )
    }
}
