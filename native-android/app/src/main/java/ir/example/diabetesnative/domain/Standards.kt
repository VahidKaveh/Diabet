package ir.example.diabetesnative.domain

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Shared pediatric T1D evidence-based constants matching client/src/standards.ts.
 * Doctor's configured regimen always overrides general guidance.
 */
object Standards {
    const val SICK_RECHECK_MINUTES = 90
    const val ISPAD_ADA_CITATION_FA = "ISPAD 2022/2024؛ ADA Standards of Care 2025/2026 (دستور پزشک معالج مقدم است)."

    val KETONE_LABELS: Map<String, String> = mapOf(
        "negative" to "منفی",
        "trace" to "ناچیز",
        "small" to "کم (+)",
        "moderate" to "متوسط (++)",
        "large" to "زیاد (+++)"
    )

    fun ketoneLabelFa(result: String?): String =
        if (result.isNullOrBlank()) "—" else KETONE_LABELS[result] ?: result

    /** ISPAD 2022: 0.3 g/kg rapid carbohydrate, capped at 15 g (floor 5 g). */
    fun hypoTreatmentGrams(weightKg: Double?): Int {
        if (weightKg == null || !weightKg.isFinite() || weightKg <= 0.0) return 15
        return (weightKg * 0.3).roundToInt().coerceIn(5, 15)
    }

    /** Quadratic active insulin (IOB) sum from prior rapid injections within insulinDurationHours. */
    fun activeInsulinSum(
        injections: List<Pair<Double, Long>>,
        nowMs: Long,
        durationHours: Double
    ): Double {
        val durMin = max(60.0, durationHours * 60.0)
        var total = 0.0
        for ((units, atMs) in injections) {
            if (!units.isFinite() || units <= 0.0 || atMs >= nowMs) continue
            val elapsed = (nowMs - atMs) / 60_000.0
            if (elapsed >= durMin) continue
            val remaining = max(0.0, 1.0 - elapsed / durMin)
            total += units * remaining.pow(2)
        }
        return kotlin.math.round(total * 100.0) / 100.0
    }
}

@Serializable
data class HypoReading(
    val glucose: Double,
    val at: String
)

@Serializable
data class MealItemSnapshot(
    val foodId: String = "",
    val name: String = "",
    val description: String = "",
    val factor: Double = 1.0,
    val amountLabel: String = "",
    val carbUnits: Double? = null,
    val carbsG: Double? = null,
    val fatG: Double? = null,
    val proteinG: Double? = null,
    val tipFa: String? = null,
    val tipDone: Boolean = false,
    val tipFatReduction: Double = 0.0,
    val tipProteinReduction: Double = 0.0,
    val isUnknown: Boolean = false
)

/**
 * Unified domain view of a persisted diary entry for engines (dose, alarms, learning, reports).
 */
data class DomainEntry(
    val id: String,
    val clientMutationId: String? = null,
    val kind: String, // glucose | meal | basal | hypo | note
    val status: String, // done | pending | injected | no_insulin | not_injected
    val occurredAt: String,
    val label: String = "",
    val meal: String? = null,
    val glucose: Double? = null,
    val glucoseMeasuredAt: String? = null,
    val glucoseAgeMinutes: Double? = null,
    val glucoseContextOnly: Boolean = false,
    val foodUnits: Double? = null,
    val coefficient: Double? = null,
    val rawDose: Double? = null,
    val correctionUnits: Double? = null,
    val finalUnits: Double? = null,
    val actualUnits: Double? = null,
    val basalUnits: Double? = null,
    val hasUnknownCarbs: Boolean = false,
    val sickDay: Boolean = false,
    val symptoms: List<String> = emptyList(),
    val ketoneResult: String? = null,
    val ketoneCheckedAt: String? = null,
    val fatProteinHigh: Boolean = false,
    val fatProteinLevel: String = "unknown",
    val knownFatG: Double? = null,
    val knownProteinG: Double? = null,
    val fpUnknownCount: Int = 0,
    val fpTipDoneCount: Int = 0,
    val fpTipCount: Int = 0,
    val lateCheckMinutes: Int? = null,
    val activity: Boolean = false,
    val illness: Boolean = false,
    val highFatProteinContext: Boolean = false,
    val predictedEndGlucose: Double? = null,
    val predictedLateGlucose: Double? = null,
    val readings: List<HypoReading> = emptyList(),
    val finalGlucose: Double? = null,
    val items: List<MealItemSnapshot> = emptyList(),
    val note: String = "",
    val unverifiedImport: Boolean = false,
    val queueFailed: Boolean = false,
    val deletedAt: String? = null
)
