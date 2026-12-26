package ir.example.diabetesnative.domain

import kotlin.math.max
import kotlin.math.roundToInt

enum class KetoneSymptom(val key: String, val labelFa: String, val isDanger: Boolean) {
    fever("fever", "تب دارد", false),
    nausea_vomiting("nausea_vomiting", "تهوع / استفراغ", true),
    abdominal_pain("abdominal_pain", "دل‌درد", true),
    fast_breathing("fast_breathing", "نفسش تند است", true),
    fruity_breath("fruity_breath", "بوی میوه‌ای دهان", true),
    drowsiness("drowsiness", "خواب‌آلود / بی‌حال است", true),
    poor_intake("poor_intake", "کم می‌خورد / نمی‌نوشد", false),
    dehydration("dehydration", "کم‌آب شده", false),
    missed_insulin("missed_insulin", "انسولین جا افتاده / نامطمئن", false);

    companion object {
        fun fromKey(key: String): KetoneSymptom? = entries.firstOrNull { it.key == key }
    }
}

data class KetoneReadingLite(
    val glucose: Double,
    val atMs: Long,
    val ketoneResult: String? = null
)

enum class KetoneLevel { none, watch, closed, test_now, urgent }

data class KetoneDecision(
    val level: KetoneLevel,
    val messageFa: String,
    val reason: String,
    val recheckGlucoseMinutes: Int?,
    val citationFa: String? = null
)

/**
 * Exact Kotlin port of client/src/ketone-guidance.ts, including episode max-gap guard.
 */
