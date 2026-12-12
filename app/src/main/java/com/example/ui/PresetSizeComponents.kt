package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.CompressionPresetSpec
import com.example.data.PresetMutationResult
import com.example.data.PresetMutationStatus

/**
 * Reusable one-tap Target Size (KB) preset selector chips.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TargetSizePresetChipGroup(
    presetsKb: List<Int>,
    selectedKb: Int?,
    onSelectPreset: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    wrapRows: Boolean = true,
    tagPrefix: String = "preset_kb"
) {
    val cleanPresets = remember(presetsKb) { CompressionPresetSpec.normalizePresets(presetsKb) }
    if (wrapRows) {
        FlowRow(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            cleanPresets.forEach { presetKb ->
                val isSelected = selectedKb == presetKb
                FilterChip(
                    selected = isSelected,
                    enabled = enabled,
                    onClick = { onSelectPreset(presetKb) },
                    leadingIcon = if (isSelected) {
                        {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    } else null,
                    label = {
                        Text(
                            text = CompressionPresetSpec.formatPresetLabel(presetKb),
                            fontWeight = FontWeight.Bold
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                        selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("${tagPrefix}_$presetKb")
                )
            }
        }
    } else {
        LazyRow(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(cleanPresets, key = { it }) { presetKb ->
                val isSelected = selectedKb == presetKb
                FilterChip(
                    selected = isSelected,
                    enabled = enabled,
                    onClick = { onSelectPreset(presetKb) },
                    leadingIcon = if (isSelected) {
                        {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    } else null,
                    label = {
                        Text(
                            text = CompressionPresetSpec.formatPresetLabel(presetKb),
                            fontWeight = FontWeight.Bold
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primary,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                        selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("${tagPrefix}_$presetKb")
                )
            }
        }
    }
}

/**
 * Interactive preset editor used inside Settings and the Manage Presets dialog:
 * supports 1-tap target switching, adding custom KB values, editing any chip, deleting chips,
 * and resetting back to default presets (100, 200, 250, 500, 2000 KB).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsPresetManagerSection(
    presetsKb: List<Int>,
    currentTargetKb: Int,
    onSelectTargetKb: (Int) -> Unit,
    onAddPreset: (Int, (PresetMutationResult) -> Unit) -> Unit,
    onRemovePreset: (Int, (PresetMutationResult) -> Unit) -> Unit,
    onReplacePreset: (Int, Int, (PresetMutationResult) -> Unit) -> Unit,
    onResetDefaults: () -> Unit,
    modifier: Modifier = Modifier,
    startInEditMode: Boolean = false,
    showQuickSelectMode: Boolean = true
) {
    val cleanPresets = remember(presetsKb) { CompressionPresetSpec.normalizePresets(presetsKb) }
    val isModifiedFromDefaults = cleanPresets != CompressionPresetSpec.DEFAULT_PRESETS_KB

    var isCustomizing by remember(startInEditMode) { mutableStateOf(startInEditMode) }
    var newPresetInput by remember { mutableStateOf("") }
    var editingOldKb by remember { mutableStateOf<Int?>(null) }
    var editingNewInput by remember { mutableStateOf("") }
    var feedbackText by remember { mutableStateOf<String?>(null) }
    var isFeedbackError by remember { mutableStateOf(false) }

    fun handleMutationResult(result: PresetMutationResult, onSuccess: (() -> Unit)? = null) {
        feedbackText = result.feedbackMessage
        isFeedbackError = result.status != PresetMutationStatus.SUCCESS
        if (result.status == PresetMutationStatus.SUCCESS) {
            onSuccess?.invoke()
        }
    }

    fun submitNewPreset() {
        val parsed = newPresetInput.toIntOrNull()
        if (parsed == null) {
            feedbackText = "Enter a valid number between ${CompressionPresetSpec.MIN_PRESET_KB} and ${CompressionPresetSpec.MAX_PRESET_KB} KB."
            isFeedbackError = true
            return
        }
        onAddPreset(parsed) { res ->
            handleMutationResult(res) {
                newPresetInput = ""
            }
        }
    }

    fun submitEditedPreset() {
        val oldKb = editingOldKb ?: return
        val parsed = editingNewInput.toIntOrNull()
        if (parsed == null) {
            feedbackText = "Enter a valid number between ${CompressionPresetSpec.MIN_PRESET_KB} and ${CompressionPresetSpec.MAX_PRESET_KB} KB."
            isFeedbackError = true
            return
        }
        onReplacePreset(oldKb, parsed) { res ->
            handleMutationResult(res) {
                editingOldKb = null
                editingNewInput = ""
            }
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isCustomizing) "Customize Quick Presets" else "1-Tap Quick Size Presets",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (isCustomizing) {
                        "Tap a preset to edit its KB, × to remove, or add below (${cleanPresets.size}/${CompressionPresetSpec.MAX_PRESET_COUNT})"
                    } else {
                        "Tap any chip to set limit without typing (${cleanPresets.size} saved)"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (showQuickSelectMode) {
                FilledTonalButton(
                    onClick = {
                        isCustomizing = !isCustomizing
                        editingOldKb = null
                        feedbackText = null
                    },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("settings_toggle_customize_presets")
                ) {
                    Icon(
                        imageVector = if (isCustomizing) Icons.Default.Check else Icons.Default.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isCustomizing) "Done" else "Customize",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        if (!isCustomizing && showQuickSelectMode) {
            TargetSizePresetChipGroup(
                presetsKb = cleanPresets,
                selectedKb = currentTargetKb,
                onSelectPreset = onSelectTargetKb,
                wrapRows = true,
                tagPrefix = "settings_quick_preset"
            )
        } else {
            // Editable preset chips
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                cleanPresets.forEach { presetKb ->
                    val isBeingEdited = editingOldKb == presetKb
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isBeingEdited) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(
                            width = if (isBeingEdited) 1.5.dp else 1.dp,
                            color = if (isBeingEdited) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(start = 12.dp, end = 4.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        editingOldKb = presetKb
                                        editingNewInput = presetKb.toString()
                                        feedbackText = null
                                    }
                                    .padding(vertical = 10.dp, horizontal = 4.dp)
                                    .testTag("edit_preset_chip_$presetKb")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Edit,
                                    contentDescription = "Edit $presetKb KB preset",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = CompressionPresetSpec.formatPresetLabel(presetKb),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isBeingEdited) MaterialTheme.colorScheme.onPrimaryContainer
                                    else MaterialTheme.colorScheme.onSurface
                                )
                            }
                            IconButton(
                                onClick = {
                                    if (editingOldKb == presetKb) {
                                        editingOldKb = null
                                        editingNewInput = ""
                                    }
                                    onRemovePreset(presetKb) { res ->
                                        handleMutationResult(res)
                                    }
                                },
                                modifier = Modifier
                                    .size(40.dp)
                                    .testTag("remove_preset_btn_$presetKb")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Remove $presetKb KB preset",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Inline editor when a preset chip is tapped in customize mode
            AnimatedVisibility(visible = editingOldKb != null) {
                val activeOldKb = editingOldKb ?: 0
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Change $activeOldKb KB Preset",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedTextField(
                                value = editingNewInput,
                                onValueChange = { raw ->
                                    editingNewInput = raw.filter { it.isDigit() }.take(5)
                                },
                                label = { Text("New KB") },
                                suffix = { Text("KB") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Number,
                                    imeAction = ImeAction.Done
                                ),
                                keyboardActions = KeyboardActions(onDone = { submitEditedPreset() }),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("edit_preset_input")
                            )
                            Button(
                                onClick = { submitEditedPreset() },
                                enabled = editingNewInput.isNotBlank(),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("edit_preset_save_btn")
                            ) {
                                Text("Update")
                            }
                            TextButton(
                                onClick = {
                                    editingOldKb = null
                                    editingNewInput = ""
                                },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Text("Cancel")
                            }
                        }
                    }
                }
            }

            // Inline Add Preset Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = newPresetInput,
                    onValueChange = { raw ->
                        newPresetInput = raw.filter { it.isDigit() }.take(5)
                        if (isFeedbackError) feedbackText = null
                    },
                    label = { Text("Add Preset Size") },
                    placeholder = { Text("e.g. 150") },
                    suffix = { Text("KB", fontWeight = FontWeight.Bold) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = { submitNewPreset() }),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("add_preset_kb_input")
                )
                Button(
                    onClick = { submitNewPreset() },
                    enabled = newPresetInput.isNotBlank(),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("add_preset_kb_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Add", fontWeight = FontWeight.Bold)
                }
            }

            if (isModifiedFromDefaults) {
                OutlinedButton(
                    onClick = {
                        editingOldKb = null
                        editingNewInput = ""
                        onResetDefaults()
                        feedbackText = "Reset to defaults: 100, 200, 250, 500, 2000 KB."
                        isFeedbackError = false
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("reset_presets_defaults_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.RestartAlt,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Reset Defaults (100, 200, 250, 500, 2000 KB)", fontWeight = FontWeight.SemiBold)
                }
            }
        }

        if (!feedbackText.isNullOrBlank()) {
            Text(
                text = feedbackText.orEmpty(),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (isFeedbackError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
            )
        }
    }
}

/**
 * Standalone dialog for customizing KB presets right from any size picker modal.
 */
@Composable
fun ManagePresetsDialog(
    presetsKb: List<Int>,
    currentTargetKb: Int,
    onSelectTargetKb: (Int) -> Unit,
    onAddPreset: (Int, (PresetMutationResult) -> Unit) -> Unit,
    onRemovePreset: (Int, (PresetMutationResult) -> Unit) -> Unit,
    onReplacePreset: (Int, Int, (PresetMutationResult) -> Unit) -> Unit,
    onResetDefaults: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Customize Size Presets",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                SettingsPresetManagerSection(
                    presetsKb = presetsKb,
                    currentTargetKb = currentTargetKb,
                    onSelectTargetKb = onSelectTargetKb,
                    onAddPreset = onAddPreset,
                    onRemovePreset = onRemovePreset,
                    onReplacePreset = onReplacePreset,
                    onResetDefaults = onResetDefaults,
                    startInEditMode = true,
                    showQuickSelectMode = false
                )
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text("Done", fontWeight = FontWeight.Bold)
            }
        }
    )
}
