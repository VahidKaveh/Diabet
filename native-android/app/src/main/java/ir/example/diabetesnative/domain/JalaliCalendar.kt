package ir.example.diabetesnative.domain

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

data class JalaliDate(val jy: Int, val jm: Int, val jd: Int) {
    fun toCanonicalString(): String =
        "%04d-%02d-%02d".format(jy, jm, jd)
}

data class TehranParts(
    val year: Int,
    val month: Int,
    val day: Int,
    val hour: Int,
    val minute: Int,
    val second: Int,
    val dayOfWeekIso: Int // 1=Monday .. 7=Sunday
) {
    val minutesOfDay: Int get() = hour * 60 + minute
    val dayKey: String get() = "%04d-%02d-%02d".format(year, month, day)
}

/**
 * Standard arithmetic Jalali (Shamsi) calendar conversion using the exact BREAKS table
 * from client/src/jalali.ts and client/src/report-stats.ts, always pinned to Asia/Tehran.
 */
object JalaliCalendar {
    val TEHRAN_ZONE: ZoneId = ZoneId.of("Asia/Tehran")

    private val BREAKS = intArrayOf(
        -61, 9, 38, 199, 426, 686, 756, 818, 1111, 1181,
        1210, 1635, 2060, 2097, 2192, 2262, 2324, 2394, 2456, 3178
    )

    val MONTHS_FA = listOf(
        "فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور",
        "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند"
    )

    // Indexed starting from Saturday = 0 (matches Iranian week order)
    val WEEKDAYS_FA = listOf(
        "شنبه", "یکشنبه", "دوشنبه", "سه‌شنبه", "چهارشنبه", "پنجشنبه", "جمعه"
    )

    private data class JalCalResult(val leap: Int, val gy: Int, val march: Int)

    private fun div(a: Int, b: Int): Int = a / b
    private fun mod(a: Int, b: Int): Int = a - (a / b) * b

    private fun jalCal(jy: Int): JalCalResult {
        val gy = jy + 621
        var leapJ = -14
        var jp = BREAKS[0]
        var jump = 0
        for (i in 1 until BREAKS.size) {
            val jm = BREAKS[i]
            jump = jm - jp
            if (jy < jm) break
            leapJ += div(jump, 33) * 8 + div(mod(jump, 33), 4)
            jp = jm
        }
        var n = jy - jp
        leapJ += div(n, 33) * 8 + div(mod(n, 33) + 3, 4)
        if (mod(jump, 33) == 4 && jump - n == 4) leapJ += 1
        val leapG = div(gy, 4) - div((div(gy, 100) + 1) * 3, 4) - 150
        val march = 20 + leapJ - leapG
        if (jump - n < 6) n = n - jump + div(jump + 4, 33) * 33
        var leap = mod(mod(n + 1, 33) - 1, 4)
        if (leap == -1) leap = 4
        return JalCalResult(leap, gy, march)
    }

    private fun g2d(gy: Int, gm: Int, gd: Int): Int {
        var d = div((gy + div(gm - 8, 6) + 100100) * 1461, 4) +
            div(153 * mod(gm + 9, 12) + 2, 5) + gd - 34840408
        d = d - div(div(gy + 100100 + div(gm - 8, 6), 100) * 3, 4) + 752
        return d
    }

    private fun d2g(jdn: Int): Triple<Int, Int, Int> {
        var j = 4 * jdn + 139361631
        j += div(div(4 * jdn + 183187720, 146097) * 3, 4) * 4 - 3908
        val i = div(mod(j, 1461), 4) * 5 + 308
        val gd = div(mod(i, 153), 5) + 1
        val gm = mod(div(i, 153), 12) + 1
        val gy = div(j, 1461) - 100100 + div(8 - gm, 6)
        return Triple(gy, gm, gd)
    }

    private fun j2d(jy: Int, jm: Int, jd: Int): Int {
        val r = jalCal(jy)
        return g2d(r.gy, 3, r.march) + (jm - 1) * 31 - div(jm, 7) * (jm - 7) + jd - 1
    }

