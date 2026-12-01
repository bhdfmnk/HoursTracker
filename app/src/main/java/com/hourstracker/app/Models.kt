package com.hourstracker.app

import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

private const val MINUTES_PER_DAY = 24 * 60

/** A place of work. Every job has its own entries, rate, weekend factor and tax. */
data class Job(
    val id: String,
    val name: String,
    val hourlyRate: Double = 0.0,
    val weekendMultiplier: Double = 1.5,
    val taxRate: Double = 0.0
)

/** What kind of day an entry is. Vacation, sick and day off never pay and never count as worked. */
enum class DayType(val key: String, val countsAsWork: Boolean) {
    Work("work", true),
    Vacation("vacation", false),
    Sick("sick", false),
    DayOff("off", false),
    Holiday("holiday", true);

    companion object {
        fun fromKey(key: String?): DayType? = values().firstOrNull { it.key == key }
    }
}

/**
 * hourlyRate, weekendMultiplier and taxRate hold the values of the job that is active right now,
 * so the screens can keep reading them from here. The rest is global.
 */
data class Settings(
    val hourlyRate: Double = 0.0,
    /** On Saturdays and Sundays the hourly rate is multiplied by this (1 = same rate). */
    val weekendMultiplier: Double = 1.5,
    val taxRate: Double = 0.0,
    /** 0 = the week starts on Monday, 1 = on Sunday. */
    val firstDay: Int = 0,
    val showTax: Boolean = true,
    val currency: String = "£",
    /** false = 24-hour clock (13:30), true = 12-hour clock with AM/PM (1:30 PM). */
    val use12h: Boolean = false,
    /** "en" or "uk". */
    val language: String = "en",
    /** 0 = follow system, 1 = light, 2 = dark. */
    val themeMode: Int = 0,
    val lightTheme: Int = 0,
    val darkTheme: Int = 0
) {
    /** Tax is shown and subtracted only when it is switched on and greater than zero. */
    val taxActive: Boolean
        get() = showTax && taxRate > 0.0
}

/** The global settings with the pay values of one job filled in. */
fun Settings.withJob(job: Job): Settings = copy(
    hourlyRate = job.hourlyRate,
    weekendMultiplier = job.weekendMultiplier,
    taxRate = job.taxRate
)

/**
 * One day of work. Times are stored as minutes since midnight (0..1439),
 * so 13:30 is 810. If the end is earlier than the start the shift is
 * treated as ending after midnight (e.g. 07:30 -> 00:50 = 17h 20m).
 */
data class DayEntry(
    val date: LocalDate,
    val startMin: Int? = null,
    val endMin: Int? = null,
    val breakMin: Int = 0,
    val subtractBreak: Boolean = true,
    val note: String = "",
    /** A one-off rate multiplier for this day. null = use the default (weekend factor or 1). */
    val rateMultiplier: Double? = null,
    val type: DayType = DayType.Work
) {
    val isEmpty: Boolean
        get() = startMin == null && endMin == null && breakMin == 0 && subtractBreak &&
            note.isBlank() && rateMultiplier == null && type == DayType.Work

    /** false for vacation, sick and day off: no hours, no pay. */
    val countsAsWork: Boolean
        get() = type.countsAsWork

    val hasTimes: Boolean
        get() = countsAsWork && startMin != null && endMin != null

    val workedMinutes: Int
        get() {
            if (!countsAsWork) return 0
            val s = startMin ?: return 0
            val e = endMin ?: return 0
            var diff = e - s
            if (diff < 0) diff += MINUTES_PER_DAY
            val net = if (subtractBreak) diff - breakMin else diff
            return net.coerceAtLeast(0)
        }
}

data class WeekSummary(
    val days: List<DayEntry>,
    val dayMinutes: List<Int>,
    val dayMultipliers: List<Double>,
    val dayCents: List<Long>,
    val totalMinutes: Int,
    val grossCents: Long,
    val taxCents: Long,
    val netCents: Long,
    val daysWorked: Int
)

/** The first day of the week that contains [date]. firstDay: 0 = Monday, 1 = Sunday. */
fun weekStartOf(date: LocalDate, firstDay: Int = 0): LocalDate =
    date.with(TemporalAdjusters.previousOrSame(if (firstDay == 1) DayOfWeek.SUNDAY else DayOfWeek.MONDAY))

