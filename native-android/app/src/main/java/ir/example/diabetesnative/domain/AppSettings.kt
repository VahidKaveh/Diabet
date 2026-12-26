package ir.example.diabetesnative.domain

import kotlinx.serialization.Serializable

@Serializable
data class MealCoefficients(
    val breakfast: Double = 1.2,
    val lunch: Double = 1.2,
    val dinner: Double = 1.2,
    val snack: Double = 1.2
) {
    fun forMeal(meal: MealKey): Double = when (meal) {
        MealKey.breakfast -> breakfast
        MealKey.lunch -> lunch
        MealKey.dinner -> dinner
        MealKey.snack -> snack
    }
}

@Serializable
data class AlarmSlot(
    val enabled: Boolean = true,
    val time: String = "07:30"
)

@Serializable
data class SimpleToggle(
    val enabled: Boolean = true
)

@Serializable
data class AlarmSettings(
    val sound: Boolean = true,
    val vibrate: Boolean = true,
    val repeatMinutes: Int = 15,
    val fasting: AlarmSlot = AlarmSlot(true, "07:30"),
    val beforeLunch: AlarmSlot = AlarmSlot(true, "12:30"),
    val beforeSnack: AlarmSlot = AlarmSlot(true, "16:30"),
    val beforeDinner: AlarmSlot = AlarmSlot(true, "19:00"),
    val bedtime: AlarmSlot = AlarmSlot(true, "22:00"),
    val night: AlarmSlot = AlarmSlot(false, "03:00"),
    val basal: SimpleToggle = SimpleToggle(true),
    val twoHourAfterMeal: SimpleToggle = SimpleToggle(true),
    val hypoRetest: SimpleToggle = SimpleToggle(true)
)

@Serializable
data class ReminderSettings(
    val basal: Boolean = true,
    val twoHour: Boolean = true,
    val bedtime: Boolean = true,
    val night: Boolean = false,
    val beforeMeal: Boolean = true
)

@Serializable
data class SnackRuleSettings(
    val enabled: Boolean = true,
    val doctorConfirmed: Boolean = false,
    val maxFoodUnits: Double = 1.0,
    val glucoseMin: Double = 90.0,
    val glucoseMax: Double = 180.0,
    val minMinutesSinceRapid: Int = 60,
    val insulinDurationHours: Double = 4.0,
    val mode: String = "subtract" // subtract | free
)

@Serializable
data class LearningSettings(
    val enabled: Boolean = true,
    val applyToDose: Boolean = false,
    val doctorConfirmed: Boolean = false,
    val resetAt: String? = null,
    val dismissedSuggestionIds: List<String> = emptyList()
)

@Serializable
data class SuppliesSettings(
    val rapidPens: Int = 0,
    val basalPens: Int = 0,
    val strips: Int = 0,
    val needles: Int = 0,
    val lowStrips: Int = 50,
    val lowNeedles: Int = 30
)

/**
 * Complete doctor-configured regimen and app settings.
 * Doctor confirmation flags ALWAYS default to false — never auto-confirmed.
 */
@Serializable
data class AppSettings(
    val childName: String = "",
    val childBirthdateJalali: String = "",
    val childWeightKg: Double? = null,
    val askContactName: String = "",
    val doctorName: String = "",
    val doctorPhone: String = "",
    val emergencyPhone: String = "115",
    val basalUnits: Double = 0.0,
    val basalTime: String = "21:00",
    val basalName: String = "",
    val rapidName: String = "",
    val useFixedCoefficient: Boolean = false,
    val fixedCoefficient: Double = 1.0,
    val coefficients: MealCoefficients = MealCoefficients(),
    val correctionCoefficient: Double? = null,
    val threshold: Double = 150.0,
    val correctionDivisor: Double = 50.0,
    val roundingStep: Double = 0.5,
    val penStepBasal: Double = 1.0,
    val exactThresholdBehavior: String = "down", // down | up
    val exactThresholdDoctorConfirmed: Boolean = false,
    val hypoThreshold: Double = 70.0,
    val hypoMinutes: Int = 15,
    val hypoTreatment: String = "قند سریع‌اثر (آب‌میوه یا شربت قند طبق مقدار پزشک) بده و ۱۵ دقیقه بعد دوباره قند را بگیر.",
    val glucagonNote: String = "",
    val duplicateHours: Double = 2.0,
    val twoHourMinutes: Int = 120,
    val ketoneThreshold: Int = 250,
    val ketonePersistenceMinutes: Int = 120,
    val ketoneTestOnFirstHigh: Boolean = false,
    val sickDayPlanFa: String = "",
    val bedtimeTime: String = "22:00",
    val nightCheckEnabled: Boolean = false,
    val nightCheckTime: String = "03:00",
    val snackRule: SnackRuleSettings = SnackRuleSettings(),
    val fatProtein: FatProteinSettings = FatProteinSettings(),
    val learning: LearningSettings = LearningSettings(),
    val alarms: AlarmSettings = AlarmSettings(),
    val reminders: ReminderSettings = ReminderSettings(),
    val supplies: SuppliesSettings = SuppliesSettings(),
    val settingsUpdatedAt: String? = null,
    val doctorConfirmedAt: String? = null
) {
    val displayChildName: String get() = childName.trim().ifEmpty { "کودک" }
    val hasConfiguredRegimen: Boolean get() = !settingsUpdatedAt.isNullOrBlank() && basalUnits > 0.0
}

enum class MealKey(val fa: String) {
    breakfast("صبحانه"),
    lunch("ناهار"),
    dinner("شام"),
    snack("میان‌وعده");

    companion object {
        fun fromString(raw: String?): MealKey = entries.firstOrNull { it.name == raw } ?: snack
    }
}