    private fun d2j(jdn: Int): JalaliDate {
        val (gy, _, _) = d2g(jdn)
        var jy = gy - 621
        val r = jalCal(jy)
        val jdn1f = g2d(gy, 3, r.march)
        var k = jdn - jdn1f
        if (k >= 0) {
            if (k <= 185) return JalaliDate(jy, 1 + div(k, 31), mod(k, 31) + 1)
            k -= 186
        } else {
            jy -= 1
            k += 179
            if (r.leap == 1) k += 1
        }
        return JalaliDate(jy, 7 + div(k, 30), mod(k, 30) + 1)
    }

    fun isLeapJalaliYear(jy: Int): Boolean = jalCal(jy).leap == 0

    fun daysInJalaliMonth(jy: Int, jm: Int): Int = when {
        jm in 1..6 -> 31
        jm in 7..11 -> 30
        jm == 12 -> if (isLeapJalaliYear(jy)) 30 else 29
        else -> 30
    }

    fun toJalali(gy: Int, gm: Int, gd: Int): JalaliDate = d2j(g2d(gy, gm, gd))

    fun toGregorian(jy: Int, jm: Int, jd: Int): LocalDate? {
        if (jy < 1300 || jy > 1500 || jm < 1 || jm > 12 || jd < 1 || jd > 31) return null
        val (gy, gm, gd) = d2g(j2d(jy, jm, jd))
        val back = d2j(g2d(gy, gm, gd))
        if (back.jy != jy || back.jm != jm || back.jd != jd) return null
        return LocalDate.of(gy, gm, gd)
    }

    fun parseJalali(input: String): JalaliDate? {
        val norm = PersianDigits.normalizeDigits(input)
            .replace('/', '-')
            .replace('.', '-')
            .replace(Regex("\\s+"), " ")
            .trim()
        val m = Regex("^(\\d{4})-(\\d{1,2})-(\\d{1,2})$").matchEntire(norm) ?: return null
        val jy = m.groupValues[1].toIntOrNull() ?: return null
        val jm = m.groupValues[2].toIntOrNull() ?: return null
        val jd = m.groupValues[3].toIntOrNull() ?: return null
        if (toGregorian(jy, jm, jd) == null) return null
        return JalaliDate(jy, jm, jd)
    }

    fun tehranParts(epochMs: Long): TehranParts {
        val zdt = Instant.ofEpochMilli(epochMs).atZone(TEHRAN_ZONE)
        return TehranParts(
            year = zdt.year,
            month = zdt.monthValue,
            day = zdt.dayOfMonth,
            hour = zdt.hour,
            minute = zdt.minute,
            second = zdt.second,
            dayOfWeekIso = zdt.dayOfWeek.value
        )
    }

    fun tehranParts(iso: String): TehranParts? {
        val ms = parseIsoMs(iso) ?: return null
        return tehranParts(ms)
    }

    fun tehranDayKey(epochMs: Long): String = tehranParts(epochMs).dayKey

    fun tehranDayKey(iso: String): String = tehranParts(iso)?.dayKey ?: ""

    fun jalaliOf(epochMs: Long): JalaliDate {
        val p = tehranParts(epochMs)
        return toJalali(p.year, p.month, p.day)
    }

    fun jalaliOf(iso: String): JalaliDate? {
        val ms = parseIsoMs(iso) ?: return null
        return jalaliOf(ms)
    }

    fun formatJalali(epochMs: Long): String {
        val j = jalaliOf(epochMs)
        return "${PersianDigits.faInt(j.jd)} ${MONTHS_FA.getOrElse(j.jm - 1) { "" }} ${PersianDigits.faInt(j.jy)}"
    }

    fun formatJalali(iso: String): String {
        val ms = parseIsoMs(iso) ?: return "—"
        return formatJalali(ms)
    }

    fun formatJalaliFromKey(dayKey: String): String {
        val m = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$").matchEntire(dayKey) ?: return dayKey
        val gy = m.groupValues[1].toIntOrNull() ?: return dayKey
        val gm = m.groupValues[2].toIntOrNull() ?: return dayKey
        val gd = m.groupValues[3].toIntOrNull() ?: return dayKey
        val j = toJalali(gy, gm, gd)
        return "${PersianDigits.faInt(j.jd)} ${MONTHS_FA.getOrElse(j.jm - 1) { "" }} ${PersianDigits.faInt(j.jy)}"
    }