fun payCents(minutes: Int, rate: Double): Long =
    Math.round(minutes * rate * 100.0 / 60.0)

fun isWeekend(date: LocalDate): Boolean =
    date.dayOfWeek == DayOfWeek.SATURDAY || date.dayOfWeek == DayOfWeek.SUNDAY

/**
 * The factor applied to the hourly rate on a day: the one-off value set for that day,
 * otherwise the weekend factor on Saturday and Sunday, otherwise 1.
 */
fun rateMultiplier(entry: DayEntry, settings: Settings): Double =
    entry.rateMultiplier ?: if (isWeekend(entry.date)) settings.weekendMultiplier else 1.0

fun dayPayCents(entry: DayEntry, settings: Settings): Long =
    payCents(entry.workedMinutes, settings.hourlyRate * rateMultiplier(entry, settings))

fun buildWeek(weekStart: LocalDate, entries: Map<LocalDate, DayEntry>, settings: Settings): WeekSummary {
    val days = (0L..6L).map { offset ->
        val date = weekStart.plusDays(offset)
        entries[date] ?: DayEntry(date)
    }
    val minutes = days.map { it.workedMinutes }
    val multipliers = days.map { rateMultiplier(it, settings) }
    val cents = days.map { dayPayCents(it, settings) }
    val gross = cents.sum()
    val tax = Math.round(gross * settings.taxRate / 100.0)
    return WeekSummary(
        days = days,
        dayMinutes = minutes,
        dayMultipliers = multipliers,
        dayCents = cents,
        totalMinutes = minutes.sum(),
        grossCents = gross,
        taxCents = tax,
        netCents = gross - tax,
        daysWorked = minutes.count { it > 0 }
    )
}

// ---------- formatting ----------

fun two(n: Int): String = if (n in 0..9) "0$n" else n.toString()

/** A time of day: "13:30" (24-hour) or "1:30 PM" (12-hour). */
fun formatClock(totalMinutes: Int, h12: Boolean): String {
    val h = totalMinutes / 60
    val m = totalMinutes % 60
    if (!h12) return two(h) + ":" + two(m)
    val suffix = if (h >= 12) "PM" else "AM"
    val shown = if (h % 12 == 0) 12 else h % 12
    return shown.toString() + ":" + two(m) + " " + suffix
}

/** A length of time as hh:mm, e.g. a 30 minute break is "00:30". */
fun formatHm(totalMinutes: Int): String = two(totalMinutes / 60) + ":" + two(totalMinutes % 60)

/** e.g. "10h 25m" */
fun formatDuration(totalMinutes: Int, s: Strings): String =
    (totalMinutes / 60).toString() + s.hourUnit + " " + (totalMinutes % 60).toString() + s.minUnit

fun formatMoney(cents: Long, currency: String, s: Strings): String =
    currency + String.format(s.locale, "%.2f", cents / 100.0)

fun formatNumber(value: Double, s: Strings): String =
    if (value == Math.floor(value)) {
        value.toLong().toString()
    } else {
        String.format(s.locale, "%.2f", value).trimEnd('0').trimEnd(',', '.')
    }

fun parseDecimal(text: String): Double? =
    text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it >= 0.0 }

/** "×1.5" */
fun multiplierLabel(value: Double, s: Strings): String = "×" + formatNumber(value, s)

/** "Sun, Nov 1" */
fun dayMonthLabel(date: LocalDate, s: Strings): String =
    s.dayShort(date.dayOfWeek) + ", " + date.format(DateTimeFormatter.ofPattern(s.patternNoYear, s.locale))

// ---------- start / end shift button ----------

enum class PunchKind { Start, End, Done }

/**
 * What the shift button does right now.
 * Start: nothing recorded today, a tap records the start.
 * End: a shift is running (started today, or yesterday and still open), a tap records the end.
 * Done: today already has both times.
 */
data class PunchState(val kind: PunchKind, val date: LocalDate, val startMin: Int?)

fun elapsedMinutes(now: LocalDateTime, date: LocalDate, startMin: Int): Int =
    Duration.between(date.atTime(startMin / 60, startMin % 60), now).toMinutes().toInt().coerceAtLeast(0)

