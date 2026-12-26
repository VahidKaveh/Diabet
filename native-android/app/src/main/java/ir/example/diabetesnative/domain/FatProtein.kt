package ir.example.diabetesnative.domain

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.roundToInt

enum class FatProteinLevel(val fa: String) {
    low("کم"),
    moderate("متوسط"),
    high("زیاد"),
    unknown("نامشخص")
}

@Serializable
data class FatProteinSettings(
    val enabled: Boolean = true,
    val lateCheckEnabled: Boolean = true,
    val lateCheckMinutes: Int = 210,
    val doseAdjustmentEnabled: Boolean = false,
    val doctorConfirmed: Boolean = false,
    val extraInsulinUnits: Double = 0.0
)

data class FatProteinItemInput(
    val name: String = "",
    val fatPerReferenceG: Double?,
    val proteinPerReferenceG: Double?,
    val factor: Double,
    val tipFa: String? = null,
    val tipDone: Boolean = false,
    val tipFatReduction: Double = 0.0,
    val tipProteinReduction: Double = 0.0
)

data class FatProteinSummary(
    val fatG: Double?,
    val proteinG: Double?,
    val knownFatG: Double,
    val knownProteinG: Double,
    val unknownCount: Int,
    val level: FatProteinLevel,
    val high: Boolean,
    val manualHigh: Boolean,
    val tipDoneCount: Int,
    val tipCount: Int,
    val tipReduction: Double,
    val lateCheckMinutes: Int,
    val extraInsulinUnits: Double,
    val messageFa: String,
    val unknownMessageFa: String,
    val detailFa: String,
    val settings: FatProteinSettings
)

data class BedtimeFatProteinAdvice(
    val messageFa: String,
    val suggestionsFa: List<String>,
    val minutesToBedtime: Int,
    val lateCheckMinutes: Int
)

/**
 * Exact Kotlin port of client/src/fat-protein.ts.
 * Carbohydrate stays the dose driver; extra insulin is zero unless every explicit doctor gate is on.
 */
object FatProteinEngine {
    val DEFAULT = FatProteinSettings()

    private fun round1(v: Double): Double = round(v * 10.0) / 10.0
    private fun validGram(v: Double?): Boolean = v != null && v.isFinite() && v >= 0.0 && v <= 1000.0

    fun levelFor(fatG: Double, proteinG: Double): FatProteinLevel {
        val fatShare = if (fatG + proteinG > 0.0) fatG / (fatG + proteinG) else 0.0
        return when {
            fatG >= 20.0 || (fatG >= 12.0 && fatShare >= 0.25) -> FatProteinLevel.high
            fatG >= 5.0 || proteinG >= 15.0 -> FatProteinLevel.moderate
            else -> FatProteinLevel.low
        }
    }

    fun extraUnits(high: Boolean, settings: FatProteinSettings): Double {
        if (!settings.enabled || !high || !settings.doseAdjustmentEnabled || !settings.doctorConfirmed) {
            return 0.0
        }
        val u = settings.extraInsulinUnits
        return if (u.isFinite() && u > 0.0 && u <= 5.0) u else 0.0
    }

