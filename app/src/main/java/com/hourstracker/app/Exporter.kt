package com.hourstracker.app

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Builds the week report and the month / year summary as PDF, CSV or Excel (.xlsx) files,
 * entirely on the device.
 */
object Exporter {
    const val MIME_PDF = "application/pdf"
    const val MIME_CSV = "text/csv"
    const val MIME_XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    fun baseName(weekStart: LocalDate): String =
        "HoursReport_" + weekStart.toString() + "_" + weekStart.plusDays(6).toString()

    fun summaryBaseName(period: String): String = "HoursSummary_" + period

    // Column positions of the week sheet. The Excel column letters are derived from these.
    private const val C_DATE = 0
    private const val C_DAY = 1
    private const val C_TYPE = 2
    private const val C_START = 3
    private const val C_END = 4
    private const val C_BREAK = 5
    private const val C_HM = 6
    private const val C_DEC = 7
    private const val C_MULT = 8
    private const val C_PAY = 9
    private const val C_NOTE = 10

    private class ExportRow(
        val date: LocalDate,
        val day: String,
        val type: DayType,
        val typeText: String,
        val start: String,
        val end: String,
        val brk: String,
        val minutes: Int,
        val hasTimes: Boolean,
        val mult: Double,
        val cents: Long,
        val note: String
    ) {
        /** The rate multiplier as plain text ("1.5"), empty when the day is paid at the normal rate. */
        val multText: String
            get() = if (!hasTimes || mult == 1.0) "" else java.math.BigDecimal.valueOf(mult).stripTrailingZeros().toPlainString()

        /** The label for the Type column: empty for an ordinary working day. */
        val typeColumn: String
            get() = if (type == DayType.Work) "" else typeText
    }

    private fun rowsOf(week: WeekSummary, settings: Settings, s: Strings): List<ExportRow> =
        week.days.mapIndexed { i, d ->
            val off = !d.countsAsWork
            ExportRow(
                date = d.date,
                day = s.dayShort(d.date.dayOfWeek),
                type = d.type,
                typeText = s.typeLabel(d.type),
                start = if (off) "" else d.startMin?.let { formatClock(it, settings.use12h) } ?: "",
                end = if (off) "" else d.endMin?.let { formatClock(it, settings.use12h) } ?: "",
                brk = if (off || d.breakMin <= 0) "" else formatHm(d.breakMin),
                minutes = week.dayMinutes[i],
                hasTimes = d.hasTimes,
                mult = week.dayMultipliers[i],
                cents = week.dayCents[i],
                note = d.note.trim()
            )
        }

    private fun money(cents: Long): String = String.format(Locale.ROOT, "%.2f", cents / 100.0)
    private fun decimalHours(minutes: Int): String = String.format(Locale.ROOT, "%.2f", minutes / 60.0)
    private fun preciseHours(minutes: Int): String = String.format(Locale.ROOT, "%.6f", minutes / 60.0)

    // ------------------------------------------------------------------ CSV

    private fun csvCell(value: String): String {
        val needsQuotes = value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        return if (needsQuotes) "\"" + value.replace("\"", "\"\"") + "\"" else value
    }

    private class CsvWriter {
        private val sb = StringBuilder().append('﻿') // byte order mark: Excel then reads the file as UTF-8

        fun line(vararg cells: String) {
            sb.append(cells.joinToString(",") { csvCell(it) }).append("\r\n")
        }

        fun bytes(): ByteArray = sb.toString().toByteArray(Charsets.UTF_8)
    }

    fun csv(weekStart: LocalDate, week: WeekSummary, settings: Settings, s: Strings): ByteArray {
        val w = CsvWriter()
        w.line(
            s.exportDate, s.colDay, s.dayType, s.colStart, s.colEnd, s.colBreak,
            s.hoursHm, s.hoursDecimal, s.rateX, s.colPay + " (" + settings.currency + ")", s.note
        )
        rowsOf(week, settings, s).forEach { r ->
            w.line(
                r.date.toString(), r.day, r.typeColumn, r.start, r.end, r.brk,
                if (r.hasTimes) formatHm(r.minutes) else "",
                if (r.hasTimes) decimalHours(r.minutes) else "",
                r.multText,
                if (r.hasTimes) money(r.cents) else "",
                r.note
            )
        }
        w.line(
            s.total, "", "", "", "", "",
            formatHm(week.totalMinutes), decimalHours(week.totalMinutes), "", money(week.grossCents), ""
        )
        if (settings.taxActive) {
            w.line(
                s.tax + " (" + formatNumber(settings.taxRate, s) + "%)", "", "", "", "", "",
                "", "", "", "-" + money(week.taxCents), ""
            )
            w.line(s.netPay, "", "", "", "", "", "", "", "", money(week.netCents), "")
        }
        return w.bytes()
    }

