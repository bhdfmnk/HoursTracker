package com.hourstracker.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The current job in the header. A tap opens the list of jobs. */
@Composable
fun JobChip(name: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val s = LocalStrings.current
    Row(
        modifier = modifier
            .widthIn(max = 180.dp)
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White.copy(alpha = 0.18f))
            .clickable(role = Role.Button, onClickLabel = s.jobsTitle, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = name,
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
            fontSize = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        Text(text = " ▾", color = Color.White, fontSize = 15.sp)
    }
}

/** Choose the job to work with, or add / edit one. */
@Composable
fun JobsDialog(vm: TrackerViewModel, onDismiss: () -> Unit) {
    val s = LocalStrings.current
    val scheme = MaterialTheme.colorScheme
    var editingId by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(s.jobsTitle) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                vm.jobs.forEach { job ->
                    val selected = job.id == vm.activeJobId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(role = Role.RadioButton) {
                                    vm.selectJob(job.id)
                                    onDismiss()
                                }
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(modifier = Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = s.currentJob,
                                        tint = scheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = job.name,
                                fontSize = 17.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        TextButton(onClick = { editingId = job.id }) { Text(s.editJob) }
                    }
                }
                if (vm.jobs.size < Backup.MAX_JOBS) {
                    TextButton(onClick = { adding = true }) { Text("+ " + s.addJob) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(s.close) }
        }
    )

    val editing = editingId?.let { id -> vm.jobs.firstOrNull { it.id == id } }
    if (editing != null) {
        JobNameDialog(
            title = s.editJob,
            initial = editing.name,
            onSave = { name ->
                vm.renameJob(editing.id, name)
                editingId = null
            },
            onDismiss = { editingId = null },
            onDelete = if (vm.jobs.size > 1) {
                {
                    vm.deleteJob(editing.id)
                    editingId = null
                }
            } else {
                null
            }
        )
    }
    if (adding) {
        JobNameDialog(
            title = s.addJob,
            initial = "",
            onSave = { name ->
                vm.addJob(name.ifBlank { s.newJobName })
                adding = false
                onDismiss()
            },
            onDismiss = { adding = false },
            onDelete = null
        )
    }
}

/** A name field with Save / Cancel and, when allowed, Delete (which asks to confirm). */
@Composable
private fun JobNameDialog(
    title: String,
    initial: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)?
) {
    val s = LocalStrings.current
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    var confirmDelete by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { v ->
                    val t = v.text.take(Backup.MAX_NAME)
                    value = TextFieldValue(t, if (t.length < v.text.length) TextRange(t.length) else v.selection)
                },
                label = { Text(s.jobName) },
                supportingText = { Text(s.jobNameHint) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focus)
            )
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                if (onDelete != null) {
                    TextButton(onClick = { confirmDelete = true }) {
                        Text(s.deleteJob, color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss) { Text(s.cancel) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = initial.isEmpty() || value.text.isNotBlank(),
                onClick = { onSave(value.text) }
            ) { Text(s.save) }
        }
    )

    if (confirmDelete && onDelete != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(s.deleteJob) },
            text = { Text(s.deleteJobConfirm) },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(s.cancel) }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete()
                }) { Text(s.delete, color = MaterialTheme.colorScheme.error) }
            }
        )
    }
}