object KetoneGuidance {
    fun decide(
        glucose: Double?,
        nowMs: Long,
        threshold: Int = 250,
        persistenceMinutes: Int = 120,
        testOnFirstHigh: Boolean = false,
        priorReadings: List<KetoneReadingLite> = emptyList(),
        correctionGiven: Boolean = false,
        sick: Boolean = false,
        symptoms: List<KetoneSymptom> = emptyList(),
        doctorPlanFa: String = ""
    ): KetoneDecision {
        val plan = doctorPlanFa.trim()
        val planSuffix = if (plan.isNotEmpty()) " برنامه پزشک: $plan" else ""
        if (symptoms.any { it.isDanger }) {
            return KetoneDecision(
                level = KetoneLevel.urgent,
                reason = "danger_symptoms",
                recheckGlucoseMinutes = null,
                messageFa = "این علامت‌ها مهم‌اند. همین حالا کتون را تست کن و منتظر نمان؛ با پزشک یا اورژانس تماس بگیر.$planSuffix"
            )
        }
        if (symptoms.contains(KetoneSymptom.missed_insulin)) {
            return KetoneDecision(
                level = KetoneLevel.test_now,
                reason = "missed_insulin",
                recheckGlucoseMinutes = null,
                messageFa = "ممکن است انسولین نرسیده باشد. همین حالا کتون را تست کن و نتیجه‌اش را اینجا بزن.$planSuffix"
            )
        }
        if (sick || symptoms.isNotEmpty()) {
            return KetoneDecision(
                level = KetoneLevel.test_now,
                reason = "illness",
                recheckGlucoseMinutes = null,
                messageFa = "چون بیمار است، کتون را تست کن؛ حتی اگر قند بالا نیست. نتیجه‌اش را اینجا بزن.$planSuffix"
            )
        }
        if (glucose != null && glucose.isFinite() && glucose >= threshold) {
            val recentPositive = priorReadings
                .filter {
                    it.atMs < nowMs && (nowMs - it.atMs) <= 4 * 3_600_000L &&
                        (it.ketoneResult == "small" || it.ketoneResult == "moderate" || it.ketoneResult == "large")
                }
                .maxByOrNull { it.atMs }
            if (recentPositive != null) {
                val large = recentPositive.ketoneResult == "large"
                return KetoneDecision(
                    level = if (large) KetoneLevel.urgent else KetoneLevel.test_now,
                    reason = "ketone_positive_still_high",
                    recheckGlucoseMinutes = null,
                    messageFa = if (large) {
                        "کتون زیاد بود و قند هنوز بالاست. منتظر نمان؛ همین حالا اورژانس یا پزشک را بگیر.$planSuffix"
                    } else {
                        "کتون مثبت بود و قند هنوز بالاست. همین حالا کتون را دوباره تست کن و نتیجه را بزن؛ اگر متوسط یا زیاد شد با پزشک تماس بگیر.$planSuffix"
                    }
                )
            }
        }
        if (glucose == null || !glucose.isFinite()) {
            return KetoneDecision(KetoneLevel.none, "", "no_glucose", null)
        }

        val prior = priorReadings
            .filter { it.glucose.isFinite() && it.atMs < nowMs }
            .sortedByDescending { it.atMs }

        val maxGapMinutes = max(6 * 60, persistenceMinutes * 2)
        var episodeStart: KetoneReadingLite? = null
        var prevMs = nowMs
        for (r in prior) {
            if (!r.ketoneResult.isNullOrBlank() || r.glucose < threshold) break
            if ((prevMs - r.atMs) / 60_000.0 > maxGapMinutes) break
            episodeStart = r
            prevMs = r.atMs
        }
        val minsSinceStart = episodeStart?.let { (nowMs - it.atMs) / 60_000.0 }
        val cite = "مرجع: ISPAD 2022 Sick Day & DKA؛ ADA Standards of Care 2025/2026 (دستور پزشک معالج مقدم است)."

        if (glucose < threshold) {
            return if (episodeStart != null && glucose < episodeStart.glucose) {
                KetoneDecision(
                    level = KetoneLevel.closed,
                    reason = "recheck_fell",
                    recheckGlucoseMinutes = null,
                    messageFa = "قند پایین آمده. ادامه بده و طبق برنامه چک کن؛ فعلاً تست کتون لازم نیست."
                )
            } else {
                KetoneDecision(KetoneLevel.none, "", "below_threshold", null)
            }
        }

        if (testOnFirstHigh) {
            return KetoneDecision(
                level = KetoneLevel.test_now,
                reason = "doctor_first_high",
                recheckGlucoseMinutes = null,
                messageFa = "طبق دستور پزشک، همین حالا کتون را تست کن و نتیجه‌اش را اینجا بزن.$planSuffix",
                citationFa = "طبق دستور اختصاصی پزشک معالج."
            )
        }

        if (episodeStart != null && minsSinceStart != null) {
            val latestPriorHigh = prior.firstOrNull { it.glucose >= threshold }
            if (latestPriorHigh != null && glucose >= latestPriorHigh.glucose && minsSinceStart >= persistenceMinutes) {
                return KetoneDecision(
                    level = KetoneLevel.test_now,
                    reason = "not_falling",
                    recheckGlucoseMinutes = null,
                    messageFa = if (correctionGiven) {
                        "قند با اصلاحی پایین نیامده. همین حالا کتون را تست کن و نتیجه‌اش را اینجا بزن.$planSuffix"
                    } else {
                        "قند پایین نیامده. همین حالا کتون را تست کن و نتیجه‌اش را اینجا بزن.$planSuffix"
                    },
                    citationFa = cite
                )
            }
            if (glucose > 300 && minsSinceStart >= 180) {
                return KetoneDecision(
                    level = KetoneLevel.test_now,
                    reason = "over300_3h",
                    recheckGlucoseMinutes = null,
                    messageFa = "قند هنوز بالای ۳۰۰ است. همین حالا کتون را تست کن و نتیجه‌اش را اینجا بزن.$planSuffix",
                    citationFa = cite
                )
            }
            if (minsSinceStart >= persistenceMinutes) {
                return KetoneDecision(
                    level = KetoneLevel.test_now,
                    reason = "persistent_high",
                    recheckGlucoseMinutes = null,
                    messageFa = "قند هنوز بالاست و پایین نیامده. همین حالا کتون را تست کن و نتیجه‌اش را اینجا بزن.$planSuffix",
                    citationFa = cite
                )
            }
            return KetoneDecision(
                level = KetoneLevel.watch,
                reason = "falling_within_window",
                recheckGlucoseMinutes = max(15, (persistenceMinutes - minsSinceStart).roundToInt()),
                messageFa = if (glucose < episodeStart.glucose) {
                    "قند هنوز بالاست ولی در حال پایین‌آمدن است. آب بخورد و در ساعت یادآوری قند را دوباره بگیر؛ فعلاً هشدار کتون نیست."
                } else {
                    "قند هنوز بالاست. آب بخورد و در ساعت یادآوری قند را دوباره بگیر؛ اگر آن وقت هم بالا بود، کتون تست می‌شود."
                },
                citationFa = cite
            )
        }

        val waitFa = PersianDigits.formatDurationFa(persistenceMinutes)
        return KetoneDecision(
            level = KetoneLevel.watch,
            reason = "single_high",
            recheckGlucoseMinutes = persistenceMinutes,
            messageFa = if (correctionGiven) {
                "قند ${PersianDigits.faNumber(glucose, 0)} بالاست. اصلاحی داده شد؛ آب بخورد و $waitFa دیگر قند را دوباره بگیر. فعلاً هشدار کتون نیست."
            } else {
                "قند ${PersianDigits.faNumber(glucose, 0)} بالاست. اصلاحی را طبق دستور پزشک بده، آب بخورد و $waitFa دیگر قند را دوباره بگیر. فعلاً هشدار کتون نیست."
            },
            citationFa = cite
        )
    }

    fun ageNoteFa(ageYears: Double?): String? {
        if (ageYears == null || !ageYears.isFinite()) return null
        return when {
            ageYears < 5.0 -> "برای زیر ۵ سال احتیاط بیشتر است؛ با علامت یا استفراغ زودتر با پزشک تماس بگیر."
            ageYears < 18.0 -> "برای این سن آستانه جداگانه‌ای برای کتون نیست؛ همان قاعده کودک و نوجوان اجرا می‌شود."
            else -> null
        }
    }
}