    /** Month / year summary. Rows are the weeks of a month or the months of a year. */
    fun summaryCsv(
        title: String,
        scope: String,
        summary: Summary,
        settings: Settings,
        taxPercent: Double?,
        s: Strings
    ): ByteArray {
        val w = CsvWriter()
        w.line(
            s.colPeriod, s.colDays, s.hoursHm, s.hoursDecimal, s.colPay + " (" + settings.currency + ")"
        )
        summary.buckets.forEach { b ->
            val has = b.minutes > 0
            w.line(
                b.label,
                if (b.days > 0) b.days.toString() else "",
                if (has) formatHm(b.minutes) else "",
                if (has) decimalHours(b.minutes) else "",
                if (has) money(b.grossCents) else ""
            )
        }
        w.line(
            s.total, summary.daysWorked.toString(),
            formatHm(summary.minutes), decimalHours(summary.minutes), money(summary.grossCents)
        )
        if (settings.showTax && summary.taxCents > 0L) {
            w.line(taxLabel(taxPercent, s), "", "", "", "-" + money(summary.taxCents))
            w.line(s.netPay, "", "", "", money(summary.netCents))
        }
        w.line()
        w.line(title + " - " + scope)
        return w.bytes()
    }

    private fun taxLabel(taxPercent: Double?, s: Strings): String =
        if (taxPercent != null) s.tax + " (" + formatNumber(taxPercent, s) + "%)" else s.tax

    // ----------------------------------------------------------------- XLSX

