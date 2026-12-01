package com.hourstracker.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import java.io.File

/**
 * The "Export" card with PDF, CSV and Excel rows. Each row can share the file through the
 * Android share sheet or save it where the person picks. Used by the Share and Summary tabs.
 */
@Composable
fun ExportSection(
    baseName: String,
    makePdf: () -> ByteArray,
    makeCsv: () -> ByteArray,
    makeXlsx: () -> ByteArray
) {
    val s = LocalStrings.current
    val context = LocalContext.current

    // "Save" lets the person pick where the file goes (Downloads, Drive...).
    val savePdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(Exporter.MIME_PDF)) { uri ->
        if (uri != null) writeToUri(context, uri, s) { makePdf() }
    }
    val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(Exporter.MIME_CSV)) { uri ->
        if (uri != null) writeToUri(context, uri, s) { makeCsv() }
    }
    val saveXlsx = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(Exporter.MIME_XLSX)) { uri ->
        if (uri != null) writeToUri(context, uri, s) { makeXlsx() }
    }

    SectionHeader(text = s.exportTitle)
    GroupCard {
        ExportRow(
            label = s.filePdf,
            onShare = { shareFile(context, baseName + ".pdf", Exporter.MIME_PDF, s) { makePdf() } },
            onSave = { savePdf.launch(baseName + ".pdf") }
        )
        RowDivider()
        ExportRow(
            label = s.fileCsv,
            onShare = { shareFile(context, baseName + ".csv", Exporter.MIME_CSV, s) { makeCsv() } },
            onSave = { saveCsv.launch(baseName + ".csv") }
        )
        RowDivider()
        ExportRow(
            label = s.fileExcel,
            onShare = { shareFile(context, baseName + ".xlsx", Exporter.MIME_XLSX, s) { makeXlsx() } },
            onSave = { saveXlsx.launch(baseName + ".xlsx") }
        )
    }
}

/** A row with a title and two buttons: Share and Save. */
@Composable
fun ExportRow(label: String, onShare: () -> Unit, onSave: () -> Unit) {
    val s = LocalStrings.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            fontWeight = FontWeight.SemiBold,
            fontSize = 17.sp,
            modifier = Modifier.weight(1f)
        )
        Pill(text = s.fileShare, onClick = onShare)
        Pill(text = s.fileSave, onClick = onSave)
    }
}

/** Writes the file into the cache and hands it to the Android share sheet. */
fun shareFile(context: Context, fileName: String, mime: String, s: Strings, bytes: () -> ByteArray) {
    try {
        val dir = File(context.cacheDir, "exports")
        dir.mkdirs()
        val file = File(dir, fileName)
        file.writeBytes(bytes())
        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, s.chooserTitle))
    } catch (e: Exception) {
        Toast.makeText(context, s.exportFailed, Toast.LENGTH_LONG).show()
    }
}

/** Writes the file to the place the person chose in the system file picker. */
fun writeToUri(context: Context, uri: Uri, s: Strings, bytes: () -> ByteArray) {
    try {
        val stream = context.contentResolver.openOutputStream(uri)
            ?: throw IllegalStateException("No output stream")
        stream.use { it.write(bytes()) }
        Toast.makeText(context, s.saved, Toast.LENGTH_SHORT).show()
    } catch (e: Exception) {
        Toast.makeText(context, s.exportFailed, Toast.LENGTH_LONG).show()
    }
}
