package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.CompressionPresetSpec
import com.example.data.PortalDocumentPreset
import com.example.data.PortalPresetMutationResult
import com.example.data.PortalPresetMutationStatus
import com.example.data.PortalPresetSpec
import com.example.data.PortalProfile
import com.example.data.PortalRuleFormat
import com.example.data.PortalSizeUnit

/**
 * Auto-updating row of the user's most recently used compression target sizes (KB / MB).
 */
@Composable
fun LastUsedCompressSizeRow(
    recentSizesKb: List<Int>,
    selectedKb: Int?,
    onSelectSize: (Int) -> Unit,
    modifier: Modifier = Modifier,
    tagPrefix: String = "last_used_size"
) {
    val cleanRecent = remember(recentSizesKb) {
        recentSizesKb
            .filter { it in CompressionPresetSpec.MIN_PRESET_KB..CompressionPresetSpec.MAX_PRESET_KB }
            .distinct()
            .take(CompressionPresetSpec.MAX_RECENT_SIZES_COUNT)
    }
    if (cleanRecent.isEmpty()) return

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = Icons.Default.History,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = "Last Used",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.weight(1f)
        ) {
            items(cleanRecent, key = { "recent_$it" }) { kb ->
                val isSelected = selectedKb == kb
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        width = if (isSelected) 1.5.dp else 1.dp,
                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                    ),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSelectSize(kb) }
                        .testTag("${tagPrefix}_$kb")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        Text(
                            text = PortalPresetSpec.formatCompactSize(kb),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.SemiBold,
                            color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

/**
 * Organized Home Dashboard quick-size bar:
 * 1) Automatically updating "Last Used" compress size row
 * 2) Saved KB presets OR selected Portal's document presets (e.g., e-District -> Aadhaar 150 KB)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeQuickCompressPresetsPanel(
    targetSizeKb: Int,
    recentTargetSizesKb: List<Int>,
    customPresetsKb: List<Int>,
    portalProfiles: List<PortalProfile>,
    activePortalId: String?,
    activePortalRuleId: String?,
    onSelectTargetKb: (Int) -> Unit,
    onSelectPortal: (String?) -> Unit,
    onSelectPortalRule: (portalId: String, rule: PortalDocumentPreset) -> Unit,
    onOpenCustomSizeDialog: () -> Unit,
    onOpenPortalSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activePortal = remember(portalProfiles, activePortalId) {
        portalProfiles.find { it.id == activePortalId }
    }
    val activeRule = remember(activePortal, activePortalRuleId) {
        activePortal?.rules?.find { it.id == activePortalRuleId }
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Quick Compress Target",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (activePortal != null && activeRule != null) {
                            "${activePortal.portalName}: ${activeRule.docName} (${PortalPresetSpec.formatCompactSize(activeRule.targetKb)})"
                        } else {
                            "Active Limit: ${PortalPresetSpec.formatCompactSize(targetSizeKb)}"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                TextButton(
                    onClick = onOpenCustomSizeDialog,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("home_quick_custom_size_btn")
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Custom KB", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                }
            }

            // 1. Auto-updating Last Used row
            LastUsedCompressSizeRow(
                recentSizesKb = recentTargetSizesKb,
                selectedKb = targetSizeKb,
                onSelectSize = onSelectTargetKb,
                tagPrefix = "home_last_used"
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

            // 2. Portal Switcher + Presets (clean, calm, zero-clutter)
            if (portalProfiles.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    item {
                        FilterChip(
                            selected = activePortal == null,
                            onClick = { onSelectPortal(null) },
                            label = { Text("Saved Presets", fontWeight = FontWeight.Bold) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("home_portal_chip_general")
                        )
                    }
                    items(portalProfiles, key = { it.id }) { profile ->
                        val isSelected = profile.id == activePortal?.id
                        FilterChip(
                            selected = isSelected,
                            onClick = { onSelectPortal(profile.id) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Public,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                            },
                            label = { Text(profile.portalName, fontWeight = FontWeight.Bold) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                            ),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("home_portal_chip_${profile.id}")
                        )
                    }
                    item {
                        TextButton(
                            onClick = onOpenPortalSettings,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("home_portal_manage_btn")
                        ) {
                            Text("+ Manage", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            if (activePortal != null) {
                if (activePortal.rules.isEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "No document limits added in ${activePortal.portalName} yet.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = onOpenPortalSettings,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Text("Add Docs", fontWeight = FontWeight.Bold)
                        }
                    }
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        activePortal.rules.forEach { rule ->
                            val isRuleSelected = rule.id == activePortalRuleId
                            FilterChip(
                                selected = isRuleSelected,
                                onClick = { onSelectPortalRule(activePortal.id, rule) },
                                leadingIcon = if (isRuleSelected) {
                                    {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                } else null,
                                label = {
                                    val fmtSuffix = if (rule.format != PortalRuleFormat.AUTO) " • ${rule.format.shortLabel}" else ""
                                    Text(
                                        text = "${rule.docName} • ${PortalPresetSpec.formatCompactSize(rule.targetKb)}$fmtSuffix",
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
                                    .testTag("home_portal_rule_${rule.id}")
                            )
                        }
                    }
                }
            } else {
                TargetSizePresetChipGroup(
                    presetsKb = customPresetsKb,
                    selectedKb = targetSizeKb,
                    onSelectPreset = onSelectTargetKb,
                    wrapRows = false,
                    tagPrefix = "home_preset"
                )
                if (portalProfiles.isEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Need site presets (e.g. e-District)?",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TextButton(
                            onClick = onOpenPortalSettings,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("home_setup_portals_btn")
                        ) {
                            Text("Set Up Portals", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

private sealed interface SettingsPortalModalState {
    data object None : SettingsPortalModalState
    data class CreateOrRenamePortal(val existingPortal: PortalProfile? = null) : SettingsPortalModalState
    data class UpsertRule(val portal: PortalProfile, val existingRule: PortalDocumentPreset? = null) : SettingsPortalModalState
    data class ConfirmDeletePortal(val portal: PortalProfile) : SettingsPortalModalState
}

/**
 * Organized Settings Card for managing Portal-Based Document Presets
 * (e.g. e-District -> Aadhaar Card 150 KB, Income Certificate 200 KB, Photo 1 MB, Other Documents 1 MB).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsPortalPresetsCard(
    portalProfiles: List<PortalProfile>,
    activePortalId: String?,
    activePortalRuleId: String?,
    onAddPortal: (name: String, onResult: (PortalPresetMutationResult) -> Unit) -> Unit,
    onRenamePortal: (portalId: String, newName: String, onResult: (PortalPresetMutationResult) -> Unit) -> Unit,
    onRemovePortal: (portalId: String, onResult: (PortalPresetMutationResult) -> Unit) -> Unit,
    onUpsertRule: (
        portalId: String,
        ruleId: String?,
        docName: String,
        targetKb: Int,
        format: PortalRuleFormat,
        onResult: (PortalPresetMutationResult) -> Unit
    ) -> Unit,
    onRemoveRule: (portalId: String, ruleId: String, onResult: (PortalPresetMutationResult) -> Unit) -> Unit,
    onApplyRule: (portalId: String, rule: PortalDocumentPreset) -> Unit,
    onLoadStarterEDistrict: (onResult: (PortalPresetMutationResult) -> Unit) -> Unit,
    modifier: Modifier = Modifier
) {
    var expandedPortalId by rememberSaveable { mutableStateOf<String?>(null) }
    var hasAutoExpandedPortal by rememberSaveable { mutableStateOf(false) }
    var modalState by remember { mutableStateOf<SettingsPortalModalState>(SettingsPortalModalState.None) }
    var feedbackMessage by remember { mutableStateOf<String?>(null) }
    var isFeedbackError by remember { mutableStateOf(false) }

    LaunchedEffect(portalProfiles, activePortalId) {
        if (portalProfiles.isEmpty()) {
            expandedPortalId = null
        } else if (!hasAutoExpandedPortal) {
            expandedPortalId = activePortalId ?: portalProfiles.first().id
            hasAutoExpandedPortal = true
        } else if (expandedPortalId != null && portalProfiles.none { it.id == expandedPortalId }) {
            expandedPortalId = activePortalId ?: portalProfiles.firstOrNull()?.id
        }
    }

    fun handleFeedback(res: PortalPresetMutationResult) {
        feedbackMessage = res.feedbackMessage
        isFeedbackError = res.status != PortalPresetMutationStatus.SUCCESS
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(20.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Public,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "Portal-Wise Presets",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Save doc sizes per website (e.g. e-District)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                FilledTonalButton(
                    onClick = { modalState = SettingsPortalModalState.CreateOrRenamePortal(null) },
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("settings_add_portal_btn")
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add Portal", fontWeight = FontWeight.Bold)
                }
            }

            if (portalProfiles.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Group your document limits by portal so you only tap what you are scanning (for example: e-District → Aadhaar 150 KB, Income 200 KB, Photo 1 MB, Other 1 MB).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    onLoadStarterEDistrict { res ->
                                        handleFeedback(res)
                                        if (res.affectedPortalId != null) {
                                            expandedPortalId = res.affectedPortalId
                                            hasAutoExpandedPortal = true
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("settings_load_edistrict_sample_btn")
                            ) {
                                Text(
                                    text = "e-District Sample",
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Button(
                                onClick = { modalState = SettingsPortalModalState.CreateOrRenamePortal(null) },
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("settings_create_custom_portal_btn")
                            ) {
                                Text(
                                    text = "Create Custom",
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    portalProfiles.forEach { portal ->
                        val isExpanded = expandedPortalId == portal.id
                        val isActivePortal = activePortalId == portal.id
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (isActivePortal) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                            },
                            border = BorderStroke(
                                width = if (isActivePortal) 1.5.dp else 1.dp,
                                color = if (isActivePortal) MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                                else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .minimumInteractiveComponentSize()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable {
                                            expandedPortalId = if (isExpanded) null else portal.id
                                        },
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 6.dp)) {
                                        Text(
                                            text = portal.portalName,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${portal.rules.size} document preset${if (portal.rules.size == 1) "" else "s"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    IconButton(
                                        onClick = { modalState = SettingsPortalModalState.CreateOrRenamePortal(portal) },
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("settings_portal_rename_${portal.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Edit,
                                            contentDescription = "Rename ${portal.portalName}",
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = { modalState = SettingsPortalModalState.ConfirmDeletePortal(portal) },
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("settings_portal_delete_${portal.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.DeleteOutline,
                                            contentDescription = "Delete ${portal.portalName}",
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Icon(
                                        imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                        contentDescription = if (isExpanded) "Collapse" else "Expand",
                                        modifier = Modifier.padding(horizontal = 4.dp)
                                    )
                                }

                                AnimatedVisibility(
                                    visible = isExpanded,
                                    enter = fadeIn() + expandVertically(),
                                    exit = fadeOut() + shrinkVertically()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(top = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

                                        if (portal.rules.isEmpty()) {
                                            Text(
                                                text = "No documents in ${portal.portalName} yet. Add your first document limit below.",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        } else {
                                            portal.rules.forEach { rule ->
                                                val isRuleApplied = isActivePortal && activePortalRuleId == rule.id
                                                Surface(
                                                    shape = RoundedCornerShape(12.dp),
                                                    color = if (isRuleApplied) MaterialTheme.colorScheme.primaryContainer
                                                    else MaterialTheme.colorScheme.surface,
                                                    border = BorderStroke(
                                                        1.dp,
                                                        if (isRuleApplied) MaterialTheme.colorScheme.primary
                                                        else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                                                    ),
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .minimumInteractiveComponentSize()
                                                        .clip(RoundedCornerShape(12.dp))
                                                        .clickable {
                                                            onApplyRule(portal.id, rule)
                                                            feedbackMessage = "Active: ${portal.portalName} → ${rule.docName} (${PortalPresetSpec.formatCompactSize(rule.targetKb)})"
                                                            isFeedbackError = false
                                                        }
                                                        .testTag("settings_portal_rule_${rule.id}")
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.SpaceBetween
                                                    ) {
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                            modifier = Modifier.weight(1f)
                                                        ) {
                                                            Icon(
                                                                imageVector = if (isRuleApplied) Icons.Default.Check else Icons.Default.Description,
                                                                contentDescription = null,
                                                                tint = MaterialTheme.colorScheme.primary,
                                                                modifier = Modifier.size(18.dp)
                                                            )
                                                            Column {
                                                                Text(
                                                                    text = rule.docName,
                                                                    style = MaterialTheme.typography.bodyMedium,
                                                                    fontWeight = FontWeight.Bold,
                                                                    maxLines = 1,
                                                                    overflow = TextOverflow.Ellipsis
                                                                )
                                                                val fmtLabel = if (rule.format == PortalRuleFormat.AUTO) "Any format" else rule.format.shortLabel
                                                                Text(
                                                                    text = "Within ${PortalPresetSpec.formatDetailedSize(rule.targetKb)} • $fmtLabel",
                                                                    style = MaterialTheme.typography.labelSmall,
                                                                    color = MaterialTheme.colorScheme.primary,
                                                                    fontWeight = FontWeight.SemiBold,
                                                                    maxLines = 1,
                                                                    overflow = TextOverflow.Ellipsis
                                                                )
                                                            }
                                                        }

                                                        IconButton(
                                                            onClick = { modalState = SettingsPortalModalState.UpsertRule(portal, rule) },
                                                            modifier = Modifier.minimumInteractiveComponentSize()
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Default.Edit,
                                                                contentDescription = "Edit ${rule.docName}",
                                                                modifier = Modifier.size(18.dp)
                                                            )
                                                        }
                                                        IconButton(
                                                            onClick = {
                                                                onRemoveRule(portal.id, rule.id) { res -> handleFeedback(res) }
                                                            },
                                                            modifier = Modifier.minimumInteractiveComponentSize()
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Default.Close,
                                                                contentDescription = "Remove ${rule.docName}",
                                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                modifier = Modifier.size(18.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }

                                        OutlinedButton(
                                            onClick = { modalState = SettingsPortalModalState.UpsertRule(portal, null) },
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .minimumInteractiveComponentSize()
                                                .testTag("settings_portal_add_doc_${portal.id}")
                                        ) {
                                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                text = "Add Document to ${portal.portalName}",
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (!feedbackMessage.isNullOrBlank()) {
                Text(
                    text = feedbackMessage.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isFeedbackError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                )
            }
        }
    }

    when (val modal = modalState) {
        SettingsPortalModalState.None -> Unit

        is SettingsPortalModalState.CreateOrRenamePortal -> {
            val isRename = modal.existingPortal != null
            var nameText by remember(modal) { mutableStateOf(modal.existingPortal?.portalName ?: "") }
            var dialogError by remember(modal) { mutableStateOf<String?>(null) }
            val suggestedPortals = remember { listOf("e-District", "SSC", "Scholarship", "PAN / NSDL", "Passport") }

            AlertDialog(
                onDismissRequest = { modalState = SettingsPortalModalState.None },
                title = {
                    Text(
                        text = if (isRename) "Rename Portal" else "New Portal Workspace",
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = nameText,
                            onValueChange = {
                                nameText = it.take(40)
                                dialogError = null
                            },
                            label = { Text("Portal Name") },
                            placeholder = { Text("e.g. e-District") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("portal_name_input")
                        )
                        if (!isRename) {
                            Text(
                                text = "Quick suggestions:",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                suggestedPortals.forEach { sample ->
                                    FilterChip(
                                        selected = nameText.equals(sample, ignoreCase = true),
                                        onClick = {
                                            nameText = sample
                                            dialogError = null
                                        },
                                        label = { Text(sample) },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    )
                                }
                            }
                        }
                        if (!dialogError.isNullOrBlank()) {
                            Text(
                                text = dialogError.orEmpty(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            if (modal.existingPortal != null) {
                                onRenamePortal(modal.existingPortal.id, nameText) { res ->
                                    if (res.status == PortalPresetMutationStatus.SUCCESS) {
                                        handleFeedback(res)
                                        modalState = SettingsPortalModalState.None
                                    } else {
                                        dialogError = res.feedbackMessage
                                    }
                                }
                            } else {
                                onAddPortal(nameText) { res ->
                                    if (res.status == PortalPresetMutationStatus.SUCCESS) {
                                        handleFeedback(res)
                                        expandedPortalId = res.affectedPortalId
                                        hasAutoExpandedPortal = true
                                        modalState = SettingsPortalModalState.None
                                    } else {
                                        dialogError = res.feedbackMessage
                                    }
                                }
                            }
                        },
                        modifier = Modifier.testTag("portal_name_save_btn")
                    ) {
                        Text(if (isRename) "Save" else "Create")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { modalState = SettingsPortalModalState.None }) {
                        Text("Cancel")
                    }
                }
            )
        }

        is SettingsPortalModalState.UpsertRule -> {
            val isEdit = modal.existingRule != null
            var docNameText by remember(modal) { mutableStateOf(modal.existingRule?.docName ?: "") }
            val initialKb = modal.existingRule?.targetKb ?: 200
            val initialUseMb = initialKb >= 1000 && initialKb % 1000 == 0
            var ruleUnit by remember(modal) { mutableStateOf(if (initialUseMb) PortalSizeUnit.MB else PortalSizeUnit.KB) }
            var sizeText by remember(modal) {
                mutableStateOf(if (initialUseMb) (initialKb / 1000).toString() else initialKb.toString())
            }
            var selectedFormat by remember(modal) { mutableStateOf(modal.existingRule?.format ?: PortalRuleFormat.AUTO) }
            var dialogError by remember(modal) { mutableStateOf<String?>(null) }

            AlertDialog(
                onDismissRequest = { modalState = SettingsPortalModalState.None },
                title = {
                    Text(
                        text = if (isEdit) "Edit Document Rule" else "Add to ${modal.portal.portalName}",
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                text = {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 460.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        OutlinedTextField(
                            value = docNameText,
                            onValueChange = {
                                docNameText = it.take(48)
                                dialogError = null
                            },
                            label = { Text("Document Name") },
                            placeholder = { Text("e.g. Aadhaar Card") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("portal_rule_doc_input")
                        )

                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(PortalPresetSpec.SUGGESTED_DOCUMENT_NAMES) { suggestion ->
                                FilterChip(
                                    selected = docNameText.equals(suggestion, ignoreCase = true),
                                    onClick = {
                                        docNameText = suggestion
                                        dialogError = null
                                    },
                                    label = { Text(suggestion, style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                )
                            }
                        }

                        // Quick limit chips
                        val quickLimits = remember {
                            listOf(
                                50 to "50 KB",
                                100 to "100 KB",
                                150 to "150 KB",
                                200 to "200 KB",
                                500 to "500 KB",
                                1000 to "1 MB",
                                2000 to "2 MB"
                            )
                        }
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(quickLimits) { (kbVal, label) ->
                                val useMb = kbVal >= 1000 && kbVal % 1000 == 0
                                val matches = if (ruleUnit == PortalSizeUnit.MB) {
                                    sizeText.toDoubleOrNull()?.let { kotlin.math.round(it * 1000.0).toInt() } == kbVal
                                } else {
                                    sizeText.toIntOrNull() == kbVal
                                }
                                FilterChip(
                                    selected = matches,
                                    onClick = {
                                        ruleUnit = if (useMb) PortalSizeUnit.MB else PortalSizeUnit.KB
                                        sizeText = if (useMb) (kbVal / 1000).toString() else kbVal.toString()
                                        dialogError = null
                                    },
                                    label = { Text(label, fontWeight = FontWeight.Bold) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedTextField(
                                value = sizeText,
                                onValueChange = { raw ->
                                    var dotSeen = false
                                    val filtered = raw.filter { ch ->
                                        ch.isDigit() || (ruleUnit == PortalSizeUnit.MB && ch == '.' && !dotSeen).also { kept ->
                                            if (kept && ch == '.') dotSeen = true
                                        }
                                    }.take(5)
                                    sizeText = filtered
                                    dialogError = null
                                },
                                label = { Text("Max Size") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = if (ruleUnit == PortalSizeUnit.MB) KeyboardType.Decimal else KeyboardType.Number
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("portal_rule_size_input")
                            )
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Row(modifier = Modifier.padding(3.dp)) {
                                    PortalSizeUnit.entries.forEach { unit ->
                                        val selected = ruleUnit == unit
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable {
                                                    if (unit != ruleUnit) {
                                                        val currentNum = sizeText.toDoubleOrNull()
                                                        ruleUnit = unit
                                                        if (currentNum != null && currentNum > 0) {
                                                            sizeText = if (unit == PortalSizeUnit.MB) {
                                                                val mb = currentNum / 1000.0
                                                                String.format(java.util.Locale.US, "%.2f", mb)
                                                                    .trimEnd('0')
                                                                    .trimEnd('.')
                                                            } else {
                                                                kotlin.math.round(currentNum * 1000.0).toInt().toString()
                                                            }
                                                        }
                                                    }
                                                }
                                        ) {
                                            Box(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = unit.name,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        Text(
                            text = "Preferred Output Format",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            PortalRuleFormat.entries.forEach { fmt ->
                                val selected = selectedFormat == fmt
                                FilterChip(
                                    selected = selected,
                                    onClick = { selectedFormat = fmt },
                                    label = { Text(fmt.shortLabel, fontWeight = FontWeight.Bold) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .minimumInteractiveComponentSize()
                                )
                            }
                        }

                        if (!dialogError.isNullOrBlank()) {
                            Text(
                                text = dialogError.orEmpty(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val parsedKb = if (ruleUnit == PortalSizeUnit.MB) {
                                sizeText.toDoubleOrNull()?.let { kotlin.math.round(it * 1000.0).toInt() }
                            } else {
                                sizeText.toIntOrNull()
                            }
                            if (parsedKb == null || parsedKb !in CompressionPresetSpec.MIN_PRESET_KB..CompressionPresetSpec.MAX_PRESET_KB) {
                                dialogError = "Enter a valid limit between ${CompressionPresetSpec.MIN_PRESET_KB} KB and 25 MB."
                                return@Button
                            }
                            onUpsertRule(
                                modal.portal.id,
                                modal.existingRule?.id,
                                docNameText,
                                parsedKb,
                                selectedFormat
                            ) { res ->
                                if (res.status == PortalPresetMutationStatus.SUCCESS) {
                                    handleFeedback(res)
                                    modalState = SettingsPortalModalState.None
                                } else {
                                    dialogError = res.feedbackMessage
                                }
                            }
                        },
                        modifier = Modifier.testTag("portal_rule_save_btn")
                    ) {
                        Text(if (isEdit) "Update" else "Save Rule")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { modalState = SettingsPortalModalState.None }) {
                        Text("Cancel")
                    }
                }
            )
        }

        is SettingsPortalModalState.ConfirmDeletePortal -> {
            AlertDialog(
                onDismissRequest = { modalState = SettingsPortalModalState.None },
                title = { Text("Delete \"${modal.portal.portalName}\"?", fontWeight = FontWeight.Bold) },
                text = { Text("This removes this portal and all ${modal.portal.rules.size} saved document limits inside it.") },
                confirmButton = {
                    Button(
                        onClick = {
                            onRemovePortal(modal.portal.id) { res -> handleFeedback(res) }
                            modalState = SettingsPortalModalState.None
                        }
                    ) {
                        Text("Delete")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { modalState = SettingsPortalModalState.None }) {
                        Text("Cancel")
                    }
                }
            )
        }
    }
}