    private fun xmlEscape(text: String): String {
        val sb = StringBuilder()
        for (ch in text) {
            when {
                ch == '&' -> sb.append("&amp;")
                ch == '<' -> sb.append("&lt;")
                ch == '>' -> sb.append("&gt;")
                ch == '"' -> sb.append("&quot;")
                ch < ' ' && ch != '\n' && ch != '\t' -> Unit // characters XML does not allow
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private const val XML_HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
    private const val NS_MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private const val NS_REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val NS_PKG_REL = "http://schemas.openxmlformats.org/package/2006/relationships"

    private const val CONTENT_TYPES = XML_HEAD +
        "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
        "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
        "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
        "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>" +
        "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>" +
        "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>" +
        "</Types>"

    private const val ROOT_RELS = XML_HEAD +
        "<Relationships xmlns=\"" + NS_PKG_REL + "\">" +
        "<Relationship Id=\"rId1\" Type=\"" + NS_REL + "/officeDocument\" Target=\"xl/workbook.xml\"/>" +
        "</Relationships>"

    private const val WORKBOOK = XML_HEAD +
        "<workbook xmlns=\"" + NS_MAIN + "\" xmlns:r=\"" + NS_REL + "\">" +
        "<sheets><sheet name=\"Hours\" sheetId=\"1\" r:id=\"rId1\"/></sheets>" +
        "<calcPr fullCalcOnLoad=\"1\"/>" +
        "</workbook>"

    private const val WORKBOOK_RELS = XML_HEAD +
        "<Relationships xmlns=\"" + NS_PKG_REL + "\">" +
        "<Relationship Id=\"rId1\" Type=\"" + NS_REL + "/worksheet\" Target=\"worksheets/sheet1.xml\"/>" +
        "<Relationship Id=\"rId2\" Type=\"" + NS_REL + "/styles\" Target=\"styles.xml\"/>" +
        "</Relationships>"

    // style 0 = normal, 1 = bold, 2 = number 0.00, 3 = bold number 0.00
    private const val STYLES = XML_HEAD +
        "<styleSheet xmlns=\"" + NS_MAIN + "\">" +
        "<fonts count=\"2\">" +
        "<font><sz val=\"11\"/><name val=\"Calibri\"/></font>" +
        "<font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font>" +
        "</fonts>" +
        "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill></fills>" +
        "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>" +
        "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>" +
        "<cellXfs count=\"4\">" +
        "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>" +
        "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/>" +
        "<xf numFmtId=\"2\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\"/>" +
        "<xf numFmtId=\"2\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\" applyFont=\"1\"/>" +
        "</cellXfs>" +
        "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>" +
        "</styleSheet>"

    private fun colName(index: Int): String = ('A' + index).toString()

    private fun textCell(col: Int, row: Int, text: String, style: Int = 0): String =
        if (text.isEmpty()) {
            ""
        } else {
            "<c r=\"" + colName(col) + row + "\" s=\"" + style + "\" t=\"inlineStr\"><is><t xml:space=\"preserve\">" +
                xmlEscape(text) + "</t></is></c>"
        }

    private fun numberCell(col: Int, row: Int, value: String, style: Int): String =
        "<c r=\"" + colName(col) + row + "\" s=\"" + style + "\"><v>" + value + "</v></c>"

    private fun formulaCell(col: Int, row: Int, formula: String, cached: String, style: Int): String =
        "<c r=\"" + colName(col) + row + "\" s=\"" + style + "\"><f>" + formula + "</f><v>" + cached + "</v></c>"

    private fun rowXml(row: Int, cells: List<String>): String =
        "<row r=\"" + row + "\">" + cells.joinToString("") + "</row>"

    /** Wraps sheet rows into a complete .xlsx package. */
    private fun xlsxPackage(sheetRows: String, widths: List<Int>): ByteArray {
        val cols = StringBuilder("<cols>")
        widths.forEachIndexed { i, w ->
            cols.append("<col min=\"").append(i + 1).append("\" max=\"").append(i + 1)
                .append("\" width=\"").append(w).append("\" customWidth=\"1\"/>")
        }
        cols.append("</cols>")

        val sheet = XML_HEAD +
            "<worksheet xmlns=\"" + NS_MAIN + "\">" +
            cols.toString() +
            "<sheetData>" + sheetRows + "</sheetData>" +
            "</worksheet>"

        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun put(name: String, content: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            put("[Content_Types].xml", CONTENT_TYPES)
            put("_rels/.rels", ROOT_RELS)
            put("xl/workbook.xml", WORKBOOK)
            put("xl/_rels/workbook.xml.rels", WORKBOOK_RELS)
            put("xl/styles.xml", STYLES)
            put("xl/worksheets/sheet1.xml", sheet)
        }
        return out.toByteArray()
    }

    fun xlsx(
        weekStart: LocalDate,
        week: WeekSummary,
        settings: Settings,
        s: Strings,
        jobName: String? = null
    ): ByteArray {
        val rows = rowsOf(week, settings, s)
        val sheetRows = StringBuilder()

        // row 1: title
        val title = s.appTitle + (if (jobName != null) " - $jobName" else "") + " - " + weekRangeLabel(weekStart, s)
        sheetRows.append(rowXml(1, listOf(textCell(0, 1, title, 1))))

        // row 3: column headers
        val headers = listOf(
            s.exportDate, s.colDay, s.dayType, s.colStart, s.colEnd, s.colBreak,
            s.hoursHm, s.hoursDecimal, s.rateX, s.colPay + " (" + settings.currency + ")", s.note
        )
        sheetRows.append(rowXml(3, headers.mapIndexed { i, h -> textCell(i, 3, h, 1) }))

        // rows 4..10: the seven days
        val firstDay = 4
        rows.forEachIndexed { i, r ->
            val n = firstDay + i
            val cells = mutableListOf<String>()
            cells.add(textCell(C_DATE, n, r.date.toString()))
            cells.add(textCell(C_DAY, n, r.day))
            cells.add(textCell(C_TYPE, n, r.typeColumn))
            cells.add(textCell(C_START, n, r.start))
            cells.add(textCell(C_END, n, r.end))
            cells.add(textCell(C_BREAK, n, r.brk))
            if (r.hasTimes) {
                cells.add(textCell(C_HM, n, formatHm(r.minutes)))
                cells.add(numberCell(C_DEC, n, preciseHours(r.minutes), 2))
                if (r.multText.isNotEmpty()) cells.add(numberCell(C_MULT, n, r.multText, 0))
                cells.add(numberCell(C_PAY, n, money(r.cents), 2))
            }
            cells.add(textCell(C_NOTE, n, r.note))
            sheetRows.append(rowXml(n, cells))
        }
        val lastDay = firstDay + rows.size - 1

        // totals: sums are real formulas, so the sheet stays correct if cells are edited
        val decLetter = colName(C_DEC)
        val payLetter = colName(C_PAY)
        val totalRow = lastDay + 1
        sheetRows.append(
            rowXml(
                totalRow,
                listOf(
                    textCell(C_DATE, totalRow, s.total, 1),
                    textCell(C_HM, totalRow, formatHm(week.totalMinutes), 1),
                    formulaCell(
                        C_DEC, totalRow, "SUM($decLetter$firstDay:$decLetter$lastDay)",
                        preciseHours(week.totalMinutes), 3
                    ),
                    formulaCell(
                        C_PAY, totalRow, "SUM($payLetter$firstDay:$payLetter$lastDay)",
                        money(week.grossCents), 3
                    )
                )
            )
        )
        if (settings.taxActive) {
            val taxRow = totalRow + 1
            val netRow = totalRow + 2
            sheetRows.append(
                rowXml(
                    taxRow,
                    listOf(
                        textCell(C_DATE, taxRow, s.tax + " (" + formatNumber(settings.taxRate, s) + "%)", 1),
                        numberCell(C_PAY, taxRow, "-" + money(week.taxCents), 2)
                    )
                )
            )
            sheetRows.append(
                rowXml(
                    netRow,
                    listOf(
                        textCell(C_DATE, netRow, s.netPay, 1),
                        formulaCell(C_PAY, netRow, "$payLetter$totalRow+$payLetter$taxRow", money(week.netCents), 3)
                    )
                )
            )
        }

        return xlsxPackage(sheetRows.toString(), listOf(12, 8, 11, 11, 11, 9, 13, 16, 10, 14, 40))
    }

    // Summary sheet columns: Period, Days worked, Hours h:mm, Hours decimal, Pay
    fun summaryXlsx(
        title: String,
        scope: String,
        summary: Summary,
        settings: Settings,
        taxPercent: Double?,
        s: Strings
    ): ByteArray {
        val sheetRows = StringBuilder()
        sheetRows.append(rowXml(1, listOf(textCell(0, 1, s.appTitle + " - " + title, 1))))
        sheetRows.append(rowXml(2, listOf(textCell(0, 2, scope))))
        sheetRows.append(
            rowXml(
                4,
                listOf(
                    s.colPeriod, s.colDays, s.hoursHm, s.hoursDecimal, s.colPay + " (" + settings.currency + ")"
                ).mapIndexed { i, h -> textCell(i, 4, h, 1) }
            )
        )
        val first = 5
        summary.buckets.forEachIndexed { i, b ->
            val n = first + i
            val cells = mutableListOf(textCell(0, n, b.label))
            if (b.days > 0) cells.add(numberCell(1, n, b.days.toString(), 0))
            if (b.minutes > 0) {
                cells.add(textCell(2, n, formatHm(b.minutes)))
                cells.add(numberCell(3, n, preciseHours(b.minutes), 2))
                cells.add(numberCell(4, n, money(b.grossCents), 2))
            }
            sheetRows.append(rowXml(n, cells))
        }
        val last = first + summary.buckets.size - 1
        val totalRow = last + 1
        sheetRows.append(
            rowXml(
                totalRow,
                listOf(
                    textCell(0, totalRow, s.total, 1),
                    formulaCell(1, totalRow, "SUM(B$first:B$last)", summary.daysWorked.toString(), 1),
                    textCell(2, totalRow, formatHm(summary.minutes), 1),
                    formulaCell(3, totalRow, "SUM(D$first:D$last)", preciseHours(summary.minutes), 3),
                    formulaCell(4, totalRow, "SUM(E$first:E$last)", money(summary.grossCents), 3)
                )
            )
        )
        if (settings.showTax && summary.taxCents > 0L) {
            val taxRow = totalRow + 1
            val netRow = totalRow + 2
            sheetRows.append(
                rowXml(
                    taxRow,
                    listOf(textCell(0, taxRow, taxLabel(taxPercent, s), 1), numberCell(4, taxRow, "-" + money(summary.taxCents), 2))
                )
            )
            sheetRows.append(
                rowXml(
                    netRow,
                    listOf(
                        textCell(0, netRow, s.netPay, 1),
                        formulaCell(4, netRow, "E$totalRow+E$taxRow", money(summary.netCents), 3)
                    )
                )
            )
        }
        return xlsxPackage(sheetRows.toString(), listOf(16, 14, 13, 16, 14))
    }

    // ------------------------------------------------------------------ PDF

    private fun paint(size: Float, bold: Boolean = false, argb: Int = 0xFF1C1C1E.toInt()): Paint {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.textSize = size
        p.color = argb
        p.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        return p
    }

    private fun wrap(text: String, p: Paint, maxWidth: Float): List<String> {
        val out = mutableListOf<String>()
        for (paragraph in text.split('\n')) {
            var rest = paragraph
            if (rest.isEmpty()) {
                out.add("")
                continue
            }
            while (rest.isNotEmpty()) {
                val fit = p.breakText(rest, true, maxWidth, null)
                if (fit <= 0) break
                var cut = fit
                if (fit < rest.length) {
                    val space = rest.lastIndexOf(' ', fit - 1)
                    if (space > 0) cut = space + 1
                }
                out.add(rest.substring(0, cut).trimEnd())
                rest = rest.substring(cut)
            }
        }
        return out
    }

    /** A4 pages with a moving text baseline [y]; starts a new page when [ensure] runs out of room. */
    private class PdfBuilder {
        val pageW = 595
        val pageH = 842
        val margin = 40f
        val left = margin
        val right = pageW - margin
        private val rule = paint(1f, false, 0xFFB0B0B5.toInt())
        private val doc = PdfDocument()
        private var pageNumber = 1
        private var page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNumber).create())
        private var canvas: Canvas = page.canvas
        var y = 56f

        fun ensure(space: Float) {
            if (y + space > pageH - margin) {
                doc.finishPage(page)
                pageNumber += 1
                page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNumber).create())
                canvas = page.canvas
                y = margin + 16f
            }
        }

