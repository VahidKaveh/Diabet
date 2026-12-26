package ir.example.diabetesnative.domain

import kotlin.math.abs
import kotlin.math.round

data class SettingsFieldError(
    val field: String,
    val labelFa: String,
    val messageFa: String
)

/**
 * Exact Kotlin port of client/src/settings-validation.ts.
 * Includes strict night-check consistency, pen-step divisibility for fat/protein extra insulin,
 * exact-threshold doctor-confirmation gate, and learning applyToDose doctor-confirmation gate.
 */
object SettingsValidation {
    private val TIME_REGEX = Regex("^([01]\\d|2[0-3]):[0-5]\\d$")
    private val FORBIDDEN_KEYS = setOf("__proto__", "constructor", "prototype")

    fun hasForbiddenKeys(rawKeys: Iterable<String>): Boolean =
        rawKeys.any { it in FORBIDDEN_KEYS }

    fun validate(s: AppSettings): List<SettingsFieldError> {
        val errors = mutableListOf<SettingsFieldError>()

        fun range(
            field: String,
            labelFa: String,
            value: Double?,
            min: Double,
            max: Double,
            integer: Boolean = false,
            exclusiveMin: Boolean = false
        ) {
            val rangeFa = if (exclusiveMin) {
                "بیشتر از ${PersianDigits.faNumber(min)} و حداکثر ${PersianDigits.faNumber(max)}"
            } else {
                "بین ${PersianDigits.faNumber(min)} تا ${PersianDigits.faNumber(max)}"
            }
            if (value == null || !value.isFinite()) {
                errors += SettingsFieldError(field, labelFa, "«$labelFa» خالی یا خوانا نیست؛ یک عدد $rangeFa وارد کن.")
                return
            }
            if (integer && abs(value - round(value)) > 1e-9) {
                errors += SettingsFieldError(field, labelFa, "«$labelFa» الان ${PersianDigits.faNumber(value)} است و باید عدد صحیح $rangeFa باشد.")
                return
            }
            val below = if (exclusiveMin) value <= min else value < min
            if (below || value > max) {
                errors += SettingsFieldError(field, labelFa, "«$labelFa» الان ${PersianDigits.faNumber(value)} است؛ باید $rangeFa باشد.")
            }
        }

        fun checkTime(field: String, labelFa: String, value: String) {
            if (!TIME_REGEX.matches(value)) {
                errors += SettingsFieldError(field, labelFa, "«$labelFa» الان «${value.ifBlank { "خالی" }}» است؛ ساعت را به شکل ۱۱:۰۰ وارد کن.")
            }
        }

        if (s.childName.trim().length > 40) {
            errors += SettingsFieldError("childName", "نام کودک", "«نام کودک» باید حداکثر ۴۰ حرف باشد.")
        }
        if (s.childBirthdateJalali.isNotBlank() && JalaliCalendar.parseJalali(s.childBirthdateJalali) == null) {
            errors += SettingsFieldError("childBirthdateJalali", "تاریخ تولد", "«تاریخ تولد» شمسی معتبر نیست؛ اسفند در سال غیرکبیسه ۲۹ روز دارد.")
        }
        if (s.childWeightKg != null) {
            range("childWeightKg", "وزن کودک (کیلوگرم)", s.childWeightKg, 5.0, 150.0)
        }
        if (s.askContactName.trim().length > 40) {
            errors += SettingsFieldError("askContactName", "اسم در پیام «از … بپرس»", "حداکثر ۴۰ حرف مجاز است.")
        }
        if (s.hypoTreatment.trim().length < 2) {
            errors += SettingsFieldError("hypoTreatment", "متن درمان افت", "برنامه پزشک برای افت قند را بنویس تا هنگام افت خالی نباشد.")
        }

        range("basalUnits", "مقدار پایه (واحد)", s.basalUnits, 0.5, 100.0)
        checkTime("basalTime", "ساعت پایه", s.basalTime)

        if (s.useFixedCoefficient) {
            range("fixedCoefficient", "ضریب ثابت همه وعده‌ها", s.fixedCoefficient, 0.0, 5.0, exclusiveMin = true)
        } else {
            range("coefficient-breakfast", "ضریب صبحانه", s.coefficients.breakfast, 0.0, 5.0, exclusiveMin = true)
            range("coefficient-lunch", "ضریب ناهار", s.coefficients.lunch, 0.0, 5.0, exclusiveMin = true)
            range("coefficient-dinner", "ضریب شام", s.coefficients.dinner, 0.0, 5.0, exclusiveMin = true)
            range("coefficient-snack", "ضریب میان‌وعده", s.coefficients.snack, 0.0, 5.0, exclusiveMin = true)
        }
        if (s.correctionCoefficient != null) {
            range("correctionCoefficient", "ضریب اصلاحی جدا", s.correctionCoefficient, 0.0, 5.0, exclusiveMin = true)
        }
        range("threshold", "مرز اصلاحی", s.threshold, 50.0, 400.0)
        range("correctionDivisor", "مخرج فرمول اصلاحی", s.correctionDivisor, 10.0, 1000.0)
        range("roundingStep", "کمترین گام قلم انسولین سریع", s.roundingStep, 0.1, 5.0)
        range("penStepBasal", "کمترین گام قلم انسولین پایه", s.penStepBasal, 0.1, 5.0)

        range("snackMaxFoodUnits", "حداکثر واحد غذا", s.snackRule.maxFoodUnits, 0.0, 2.0)
        range("snackInsulinDurationHours", "مدت اثر انسولین (ساعت)", s.snackRule.insulinDurationHours, 1.0, 6.0)
        range("snackGlucoseMin", "کمترین قند میان‌وعده", s.snackRule.glucoseMin, 40.0, 150.0)
        range("snackGlucoseMax", "بیشترین قند میان‌وعده", s.snackRule.glucoseMax, 80.0, 250.0)
        if (s.snackRule.glucoseMax <= s.snackRule.glucoseMin) {
            errors += SettingsFieldError("snackGlucoseMax", "بیشترین قند میان‌وعده", "باید از «کمترین قند میان‌وعده» بیشتر باشد.")
        }
        range("snackMinMinutes", "کمترین فاصله از تزریق (دقیقه)", s.snackRule.minMinutesSinceRapid.toDouble(), 0.0, 360.0, integer = true)

        range("fatLateCheckMinutes", "دقیقه تا اندازه‌گیری دیررس", s.fatProtein.lateCheckMinutes.toDouble(), 180.0, 300.0, integer = true)
        range("fatExtraInsulinUnits", "انسولین اضافه اثر دیررس (واحد)", s.fatProtein.extraInsulinUnits, 0.0, 5.0)
        if (s.fatProtein.extraInsulinUnits > 0.0 && s.roundingStep > 0.0) {
            val ratio = s.fatProtein.extraInsulinUnits / s.roundingStep
            if (abs(ratio - round(ratio)) > 0.001) {
                errors += SettingsFieldError("fatExtraInsulinUnits", "انسولین اضافه اثر دیررس (واحد)", "با گام قلم (${PersianDigits.faNumber(s.roundingStep)} واحد) قابل زدن نیست؛ مضربی از گام قلم وارد کن.")
            }
        }

        range("hypoThreshold", "حد افت قند", s.hypoThreshold, 40.0, 120.0)
        range("hypoMinutes", "دقیقه تا تست دوباره افت", s.hypoMinutes.toDouble(), 5.0, 60.0, integer = true)
        range("duplicateHours", "بازه هشدار دوز تکراری (ساعت)", s.duplicateHours, 0.5, 12.0)
        range("twoHourMinutes", "دقیقه تا تست دو ساعت بعد غذا", s.twoHourMinutes.toDouble(), 30.0, 360.0, integer = true)
        range("ketoneThreshold", "آستانه هشدار کتون (قند)", s.ketoneThreshold.toDouble(), 140.0, 600.0, integer = true)
        range("ketonePersistenceMinutes", "دقیقه ماندگاری قند بالا برای تست کتون", s.ketonePersistenceMinutes.toDouble(), 30.0, 360.0, integer = true)
        checkTime("bedtimeTime", "ساعت قبل خواب", s.bedtimeTime)
        checkTime("nightCheckTime", "ساعت چک شب", s.nightCheckTime)

        val nightConsistent = (s.reminders.night == s.nightCheckEnabled) &&
            (s.alarms.night.enabled == s.nightCheckEnabled) &&
            (s.alarms.night.time == s.nightCheckTime)
        if (!nightConsistent) {
            errors += SettingsFieldError(
                "nightCheckEnabled",
                "چک شب طبق برنامه پزشک",
                "«چک شب» نیمه‌روشن است؛ برنامه پزشک، یادآوری و آلارم شب باید هر سه با هم روشن یا هر سه خاموش باشند و ساعتشان یکی باشد."
            )
        }

        range("alarmRepeatMinutes", "تکرار آلارم عقب‌افتاده (دقیقه)", s.alarms.repeatMinutes.toDouble(), 1.0, 120.0, integer = true)
        checkTime("alarm-fasting", "ساعت آلارم قند ناشتا", s.alarms.fasting.time)
        checkTime("alarm-beforeLunch", "ساعت آلارم قند قبل ناهار", s.alarms.beforeLunch.time)
        checkTime("alarm-beforeSnack", "ساعت آلارم قند قبل میان‌وعده", s.alarms.beforeSnack.time)
        checkTime("alarm-beforeDinner", "ساعت آلارم قند قبل شام", s.alarms.beforeDinner.time)
        checkTime("alarm-bedtime", "ساعت آلارم قند قبل خواب", s.alarms.bedtime.time)
        checkTime("alarm-night", "ساعت آلارم قند ۳ بامداد", s.alarms.night.time)

        range("suppliesRapidPens", "قلم انسولین سریع (عدد)", s.supplies.rapidPens.toDouble(), 0.0, 100.0, integer = true)
        range("suppliesBasalPens", "قلم انسولین پایه (عدد)", s.supplies.basalPens.toDouble(), 0.0, 100.0, integer = true)
        range("suppliesStrips", "نوار قند (عدد)", s.supplies.strips.toDouble(), 0.0, 10_000.0, integer = true)
        range("suppliesNeedles", "سوزن قلم (عدد)", s.supplies.needles.toDouble(), 0.0, 10_000.0, integer = true)
        range("suppliesLowStrips", "هشدار کم‌شدن نوار", s.supplies.lowStrips.toDouble(), 0.0, 1000.0, integer = true)
        range("suppliesLowNeedles", "هشدار کم‌شدن سوزن", s.supplies.lowNeedles.toDouble(), 0.0, 1000.0, integer = true)

        if (s.exactThresholdBehavior == "up" && !s.exactThresholdDoctorConfirmed) {
            errors += SettingsFieldError(
                "exactThresholdBehavior",
                "گرد کردن در قند دقیقاً روی مرز",
                "گرد کردن رو به بالا در قند دقیقاً روی مرز فقط با تأیید پزشک ذخیره می‌شود."
            )
        }
        if (s.learning.applyToDose && !s.learning.enabled) {
            errors += SettingsFieldError(
                "learningApplyToDose",
                "اعمال یادگیری روی دوز",
                "یادگیری خاموش است ولی «اعمال روی دوز» روشن مانده است."
            )
        }
        if (s.learning.applyToDose && !s.learning.doctorConfirmed) {
            errors += SettingsFieldError(
                "learningApplyToDose",
                "اعمال یادگیری روی دوز",
                "اعمال یادگیری روی دوز فقط با تأیید پزشک ذخیره می‌شود."
            )
        }
        return errors
    }
}