    fun summarize(
        items: List<FatProteinItemInput>,
        settingsIn: FatProteinSettings? = null,
        manualHigh: Boolean = false
    ): FatProteinSummary {
        val raw = settingsIn ?: DEFAULT
        val configuredLateMinutes = raw.lateCheckMinutes.coerceIn(180, 300)
        val settings = raw.copy(lateCheckMinutes = configuredLateMinutes)

        var knownFatG = 0.0
        var knownProteinG = 0.0
        var unknownCount = 0
        var tipDoneCount = 0
        var tipCount = 0
        var fatBeforeTips = 0.0
        var fatRemovedByTips = 0.0

        for (item in items) {
            val factor = if (item.factor.isFinite() && item.factor > 0.0) item.factor else 0.0
            if (!item.tipFa.isNullOrBlank()) tipCount += 1
            if (item.tipDone) tipDoneCount += 1
            val fatReduction = if (item.tipDone) item.tipFatReduction.coerceIn(0.0, 0.85) else 0.0
            val proteinReduction = if (item.tipDone) item.tipProteinReduction.coerceIn(0.0, 0.5) else 0.0

            val fatOk = validGram(item.fatPerReferenceG)
            val proOk = validGram(item.proteinPerReferenceG)
            if (!fatOk || !proOk) {
                unknownCount += 1
                if (fatOk) {
                    val before = item.fatPerReferenceG!! * factor
                    fatBeforeTips += before
                    fatRemovedByTips += before * fatReduction
                    knownFatG += before * (1.0 - fatReduction)
                }
                if (proOk) {
                    knownProteinG += item.proteinPerReferenceG!! * factor * (1.0 - proteinReduction)
                }
                continue
            }
            val beforeFat = item.fatPerReferenceG!! * factor
            fatBeforeTips += beforeFat
            fatRemovedByTips += beforeFat * fatReduction
            knownFatG += beforeFat * (1.0 - fatReduction)
            knownProteinG += item.proteinPerReferenceG!! * factor * (1.0 - proteinReduction)
        }

        knownFatG = round1(knownFatG)
        knownProteinG = round1(knownProteinG)
        val knownLevel = levelFor(knownFatG, knownProteinG)
        val high = settings.enabled && (manualHigh || knownLevel == FatProteinLevel.high)
        val level = when {
            !settings.enabled -> if (unknownCount > 0) FatProteinLevel.unknown else knownLevel
            high -> FatProteinLevel.high
            unknownCount > 0 -> FatProteinLevel.unknown
            else -> knownLevel
        }
        val tipReduction = if (fatBeforeTips > 0.0) {
            round((fatRemovedByTips / fatBeforeTips) * 1000.0) / 1000.0
        } else 0.0
        val effectiveLateMinutes = max(180, configuredLateMinutes - (tipReduction * 60.0).roundToInt())
        val extraInsulinUnits = extraUnits(high, settings)
        val messageFa = if (settings.enabled && high) {
            "ممکن است قند دیرتر بالا برود؛ حدود ۳ ساعت بعد یک تست بگیر."
        } else ""
        val unknownMessageFa = if (settings.enabled && unknownCount > 0) {
            "چربی یا پروتئین یکی از خوراکی‌ها روی برچسب معلوم نیست؛ اثر دیررس نامشخص است و صفر حساب نشده است."
        } else ""
        val detailFa = if (unknownCount > 0) {
            "چربی و پروتئینِ معلوم دست‌کم حدود ${PersianDigits.faNumber(knownFatG, 1)} و ${PersianDigits.faNumber(knownProteinG, 1)} گرم است؛ ${PersianDigits.faInt(unknownCount)} خوراکی نامشخص دارد."
        } else {
            "چربی حدود ${PersianDigits.faNumber(knownFatG, 1)} گرم و پروتئین حدود ${PersianDigits.faNumber(knownProteinG, 1)} گرم؛ سطح اثر دیررس: ${level.fa}."
        }
        return FatProteinSummary(
            fatG = if (unknownCount > 0) null else knownFatG,
            proteinG = if (unknownCount > 0) null else knownProteinG,
            knownFatG = knownFatG,
            knownProteinG = knownProteinG,
            unknownCount = unknownCount,
            level = level,
            high = high,
            manualHigh = manualHigh,
            tipDoneCount = tipDoneCount,
            tipCount = tipCount,
            tipReduction = tipReduction,
            lateCheckMinutes = effectiveLateMinutes,
            extraInsulinUnits = extraInsulinUnits,
            messageFa = messageFa,
            unknownMessageFa = unknownMessageFa,
            detailFa = detailFa,
            settings = settings
        )
    }

    fun lateRisePredictionMgDl(
        knownFatG: Double,
        knownProteinG: Double,
        high: Boolean,
        learnedBias: Double = 0.0
    ): Int {
        if (!high) return 0
        val score = knownFatG + knownProteinG * 0.6
        val base = min(70.0, max(15.0, (score - 12.0) * 1.6))
        return min(110.0, max(0.0, base + learnedBias)).roundToInt()
    }

    fun bedtimeAdvice(
        entryIso: String,
        bedtimeTime: String,
        glucose: Double?,
        foodUnits: Double,
        summaryHigh: Boolean,
        lateCheckMinutes: Int
    ): BedtimeFatProteinAdvice? {
        if (!summaryHigh || foodUnits < 1.0) return null
        val parts = JalaliCalendar.tehranParts(entryIso) ?: return null
        val segs = bedtimeTime.split(":")
        val bh = segs.getOrNull(0)?.toIntOrNull() ?: 22
        val bm = segs.getOrNull(1)?.toIntOrNull() ?: 0
        var minutesToBedtime = (bh * 60 + bm) - parts.minutesOfDay
        if (minutesToBedtime < -720) minutesToBedtime += 1440
        if (minutesToBedtime > 180 || minutesToBedtime < -120) return null
        val lowGlucose = glucose != null && glucose < 90.0
        val highGlucose = glucose != null && glucose >= 180.0
        val suggestions = if (lowGlucose) {
            listOf(
                "گرسنه نماند؛ همین خوراکی یا یک جایگزین سیرکننده کم‌چرب بخورد.",
                "قبل خواب قند را بگیر و آلارم دیررس را نگه دار."
            )
        } else {
            listOf(
                if (highGlucose) {
                    "اگر می‌شود مقدار کمتر، یا جایگزین کم‌چرب و سیرکننده مثل ماست کم‌چرب، تخم‌مرغ، پنیر کم‌چرب یا سبزی با پروتئین کم‌چرب."
                } else {
                    "اگر می‌شود مقدار کمتر، یا جایگزین کم‌چرب و سیرکننده؛ گرسنه نماند."
                },
                if (minutesToBedtime > 45) "اگر می‌شود همین حالا بخورد، نه نزدیک‌تر به خواب." else "قبل خواب قند را بگیر.",
                "آلارم اندازه‌گیری دیررس را نگه دار؛ بالا رفتن ممکن است به ساعت خواب یا نیمه‌شب برسد."
            )
        }
        return BedtimeFatProteinAdvice(
            messageFa = "این خوراکی پرچرب/پرپروتئین نزدیک خواب است؛ قند ممکن است دیرتر، حتی بعد از خواب، بالا برود.",
            suggestionsFa = suggestions,
            minutesToBedtime = minutesToBedtime,
            lateCheckMinutes = lateCheckMinutes
        )
    }
}
