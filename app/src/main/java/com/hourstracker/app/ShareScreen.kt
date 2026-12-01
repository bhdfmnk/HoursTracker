package com.hourstracker.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun ShareScreen(vm: TrackerViewModel) {
    val s = LocalStrings.current
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val settings = vm.settings
    val weekStart = vm.weekStart
    val week = buildWeek(weekStart, vm.entries, settings)
    val jobName = if (vm.jobs.size > 1) vm.activeJob.name else null
    val text = buildReportText(weekStart, week, settings, s, jobName)
    val baseName = Exporter.baseName(weekStart)

    fun makePdf() = Exporter.pdf(weekStart, week, settings, s, jobName)
    fun makeCsv() = Exporter.csv(weekStart, week, settings, s)
    fun makeXlsx() = Exporter.xlsx(weekStart, week, settings, s, jobName)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp)
    ) {
        Text(
            text = s.shareIntro,
            color = scheme.onSurfaceVariant,
            fontSize = 15.sp,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
        )

        GroupCard {
            Text(
                text = text,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                modifier = Modifier.padding(16.dp)
            )
        }

        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Button(
                onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, s.appTitle)
                        putExtra(Intent.EXTRA_TEXT, text)
                    }
                    context.startActivity(Intent.createChooser(send, s.chooserTitle))
                },
                modifier = Modifier.weight(1f)
            ) { Text(s.shareText) }

            OutlinedButton(
                onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText(s.appTitle, text))
                    Toast.makeText(context, s.copied, Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.weight(1f)
            ) { Text(s.copy) }
        }

        ExportSection(
            baseName = baseName,
            makePdf = { makePdf() },
            makeCsv = { makeCsv() },
            makeXlsx = { makeXlsx() }
        )
    }
}