fun punchState(now: LocalDateTime, today: DayEntry, yesterday: DayEntry): PunchState {
    // A vacation / sick / day-off entry has no running shift, whatever times it may still hold.
    val todayStart = if (today.countsAsWork) today.startMin else null
    val yesterdayStart = if (yesterday.countsAsWork) yesterday.startMin else null
    val overnightOpen = yesterdayStart != null && yesterday.endMin == null &&
        Duration.between(yesterday.date.atTime(yesterdayStart / 60, yesterdayStart % 60), now).toMinutes() in 0L until 24L * 60L
    return when {
        todayStart != null && today.endMin == null -> PunchState(PunchKind.End, today.date, todayStart)
        todayStart == null && overnightOpen && yesterdayStart != null ->
            PunchState(PunchKind.End, yesterday.date, yesterdayStart)
        todayStart == null -> PunchState(PunchKind.Start, today.date, null)
        else -> PunchState(PunchKind.Done, today.date, todayStart)
    }
}

fun weekRangeLabel(weekStart: LocalDate, s: Strings): String {
    val end = weekStart.plusDays(6)
    val noYear = DateTimeFormatter.ofPattern(s.patternNoYear, s.locale)
    val withYear = DateTimeFormatter.ofPattern(s.patternWithYear, s.locale)
    return if (weekStart.year == end.year) {
        weekStart.format(noYear) + " - " + end.format(withYear)
    } else {
        weekStart.format(withYear) + " - " + end.format(withYear)
    }
}

fun fullDateLabel(date: LocalDate, s: Strings): String =
    date.format(DateTimeFormatter.ofPattern(s.patternFull, s.locale))

fun buildReportText(
    weekStart: LocalDate,
    week: WeekSummary,
    settings: Settings,
    s: Strings,
    jobName: String? = null
): String {
    val sb = StringBuilder()
    sb.appendLine(s.appTitle)
    if (jobName != null) sb.appendLine(jobName)
    sb.appendLine(weekRangeLabel(weekStart, s))
    sb.appendLine()
    week.days.forEachIndexed { i, day ->
        val name = s.dayShort(day.date.dayOfWeek)
        val typeText = s.typeLabel(day.type)
        if (!day.countsAsWork) {
            sb.appendLine("$name  $typeText")
        } else if (!day.hasTimes) {
            sb.appendLine(if (day.type == DayType.Holiday) "$name  $typeText" else "$name  --")
        } else {
            val start = formatClock(day.startMin ?: 0, settings.use12h)
            val end = formatClock(day.endMin ?: 0, settings.use12h)
            val mult = week.dayMultipliers[i]
            val multTag = if (mult != 1.0) " (" + multiplierLabel(mult, s) + ")" else ""
            val typeTag = if (day.type == DayType.Holiday) " [" + typeText + "]" else ""
            sb.appendLine(
                name + "  " + start + " - " + end + "  " +
                    formatDuration(week.dayMinutes[i], s) + "  " +
                    formatMoney(week.dayCents[i], settings.currency, s) + multTag + typeTag
            )
            if (day.breakMin > 0) {
                val extra = if (day.subtractBreak) "" else " (not subtracted)"
                sb.appendLine("     " + s.colBreak.lowercase(s.locale) + " " + formatHm(day.breakMin) + extra)
            }
        }
    }
    sb.appendLine()
    sb.appendLine(s.totalHours + ": " + formatDuration(week.totalMinutes, s))
    sb.appendLine(s.totalPay + ": " + formatMoney(week.grossCents, settings.currency, s))
    if (settings.taxActive) {
        sb.appendLine(s.tax + " (" + formatNumber(settings.taxRate, s) + "%): -" + formatMoney(week.taxCents, settings.currency, s))
        sb.appendLine(s.netPay + ": " + formatMoney(week.netCents, settings.currency, s))
    }
    sb.appendLine(s.daysWorked + ": " + week.daysWorked)
    val notes = week.days.filter { it.note.isNotBlank() }
    if (notes.isNotEmpty()) {
        sb.appendLine()
        sb.appendLine(s.notes + ":")
        notes.forEach { sb.appendLine(s.dayShort(it.date.dayOfWeek) + ": " + it.note.trim()) }
    }
    return sb.toString().trimEnd()
}
