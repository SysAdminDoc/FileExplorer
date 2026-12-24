package com.explorer.fileexplorer.feature.editor

import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToLong

/** Number and date display shared by the XLSX and XLS readers. */
internal object SpreadsheetValues {
    private val QUOTED = Regex("\"[^\"]*\"")
    private val ESCAPED = Regex("\\\\.")
    private val BRACKETED = Regex("\\[[^\\]]*\\]")
    private val DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss")
    private val SHORT_TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm")
    private val DATE_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    fun formatNumber(value: Double): String {
        if (value.isNaN() || value.isInfinite()) return value.toString()
        if (value == floor(value) && abs(value) < 1e15) return value.toLong().toString()
        return BigDecimal(value).round(MathContext(15)).stripTrailingZeros().toPlainString()
    }

    /** Built-in Excel date and time formats, plus any custom format code that spells days, months, years or clock time. */
    fun isDateFormat(formatId: Int, code: String?): Boolean {
        if (formatId in 14..22 || formatId in 45..47) return true
        val stripped = code
            ?.replace(QUOTED, "")
            ?.replace(ESCAPED, "")
            ?.replace(BRACKETED, "")
            ?.substringBefore(';')
            ?: return false
        if (stripped.equals("General", ignoreCase = true)) return false
        return stripped.any { it in "dmyhsDMYHS" }
    }

    fun formatSerialDate(serial: Double, date1904: Boolean): String {
        if (serial.isNaN() || serial < 0 || serial > 2_958_465) return formatNumber(serial)
        val totalSeconds = (serial * 86_400.0).roundToLong()
        val days = totalSeconds / 86_400
        val secondsOfDay = totalSeconds % 86_400
        val time = java.time.LocalTime.ofSecondOfDay(secondsOfDay)
        if (days == 0L && !date1904) {
            return if (time.second == 0) time.format(SHORT_TIME_FORMAT) else time.format(TIME_FORMAT)
        }
        val date = when {
            date1904 -> LocalDate.of(1904, 1, 1).plusDays(days)
            // Excel counts a 29 February 1900 that never existed, so serials past it run one day ahead.
            days >= 61 -> LocalDate.of(1899, 12, 30).plusDays(days)
            else -> LocalDate.of(1899, 12, 31).plusDays(days)
        }
        return if (secondsOfDay == 0L) date.format(DATE_FORMAT) else LocalDateTime.of(date, time).format(DATE_TIME_FORMAT)
    }

    fun columnName(index: Int): String {
        var value = index + 1
        val builder = StringBuilder()
        while (value > 0) {
            val remainder = (value - 1) % 26
            builder.append('A' + remainder)
            value = (value - 1) / 26
        }
        return builder.reverse().toString()
    }

    /** Zero-based column of an A1 style reference, or null when it has no column letters. */
    fun columnIndex(reference: String): Int? {
        var value = 0
        var found = false
        for (character in reference) {
            if (!character.isLetter()) break
            found = true
            value = value * 26 + (character.uppercaseChar() - 'A' + 1)
        }
        return if (found) value - 1 else null
    }
}
