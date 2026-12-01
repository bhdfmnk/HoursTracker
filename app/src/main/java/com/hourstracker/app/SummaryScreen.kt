package com.hourstracker.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.YearMonth

/** Month / Year totals with a bar chart, a job filter and export. */
@Composable
fun SummaryScreen(vm: TrackerViewModel) {
    val s = LocalStrings.current
    val scheme = MaterialTheme.colorScheme
    val palette = LocalPalette.current
    val global = vm.globalSettings
    val yearMode = vm.summaryYearMode
    val month = vm.summaryMonth

    // Which jobs are counted. An unknown id (a deleted job) means all jobs.
    val selectedJob = vm.summaryJobId?.let { id -> vm.jobs.firstOrNull { it.id == id } }
    val scopeJobs = if (selectedJob != null) listOf(selectedJob) else vm.jobs
    val scopeName = selectedJob?.name ?: s.allJobs

    val ranges = if (yearMode) yearRanges(month.year, s) else monthRanges(month, global.firstDay)
    val summary = summarize(ranges, scopeJobs, vm.allEntries, global)
    val periodLabel = if (yearMode) month.year.toString() else monthYearLabel(month, s)
    val taxPercent = scopeJobs.map { it.taxRate }.distinct().singleOrNull()?.takeIf { it > 0.0 }
    val taxShown = global.showTax && summary.taxCents > 0L

    fun shift(by: Long) {
        vm.summaryMonth = if (yearMode) month.plusYears(by) else month.plusMonths(by)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp)
    ) {
        Box(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
            Segmented(
                options = listOf(s.summaryMonth, s.summaryYear),
                selected = if (yearMode) 1 else 0,
                onSelect = { index -> vm.summaryYearMode = index == 1 }
            )
        }

        PeriodNavigator(
            label = periodLabel,
            prevDescription = s.prevPeriod,
            nextDescription = s.nextPeriod,
            onPrev = { shift(-1) },
            onNext = { shift(1) },
            onLabelClick = { vm.summaryMonth = YearMonth.now() }
        )

        // job filter, only when there is more than one job
        if (vm.jobs.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ScopeChip(s.allJobs, selectedJob == null) { vm.summaryJobId = null }
                vm.jobs.forEach { job ->
                    ScopeChip(job.name, selectedJob?.id == job.id) { vm.summaryJobId = job.id }
                }
            }
        }

        // chart
        Spacer(Modifier.height(6.dp))
        GroupCard {
            Column(modifier = Modifier.padding(top = 14.dp, bottom = 12.dp)) {
                Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                    Segmented(
                        options = listOf(s.metricPay, s.metricHours),
                        selected = if (vm.summaryHours) 1 else 0,
                        onSelect = { index -> vm.summaryHours = index == 1 }
                    )
                }
                Spacer(Modifier.height(14.dp))
                if (summary.isEmpty) {
                    Text(
                        text = s.noDataPeriod,
                        color = scheme.onSurfaceVariant,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp)
                    )
                }
                val hours = vm.summaryHours
                BarChart(
                    labels = summary.buckets.map { it.label },
                    values = summary.buckets.map { if (hours) it.minutes.toLong() else it.grossCents },
                    valueText = { v ->
                        if (hours) formatDuration(v.toInt(), s) else formatMoney(v, global.currency, s)
                    },
                    barColor = if (hours) scheme.primary else palette.payGreen,
                    compact = yearMode
                )
            }
        }

        // totals
        Spacer(Modifier.height(12.dp))
        Column(
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(palette.totalsBg)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SummaryRow(s.totalHours + ":", formatDuration(summary.minutes, s), palette.totalsBlue)
            SummaryRow(s.totalPay + ":", formatMoney(summary.grossCents, global.currency, s), palette.totalsGreen)
            if (taxShown) {
                SummaryRow(
                    (if (taxPercent != null) s.tax + " (" + formatNumber(taxPercent, s) + "%)" else s.tax) + ":",
                    "-" + formatMoney(summary.taxCents, global.currency, s),
                    palette.negative
                )
                SummaryRow(s.netPay + ":", formatMoney(summary.netCents, global.currency, s), palette.totalsGreen)
            }
            SummaryRow(s.daysWorked + ":", summary.daysWorked.toString(), palette.totalsBlue)
            if (summary.daysWorked > 0) {
                SummaryRow(
                    s.avgPerDay + ":",
                    formatDuration(summary.avgMinutes, s) + " · " + formatMoney(summary.avgCents, global.currency, s),
                    palette.totalsBlue
                )
            }
        }

        // export
        val baseName = Exporter.summaryBaseName(
            if (yearMode) month.year.toString() else month.year.toString() + "-" + two(month.monthValue)
        )
        val exportSettings = global
        ExportSection(
            baseName = baseName,
            makePdf = { Exporter.summaryPdf(periodLabel, scopeName, summary, exportSettings, taxPercent, s) },
            makeCsv = { Exporter.summaryCsv(periodLabel, scopeName, summary, exportSettings, taxPercent, s) },
            makeXlsx = { Exporter.summaryXlsx(periodLabel, scopeName, summary, exportSettings, taxPercent, s) }
        )
    }
}

@Composable
private fun ScopeChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(if (selected) scheme.primary else scheme.surface)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = if (selected) scheme.onPrimary else scheme.onSurface,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            fontSize = 15.sp,
            maxLines = 1
        )
    }
}

@Composable
private fun SummaryRow(label: String, value: String, valueColor: Color) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Text(value, color = valueColor, fontWeight = FontWeight.Bold, fontSize = 16.sp)
    }
}

/**
 * Bars drawn with plain boxes, no chart library. Bar heights are relative to the biggest value.
 * Few bars (a month) show their values above them; many bars (a year) are narrower, so the
 * values are left out there and the biggest one is shown in the caption instead.
 */
@Composable
private fun BarChart(
    labels: List<String>,
    values: List<Long>,
    valueText: (Long) -> String,
    barColor: Color,
    compact: Boolean
) {
    val scheme = MaterialTheme.colorScheme
    val maxValue = (values.maxOrNull() ?: 0L).coerceAtLeast(1L)
    val barAreaHeight = 150.dp
    val showValues = !compact

    if (compact && values.any { it > 0L }) {
        Text(
            text = "max " + valueText(values.max()),
            color = scheme.onSurfaceVariant,
            fontSize = 12.sp,
            modifier = Modifier.padding(start = 16.dp, bottom = 4.dp)
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(if (compact) 2.dp else 6.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        values.forEachIndexed { index, value ->
            Column(
                modifier = Modifier
                    .weight(1f)
                    .semantics(mergeDescendants = true) {
                        contentDescription = labels[index] + ": " + valueText(value)
                    },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(barAreaHeight),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Column(
                        modifier = Modifier.fillMaxHeight(),
                        verticalArrangement = Arrangement.Bottom,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (showValues && value > 0L) {
                            Text(
                                text = valueText(value),
                                fontSize = 10.sp,
                                color = scheme.onSurface,
                                maxLines = 1,
                                softWrap = false
                            )
                            Spacer(Modifier.height(2.dp))
                        }
                        val fraction = if (value > 0L) (value.toFloat() / maxValue).coerceIn(0.03f, 1f) else 0f
                        // the bar may use at most 80% of the area so the value text above it always fits
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(if (compact) 0.8f else 0.55f)
                                .height(if (value > 0L) barAreaHeight * 0.8f * fraction else 0.dp)
                                .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                                .background(barColor)
                        )
                    }
                }
                // baseline
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(scheme.outlineVariant)
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = labels[index],
                    fontSize = if (compact) 9.sp else 11.sp,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}