    fun formatJalaliWithWeekday(epochMs: Long): String {
        val p = tehranParts(epochMs)
        val weekdayIdx = when (p.dayOfWeekIso) {
            6 -> 0 // Saturday
            7 -> 1 // Sunday
            1 -> 2 // Monday
            2 -> 3 // Tuesday
            3 -> 4 // Wednesday
            4 -> 5 // Thursday
            else -> 6 // Friday
        }
        return "${WEEKDAYS_FA[weekdayIdx]} ${formatJalali(epochMs)}"
    }

    fun formatTehranTimeFa(epochMs: Long): String {
        val p = tehranParts(epochMs)
        return PersianDigits.toFa("%02d:%02d".format(p.hour, p.minute))
    }

    fun formatTehranTimeFa(iso: String): String {
        val ms = parseIsoMs(iso) ?: return "—"
        return formatTehranTimeFa(ms)
    }

    fun formatJalaliDateTimeFa(epochMs: Long): String =
        "${formatJalali(epochMs)}، ساعت ${formatTehranTimeFa(epochMs)}"

    fun formatJalaliDateTimeFa(iso: String): String {
        val ms = parseIsoMs(iso) ?: return "—"
        return formatJalaliDateTimeFa(ms)
    }

    fun jalaliDayStartIso(jy: Int, jm: Int, jd: Int): String? {
        val date = toGregorian(jy, jm, jd) ?: return null
        val zdt: ZonedDateTime = date.atStartOfDay(TEHRAN_ZONE)
        return zdt.toInstant().toString()
    }

    fun tehranDateTimeToIso(jy: Int, jm: Int, jd: Int, hour: Int, minute: Int): String? {
        val date = toGregorian(jy, jm, jd) ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        val zdt = LocalDateTime.of(date.year, date.monthValue, date.dayOfMonth, hour, minute, 0)
            .atZone(TEHRAN_ZONE)
        return zdt.toInstant().toString()
    }

    fun parseIsoMs(iso: String): Long? = try {
        Instant.parse(iso).toEpochMilli()
    } catch (_: Exception) {
        try {
            ZonedDateTime.parse(iso).toInstant().toEpochMilli()
        } catch (_: Exception) {
            null
        }
    }

    fun ageYearsFromBirthdate(birthdateJalali: String?, nowMs: Long): Double? {
        if (birthdateJalali.isNullOrBlank()) return null
        val parsed = parseJalali(birthdateJalali) ?: return null
        val birthDate = toGregorian(parsed.jy, parsed.jm, parsed.jd) ?: return null
        val birthMs = birthDate.atStartOfDay(TEHRAN_ZONE).toInstant().toEpochMilli()
        val diffDays = (nowMs - birthMs) / 86_400_000.0
        if (!diffDays.isFinite() || diffDays < 0 || diffDays > 365.25 * 120) return null
        return kotlin.math.round((diffDays / 365.25) * 10.0) / 10.0
    }

    fun tehranSlotInstant(dayKey: String, timeHm: String): Long? {
        val dm = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$").matchEntire(dayKey) ?: return null
        val tm = Regex("^(\\d{1,2}):(\\d{2})$").matchEntire(timeHm) ?: return null
        val y = dm.groupValues[1].toInt()
        val m = dm.groupValues[2].toInt()
        val d = dm.groupValues[3].toInt()
        val h = tm.groupValues[1].toInt()
        val min = tm.groupValues[2].toInt()
        return LocalDateTime.of(y, m, d, h, min, 0).atZone(TEHRAN_ZONE).toInstant().toEpochMilli()
    }

    fun tehranWeekdayIndex(dayKey: String): Int {
        val dm = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$").matchEntire(dayKey) ?: return 0
        val date = LocalDate.of(dm.groupValues[1].toInt(), dm.groupValues[2].toInt(), dm.groupValues[3].toInt())
        return when (date.dayOfWeek.value) {
            6 -> 0; 7 -> 1; 1 -> 2; 2 -> 3; 3 -> 4; 4 -> 5; else -> 6
        }
    }
}
