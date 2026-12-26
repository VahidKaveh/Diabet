package ir.example.diabetesnative.domain

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Persian digit formatting and decimal input normalization matching client/src/settings-validation.ts.
 */
object PersianDigits {
    private const val FA_DIGITS = "۰۱۲۳۴۵۶۷۸۹"
    private const val AR_DIGITS = "٠١٢٣٤٥٦٧٨٩"

    fun toFa(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            when (ch) {
                in '0'..'9' -> sb.append(FA_DIGITS[ch - '0'])
                '.' -> sb.append('٫')
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun faInt(value: Int): String = toFa(value.toString())

    fun faLong(value: Long): String = toFa(value.toString())

    fun faNumber(value: Double, maxDecimals: Int = 3): String {
        if (!value.isFinite()) return "—"
        val roundedInt = value.roundToLong()
        if (abs(value - roundedInt.toDouble()) < 1e-9) {
            return toFa(roundedInt.toString())
        }
        val scale = Math.pow(10.0, maxDecimals.toDouble())
        val rounded = (value * scale).roundToLong() / scale
        val raw = if (abs(rounded - rounded.roundToLong()) < 1e-9) {
            rounded.roundToLong().toString()
        } else {
            rounded.toString().trimEnd('0').trimEnd('.')
        }
        return toFa(raw)
    }

    fun normalizeDigits(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            val faIdx = FA_DIGITS.indexOf(ch)
            val arIdx = AR_DIGITS.indexOf(ch)
            when {
                faIdx >= 0 -> sb.append('0' + faIdx)
                arIdx >= 0 -> sb.append('0' + arIdx)
                ch == '٫' || ch == ',' -> sb.append('.')
                else -> sb.append(ch)
            }
        }
        return sb.toString().trim()
    }

    /**
     * Parses Persian, Arabic, or Latin digits with ".", "٫", or "," decimal separator.
     * Returns null for empty or incomplete text so the UI can preserve what the user is typing.
     */
    fun parseDecimalInput(raw: String): Double? {
        val norm = normalizeDigits(raw)
        if (norm.isEmpty() || norm == "." || norm == "-") return null
        if (!Regex("^-?\\d*\\.?\\d*$").matches(norm)) return null
        val n = norm.toDoubleOrNull() ?: return null
        return if (n.isFinite()) n else null
    }

    fun parseIntInput(raw: String): Int? {
        val parsed = parseDecimalInput(raw) ?: return null
        val rounded = parsed.roundToInt()
        return if (abs(parsed - rounded.toDouble()) < 1e-9) rounded else null
    }

    fun formatDurationFa(minutes: Int): String {
        val m = minutes.coerceAtLeast(0)
        return if (m > 0 && m % 60 == 0) {
            "${faInt(m / 60)} ساعت"
        } else {
            "${faInt(m)} دقیقه"
        }
    }
}