        fun textAt(text: String, x: Float, p: Paint) {
            canvas.drawText(text, x, y, p)
        }

        fun textRight(text: String, xRight: Float, p: Paint) {
            canvas.drawText(text, xRight - p.measureText(text), y, p)
        }

        fun hline() {
            canvas.drawLine(left, y, right, y, rule)
        }

        fun finish(): ByteArray {
            doc.finishPage(page)
            val out = ByteArrayOutputStream()
            doc.writeTo(out)
            doc.close()
            return out.toByteArray()
        }
    }

    fun pdf(
        weekStart: LocalDate,
        week: WeekSummary,
        settings: Settings,
        s: Strings,
        jobName: String? = null
    ): ByteArray {
        val rows = rowsOf(week, settings, s)
        val b = PdfBuilder()
        val left = b.left
        val right = b.right

        val title = paint(22f, true)
        val sub = paint(13f, false, 0xFF5C5C63.toInt())
        val head = paint(11f, true, 0xFF5C5C63.toInt())
        val body = paint(12f)
        val bodyBold = paint(12f, true)
        val green = paint(12f, true, 0xFF1B7F46.toInt())
        val big = paint(14f, true)
        val bigGreen = paint(14f, true, 0xFF1B7F46.toInt())
        val red = paint(12f, true, 0xFFC62828.toInt())
        val small = paint(9.5f, false, 0xFF5C5C63.toInt())

        // column positions
        val colStart = 110f
        val colEnd = 190f
        val colBreak = 270f
        val colRate = 335f
        val colHours = 435f
        val colPay = right

        b.textAt(s.appTitle, left, title)
        b.y += 22f
        b.textAt(
            (if (jobName != null) "$jobName · " else "") + weekRangeLabel(weekStart, s),
            left, sub
        )
        b.y += 28f

        b.hline()
        b.y += 18f
        b.textAt(s.colDay, left, head)
        b.textAt(s.colStart, colStart, head)
        b.textAt(s.colEnd, colEnd, head)
        b.textAt(s.colBreak, colBreak, head)
        b.textAt(s.rateX, colRate, head)
        b.textRight(s.colHours, colHours, head)
        b.textRight(s.colPay, colPay, head)
        b.y += 8f
        b.hline()

        rows.forEach { r ->
            b.ensure(42f)
            b.y += 22f
            b.textAt(r.day + " " + r.date.dayOfMonth, left, body)
            b.textAt(if (r.hasTimes) r.start else "--", colStart, body)
            b.textAt(if (r.hasTimes) r.end else "--", colEnd, body)
            b.textAt(if (r.brk.isNotEmpty()) r.brk else "--", colBreak, body)
            b.textAt(if (r.multText.isNotEmpty()) "×" + r.multText else "--", colRate, body)
            b.textRight(if (r.hasTimes) formatDuration(r.minutes, s) else "--", colHours, body)
            b.textRight(if (r.hasTimes) formatMoney(r.cents, settings.currency, s) else "--", colPay, green)
            if (r.type != DayType.Work) {
                // the day type, small, under the day name
                b.y += 11f
                b.textAt(r.typeText, left, small)
            }
        }

        b.y += 10f
        b.hline()
        b.ensure(110f)
        b.y += 24f
        b.textAt(s.totalHours, left, big)
        b.textRight(formatDuration(week.totalMinutes, s), colPay, big)
        b.y += 22f
        b.textAt(s.totalPay, left, big)
        b.textRight(formatMoney(week.grossCents, settings.currency, s), colPay, bigGreen)
        if (settings.taxActive) {
            b.y += 20f
            b.textAt(s.tax + " (" + formatNumber(settings.taxRate, s) + "%)", left, body)
            b.textRight("-" + formatMoney(week.taxCents, settings.currency, s), colPay, red)
            b.y += 20f
            b.textAt(s.netPay, left, bodyBold)
            b.textRight(formatMoney(week.netCents, settings.currency, s), colPay, green)
        }
        b.y += 20f
        b.textAt(s.daysWorked, left, body)
        b.textRight(week.daysWorked.toString(), colPay, body)

        val withNotes = rows.filter { it.note.isNotEmpty() }
        if (withNotes.isNotEmpty()) {
            b.y += 14f
            b.ensure(60f)
            b.hline()
            b.y += 24f
            b.textAt(s.notes, left, big)
            withNotes.forEach { r ->
                val lines = wrap(r.note, body, right - colStart)
                b.ensure(24f)
                b.y += 22f
                b.textAt(r.day, left, bodyBold)
                lines.forEachIndexed { i, ln ->
                    if (i > 0) {
                        b.ensure(18f)
                        b.y += 16f
                    }
                    b.textAt(ln, colStart - 30f, body)
                }
            }
        }
        return b.finish()
    }

    fun summaryPdf(
        title: String,
        scope: String,
        summary: Summary,
        settings: Settings,
        taxPercent: Double?,
        s: Strings
    ): ByteArray {
        val b = PdfBuilder()
        val left = b.left
        val right = b.right

        val titleP = paint(22f, true)
        val sub = paint(13f, false, 0xFF5C5C63.toInt())
        val head = paint(11f, true, 0xFF5C5C63.toInt())
        val body = paint(12f)
        val bodyBold = paint(12f, true)
        val green = paint(12f, true, 0xFF1B7F46.toInt())
        val big = paint(14f, true)
        val bigGreen = paint(14f, true, 0xFF1B7F46.toInt())
        val red = paint(12f, true, 0xFFC62828.toInt())

        val colDays = 290f
        val colHours = 420f
        val colPay = right

        b.textAt(s.appTitle, left, titleP)
        b.y += 22f
        b.textAt(title, left, sub)
        b.y += 18f
        b.textAt(scope, left, sub)
        b.y += 24f

        b.hline()
        b.y += 18f
        b.textAt(s.colPeriod, left, head)
        b.textRight(s.colDays, colDays, head)
        b.textRight(s.colHours, colHours, head)
        b.textRight(s.colPay, colPay, head)
        b.y += 8f
        b.hline()

        summary.buckets.forEach { bucket ->
            b.ensure(30f)
            b.y += 22f
            val has = bucket.minutes > 0
            b.textAt(bucket.label, left, body)
            b.textRight(if (bucket.days > 0) bucket.days.toString() else "--", colDays, body)
            b.textRight(if (has) formatDuration(bucket.minutes, s) else "--", colHours, body)
            b.textRight(if (has) formatMoney(bucket.grossCents, settings.currency, s) else "--", colPay, green)
        }

        b.y += 10f
        b.hline()
        b.ensure(130f)
        b.y += 24f
        b.textAt(s.totalHours, left, big)
        b.textRight(formatDuration(summary.minutes, s), colPay, big)
        b.y += 22f
        b.textAt(s.totalPay, left, big)
        b.textRight(formatMoney(summary.grossCents, settings.currency, s), colPay, bigGreen)
        if (settings.showTax && summary.taxCents > 0L) {
            b.y += 20f
            b.textAt(taxLabel(taxPercent, s), left, body)
            b.textRight("-" + formatMoney(summary.taxCents, settings.currency, s), colPay, red)
            b.y += 20f
            b.textAt(s.netPay, left, bodyBold)
            b.textRight(formatMoney(summary.netCents, settings.currency, s), colPay, green)
        }
        b.y += 20f
        b.textAt(s.daysWorked, left, body)
        b.textRight(summary.daysWorked.toString(), colPay, body)
        if (summary.daysWorked > 0) {
            b.y += 20f
            b.textAt(s.avgPerDay, left, body)
            b.textRight(
                formatDuration(summary.avgMinutes, s) + " · " + formatMoney(summary.avgCents, settings.currency, s),
                colPay, body
            )
        }
        return b.finish()
    }
}
