package com.hourstracker.app

import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle

/** A stretch of days (both ends included) that becomes one bar in the chart. */
data class SummaryRange(val start: LocalDate, val end: LocalDate, val label: String)

data class SummaryBucket(val label: String, val minutes: Int, val grossCents: Long, val days: Int)

data class Summary(
    val buckets: List<SummaryBucket>,
    val minutes: Int,
    val grossCents: Long,
    val taxCents: Long,
    val netCents: Long,
    val daysWorked: Int
) {
    val avgMinutes: Int
        get() = if (daysWorked > 0) Math.round(minutes.toDouble() / daysWorked).toInt() else 0
    val avgCents: Long
        get() = if (daysWorked > 0) Math.round(grossCents.toDouble() / daysWorked) else 0L
    val isEmpty: Boolean
        get() = minutes == 0 && grossCents == 0L
}

/** The weeks of a month, cut at the month's first and last day: "1-4", "5-11", ... */
fun monthRanges(month: YearMonth, firstDay: Int): List<SummaryRange> {
    val first = month.atDay(1)
    val last = month.atEndOfMonth()
    val result = ArrayList<SummaryRange>()
    var weekStart = weekStartOf(first, firstDay)
    while (!weekStart.isAfter(last)) {
        val start = if (weekStart.isBefore(first)) first else weekStart
        val weekEnd = weekStart.plusDays(6)
        val end = if (weekEnd.isAfter(last)) last else weekEnd
        val label = if (start.dayOfMonth == end.dayOfMonth) {
            start.dayOfMonth.toString()
        } else {
            start.dayOfMonth.toString() + "-" + end.dayOfMonth
        }
        result.add(SummaryRange(start, end, label))
        weekStart = weekStart.plusDays(7)
    }
    return result
}

fun monthShortName(month: Month, s: Strings): String =
    month.getDisplayName(TextStyle.SHORT, s.locale).trimEnd('.').replaceFirstChar { it.uppercase() }

/** The 12 months of a year. */
fun yearRanges(year: Int, s: Strings): List<SummaryRange> =
    (1..12).map { m ->
        val ym = YearMonth.of(year, m)
        SummaryRange(ym.atDay(1), ym.atEndOfMonth(), monthShortName(ym.month, s))
    }

/** "November 2026" / "листопад 2026" */
fun monthYearLabel(month: YearMonth, s: Strings): String =
    month.format(DateTimeFormatter.ofPattern("LLLL yyyy", s.locale)).replaceFirstChar { it.uppercase() }

/**
 * Hours and pay for each range, plus the totals. Every job in [jobs] is counted with its own
 * rate, weekend factor and tax. The tax is worked out per job on that job's gross for the
 * whole period, and only when tax is switched on and the job has a tax rate. A day is a
 * "day worked" once, even if two jobs have hours on it.
 */
fun summarize(
    ranges: List<SummaryRange>,
    jobs: List<Job>,
    allEntries: Map<String, Map<LocalDate, DayEntry>>,
    global: Settings
): Summary {
    val minutesByRange = IntArray(ranges.size)
    val centsByRange = LongArray(ranges.size)
    val workedByRange = List(ranges.size) { HashSet<LocalDate>() }
    val workedDates = HashSet<LocalDate>()
    var taxCents = 0L
    var grossAll = 0L
    var minutesAll = 0

    for (job in jobs) {
        val js = global.withJob(job)
        val entries = allEntries[job.id] ?: emptyMap()
        var jobGross = 0L
        ranges.forEachIndexed { index, range ->
            var date = range.start
            while (!date.isAfter(range.end)) {
                val entry = entries[date]
                if (entry != null) {
                    val minutes = entry.workedMinutes
                    if (minutes > 0) {
                        val cents = dayPayCents(entry, js)
                        minutesByRange[index] += minutes
                        centsByRange[index] += cents
                        jobGross += cents
                        minutesAll += minutes
                        workedDates.add(date)
                        workedByRange[index].add(date)
                    }
                }
                date = date.plusDays(1)
            }
        }
        grossAll += jobGross
        if (js.taxActive) taxCents += Math.round(jobGross * js.taxRate / 100.0)
    }

    return Summary(
        buckets = ranges.mapIndexed { i, r -> SummaryBucket(r.label, minutesByRange[i], centsByRange[i], workedByRange[i].size) },
        minutes = minutesAll,
        grossCents = grossAll,
        taxCents = taxCents,
        netCents = grossAll - taxCents,
        daysWorked = workedDates.size
    )
}
