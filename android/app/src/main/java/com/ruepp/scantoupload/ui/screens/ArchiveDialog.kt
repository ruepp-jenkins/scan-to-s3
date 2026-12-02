package com.ruepp.scantoupload.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ruepp.scantoupload.data.archive.ArchiveRow
import com.ruepp.scantoupload.data.archive.visibleRows
import com.ruepp.scantoupload.viewmodel.ArchiveController
import com.ruepp.scantoupload.viewmodel.ArchiveUiState

@Composable
fun ArchiveDialog(state: ArchiveUiState, controller: ArchiveController) {
    Dialog(
        onDismissRequest = controller::cancel,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false,
            // Insets are handled here, so that the buttons stay above the keyboard
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(8.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (state.root != null) Modifier.fillMaxHeight() else Modifier),
                shape = MaterialTheme.shapes.large
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = state.name,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    if (state.root != null) {
                        ArchiveContent(state, controller, Modifier.weight(1f))
                    }

                    if (state.showPassword) {
                        OutlinedTextField(
                            value = state.password,
                            onValueChange = controller::setPassword,
                            label = { Text("Password") },
                            singleLine = true,
                            enabled = !state.busy,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                imeAction = ImeAction.Done
                            ),
                            keyboardActions = KeyboardActions(onDone = { controller.confirm() }),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    state.error?.let {
                        Text(
                            text = it,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (state.busy) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(12.dp))
                        }
                        TextButton(onClick = controller::cancel) { Text("Cancel") }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = controller::confirm,
                            enabled = !state.busy &&
                                if (state.root == null) state.passwordRequired else state.selected.isNotEmpty()
                        ) {
                            Text(if (state.root == null && state.passwordRequired) "Open" else "Upload")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ArchiveContent(state: ArchiveUiState, controller: ArchiveController, modifier: Modifier) {
    val root = state.root ?: return
    val rows = remember(root, state.collapsed) { root.visibleRows(state.collapsed) }

    Column(modifier = modifier) {
        SelectionRow(
            label = "Select all",
            ids = root.selectableIds,
            state = state,
            controller = controller
        )
        Text(
            text = "${state.selected.size} of ${state.pdfs.size} PDFs selected",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        HorizontalDivider(modifier = Modifier.padding(top = 4.dp))

        LazyColumn(modifier = Modifier.weight(1f)) {
            items(rows, key = {
                when (it) {
                    is ArchiveRow.Folder -> "d${it.folder.path}"
                    is ArchiveRow.File -> "f${it.entry.id}"
                }
            }) { row ->
                when (row) {
                    is ArchiveRow.Folder -> SelectionRow(
                        label = "📁 ${row.folder.name}",
                        ids = row.folder.selectableIds,
                        state = state,
                        controller = controller,
                        depth = row.depth,
                        expanded = row.expanded,
                        onExpand = { controller.toggleFolder(row.folder.path) }
                    )
                    is ArchiveRow.File -> {
                        val entry = row.entry
                        val name = entry.path.substringAfterLast('/')
                        val uploadName = state.uploadNames[entry.id]
                        SelectionRow(
                            label = if (entry.encrypted) "🔒 $name" else name,
                            hint = uploadName?.takeIf { it != name }?.let { "uploads as $it" },
                            ids = if (entry.isSelectable) setOf(entry.id) else emptySet(),
                            state = state,
                            controller = controller,
                            depth = row.depth
                        )
                    }
                }
            }
        }
    }
}

/** A checkbox for a single file or for all selectable files of a folder */
@Composable
private fun SelectionRow(
    label: String,
    ids: Set<Int>,
    state: ArchiveUiState,
    controller: ArchiveController,
    depth: Int = 0,
    hint: String? = null,
    expanded: Boolean? = null,
    onExpand: () -> Unit = {}
) {
    val count = ids.count { it in state.selected }
    val checked = when {
        count == 0 -> ToggleableState.Off
        count == ids.size -> ToggleableState.On
        else -> ToggleableState.Indeterminate
    }
    val enabled = ids.isNotEmpty() && !state.busy
    val toggle = { controller.setSelected(ids, checked != ToggleableState.On) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = (depth * 20).dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (expanded != null) {
            IconButton(onClick = onExpand, modifier = Modifier.size(32.dp)) {
                Icon(
                    if (expanded) Icons.Default.KeyboardArrowDown
                    else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = if (expanded) "Collapse" else "Expand"
                )
            }
        } else {
            Spacer(modifier = Modifier.width(32.dp))
        }
        TriStateCheckbox(state = checked, onClick = toggle, enabled = enabled)
        Column(
            modifier = Modifier
                .weight(1f)
                .clickable(enabled = enabled, onClick = toggle)
                .alpha(if (ids.isEmpty()) 0.4f else 1f)
        ) {
            Text(text = label, style = MaterialTheme.typography.bodyLarge)
            if (hint != null) {
                Text(
                    text = hint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}
