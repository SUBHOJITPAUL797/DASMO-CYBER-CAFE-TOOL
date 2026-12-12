package com.example.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.DocumentEntity
import com.example.data.PortalCaptureSpec
import com.example.data.PortalMimeMode
import com.example.data.PortalRequestConfig
import com.example.data.PortalSizeUnit
import java.io.File

sealed interface PortalCaptureStage {
    data object ChoosingSource : PortalCaptureStage

    data class Processing(
        val progressFraction: Float,
        val statusLabel: String
    ) : PortalCaptureStage

    data class Ready(
        val outputFile: File,
        val outputMimeType: String,
        val outputBaseName: String,
        val actualBytes: Long,
        val targetKbBudget: Int,
        val usedAutoEnhance: Boolean,
        val pageCount: Int,
        val previewBitmap: Bitmap?,
        val detectedPersonName: String,
        val detectedDocumentType: String
    ) : PortalCaptureStage

    data class Error(val message: String) : PortalCaptureStage
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PortalCaptureScreen(
    isPickerMode: Boolean,
    requestConfig: PortalRequestConfig,
    targetInputText: String,
    sizeUnit: PortalSizeUnit,
    safeTargetKb: Int,
    customPresetsKb: List<Int> = com.example.data.CompressionPresetSpec.DEFAULT_PRESETS_KB,
    outputAsPdf: Boolean,
    autoEnhance: Boolean,
    enableLocalOcr: Boolean,
    saveCopyToDasmo: Boolean,
    isFinalizing: Boolean,
    recentDocs: List<DocumentEntity>,
    stage: PortalCaptureStage,
    hasActiveCapturedSource: Boolean,
    onTargetInputChange: (String) -> Unit,
    onSelectPreset: (value: Double, unit: PortalSizeUnit) -> Unit,
    onSelectUnit: (PortalSizeUnit) -> Unit,
    onSaveCustomPresetKb: ((Int) -> Unit)? = null,
    onToggleOutputPdf: (Boolean) -> Unit,
    onToggleAutoEnhance: (Boolean) -> Unit,
    onToggleEnableLocalOcr: (Boolean) -> Unit,
    onToggleSaveCopyToDasmo: (Boolean) -> Unit,
    onLaunchDocumentScanner: () -> Unit,
    onLaunchQuickCamera: () -> Unit,
    onPickPhoneFile: () -> Unit,
    onSelectRecentDoc: (DocumentEntity) -> Unit,
    onUpdateOutputBaseName: (String) -> Unit,
    onRecompressExistingSource: () -> Unit,
    onSwitchBackToSource: () -> Unit,
    onConfirmReturnOrShare: () -> Unit,
    onSaveCopyOnlyStandalone: () -> Unit,
    onClose: () -> Unit
) {
    val tealAccent = Color(0xFF00BFA5)
    val acceptedRequirementText = when (requestConfig.mimeMode) {
        PortalMimeMode.IMAGE_ONLY -> "Site requires: Photo (JPEG)"
        PortalMimeMode.PDF_ONLY -> "Site requires: PDF Document"
        PortalMimeMode.IMAGE_OR_PDF -> if (isPickerMode) {
            "Site accepts: Photo (JPEG) or PDF"
        } else {
            "Direct Size Camera & File Shrink"
        }
    }

    BackHandler(enabled = stage !is PortalCaptureStage.ChoosingSource && !isFinalizing) {
        onSwitchBackToSource()
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                title = {
                    Column {
                        Text(
                            text = if (isPickerMode) "Portal Size Capture" else "Direct Size Capture",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = acceptedRequirementText,
                            style = MaterialTheme.typography.labelSmall,
                            color = tealAccent
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("portal_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close Portal Capture"
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Step 1 Card: Target Size & Output Format
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        val parsedTarget = targetInputText.toDoubleOrNull()
                        val displayLimitText = if (parsedTarget != null && parsedTarget > 0.0) {
                            PortalCaptureSpec.formatTargetLimitLabel(parsedTarget, sizeUnit)
                        } else {
                            "Not set"
                        }
                        val safetyAimText = if (safeTargetKb >= 1000) {
                            "Safety aim: <= $safeTargetKb KB (${PortalCaptureSpec.formatReadableSize(safeTargetKb * 1024L)})"
                        } else {
                            "Safety aim: <= $safeTargetKb KB so portals accept cleanly"
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "MAX UPLOAD SIZE • LIMIT: $displayLimitText",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = safetyAimText,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = tealAccent.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = if (outputAsPdf) "PDF" else "JPEG",
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = tealAccent
                                )
                            }
                        }

                        val portalPresets = androidx.compose.runtime.remember(customPresetsKb) {
                            com.example.data.CompressionPresetSpec.mergePortalPresets(customPresetsKb)
                        }
                        // Preset Size Chips (user custom KB presets + MB shortcuts)
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(portalPresets) { preset ->
                                val parsedInput = targetInputText.toDoubleOrNull()
                                val isSelected = parsedInput != null &&
                                    kotlin.math.abs(parsedInput - preset.value) < 0.01 &&
                                    sizeUnit == preset.unit
                                FilterChip(
                                    selected = isSelected,
                                    onClick = { onSelectPreset(preset.value, preset.unit) },
                                    label = {
                                        Text(
                                            text = preset.label,
                                            fontWeight = FontWeight.Bold
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                    ),
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                )
                            }
                        }

                        // Custom Amount + KB / MB Unit Switch
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = targetInputText,
                                onValueChange = onTargetInputChange,
                                label = { Text("Custom Size Limit") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = if (sizeUnit == PortalSizeUnit.MB) KeyboardType.Decimal else KeyboardType.Number
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("portal_custom_size_input")
                            )
                            PortalSizeUnit.entries.forEach { unit ->
                                val selected = sizeUnit == unit
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                    ),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable { onSelectUnit(unit) }
                                ) {
                                    Box(
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = unit.name,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                        }

                        val customTooSmall = parsedTarget != null && sizeUnit == PortalSizeUnit.KB && parsedTarget < 15.0
                        val customInvalid = targetInputText.isBlank() || parsedTarget == null || parsedTarget <= 0.0
                        val parsedCustomKbInt = if (sizeUnit == PortalSizeUnit.KB) targetInputText.toIntOrNull() else null
                        if (onSaveCustomPresetKb != null &&
                            parsedCustomKbInt != null &&
                            parsedCustomKbInt in com.example.data.CompressionPresetSpec.MIN_PRESET_KB..com.example.data.CompressionPresetSpec.MAX_PRESET_KB &&
                            parsedCustomKbInt !in customPresetsKb &&
                            customPresetsKb.size < com.example.data.CompressionPresetSpec.MAX_PRESET_COUNT
                        ) {
                            androidx.compose.material3.TextButton(
                                onClick = { onSaveCustomPresetKb(parsedCustomKbInt) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("portal_save_preset_btn")
                            ) {
                                Text(
                                    text = "+ Save $parsedCustomKbInt KB to Settings Presets",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        if (customInvalid || customTooSmall) {
                            Text(
                                text = if (customTooSmall) {
                                    "Minimum practical size is 15 KB (auto-adjusted safely)."
                                } else {
                                    "Enter a number above 0 (defaulting safely to $safeTargetKb KB)."
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                        }

                        // Output Format Selector
                        if (requestConfig.mimeMode == PortalMimeMode.IMAGE_OR_PDF) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FormatChoiceTile(
                                    title = "Photo (JPEG)",
                                    icon = Icons.Default.Image,
                                    selected = !outputAsPdf,
                                    onClick = { onToggleOutputPdf(false) },
                                    modifier = Modifier.weight(1f)
                                )
                                FormatChoiceTile(
                                    title = "PDF File",
                                    icon = Icons.Default.PictureAsPdf,
                                    selected = outputAsPdf,
                                    onClick = { onToggleOutputPdf(true) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        // Enhance Toggle
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AutoFixHigh,
                                    contentDescription = null,
                                    tint = tealAccent,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Auto-Enhance Document Clarity",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Switch(
                                checked = autoEnhance,
                                onCheckedChange = onToggleAutoEnhance,
                                modifier = Modifier.testTag("portal_auto_enhance_switch")
                            )
                        }

                        // Local OCR Auto-Detect & Smart Naming Toggle (ON by default, optional to disable)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DocumentScanner,
                                    contentDescription = null,
                                    tint = if (enableLocalOcr) tealAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column {
                                    Text(
                                        text = "Local OCR Auto-Naming",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = if (enableLocalOcr) {
                                            "Detects document type & name on device"
                                        } else {
                                            "Off — skips text scan & keeps default name"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Switch(
                                checked = enableLocalOcr,
                                onCheckedChange = onToggleEnableLocalOcr,
                                modifier = Modifier.testTag("portal_local_ocr_switch")
                            )
                        }

                        // Re-apply button when already holding a captured source & currently previewing
                        if (hasActiveCapturedSource && stage is PortalCaptureStage.Ready) {
                            val configDirty = safeTargetKb != stage.targetKbBudget ||
                                outputAsPdf != (stage.outputMimeType == "application/pdf") ||
                                autoEnhance != stage.usedAutoEnhance
                            if (configDirty) {
                                Button(
                                    onClick = onRecompressExistingSource,
                                    enabled = !isFinalizing,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        "Apply Updated ${if (outputAsPdf) "PDF" else "JPEG"} (${safeTargetKb} KB) Without Retaking",
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                }
                            } else {
                                OutlinedButton(
                                    onClick = onRecompressExistingSource,
                                    enabled = !isFinalizing,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .minimumInteractiveComponentSize()
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Re-Compress With Current Settings", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

                // Step 2/3 Dynamic Stage Content
                AnimatedContent(targetState = stage, label = "portal_capture_stage") { currentStage ->
                    when (currentStage) {
                        is PortalCaptureStage.ChoosingSource -> {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                // Hero 1: ML Kit Document Scanner (Camera + Auto-Crop + Multi-page)
                                Surface(
                                    shape = RoundedCornerShape(22.dp),
                                    color = Color.Transparent,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(22.dp))
                                        .background(
                                            Brush.linearGradient(
                                                listOf(
                                                    MaterialTheme.colorScheme.primary,
                                                    Color(0xFF00BFA5)
                                                )
                                            )
                                        )
                                        .clickable(onClick = onLaunchDocumentScanner)
                                        .testTag("portal_scan_camera_button")
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(18.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(50.dp)
                                                .clip(RoundedCornerShape(16.dp))
                                                .background(Color.White.copy(alpha = 0.2f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.DocumentScanner,
                                                contentDescription = "Scan With Camera",
                                                tint = Color.White,
                                                modifier = Modifier.size(28.dp)
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Text(
                                                    text = "Auto-Crop Smart Scanner",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    color = Color.White
                                                )
                                                Surface(
                                                    shape = RoundedCornerShape(8.dp),
                                                    color = Color.White.copy(alpha = 0.22f)
                                                ) {
                                                    Text(
                                                        text = "DRIVE-STYLE",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.ExtraBold,
                                                        fontSize = 9.sp,
                                                        color = Color.White,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                            Text(
                                                text = if (outputAsPdf) {
                                                    "Auto-crops Photo IDs, handwritten mail & multi-page docs into a ${safeTargetKb} KB PDF"
                                                } else {
                                                    "Auto-crops Photo IDs (front & back), handwritten notes & docs under ${safeTargetKb} KB"
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = Color.White.copy(alpha = 0.92f)
                                            )
                                        }
                                        Icon(
                                            imageVector = Icons.Default.ChevronRight,
                                            contentDescription = null,
                                            tint = Color.White
                                        )
                                    }
                                }

                                // Secondary 2-column Row: Normal Camera Photo + Existing Phone File/PDF
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    SourceActionCard(
                                        title = "Normal Camera",
                                        subtitle = "Full photo snap / passport",
                                        icon = Icons.Default.CameraAlt,
                                        accent = Color(0xFFFF6D3A),
                                        onClick = onLaunchQuickCamera,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("portal_quick_camera_button")
                                    )
                                    SourceActionCard(
                                        title = "Phone File / PDF",
                                        subtitle = "Shrink oversized phone file",
                                        icon = Icons.Default.FolderOpen,
                                        accent = tealAccent,
                                        onClick = onPickPhoneFile,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("portal_pick_file_button")
                                    )
                                }

                                // Recent Dasmo Docs Strip
                                if (recentDocs.isNotEmpty()) {
                                    Text(
                                        text = "RECENT DASMO SCANS (TAP TO RESIZE & USE)",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 4.dp)
                                    )
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        recentDocs.forEach { doc ->
                                            val file = File(doc.localFilePath)
                                            val isPdfDoc = doc.fileName.endsWith(".pdf", ignoreCase = true)
                                            Surface(
                                                shape = RoundedCornerShape(16.dp),
                                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(16.dp))
                                                    .clickable { onSelectRecentDoc(doc) }
                                            ) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(38.dp)
                                                            .clip(RoundedCornerShape(10.dp))
                                                            .background(
                                                                if (isPdfDoc) Color(0xFFE53935).copy(alpha = 0.16f)
                                                                else MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                                            ),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Icon(
                                                            imageVector = if (isPdfDoc) Icons.Default.PictureAsPdf else Icons.Default.Image,
                                                            contentDescription = null,
                                                            tint = if (isPdfDoc) Color(0xFFE53935) else MaterialTheme.colorScheme.primary,
                                                            modifier = Modifier.size(20.dp)
                                                        )
                                                    }
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            text = "${doc.personName} • ${doc.documentType}",
                                                            style = MaterialTheme.typography.bodyMedium,
                                                            fontWeight = FontWeight.Bold,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        Text(
                                                            text = "${doc.fileName} (${PortalCaptureSpec.formatReadableSize(file.length())})",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                    Icon(
                                                        imageVector = Icons.Default.ChevronRight,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        is PortalCaptureStage.Processing -> {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                                shape = RoundedCornerShape(22.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(24.dp),
                                    verticalArrangement = Arrangement.spacedBy(14.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(56.dp)
                                            .clip(CircleShape)
                                            .background(tealAccent.copy(alpha = 0.16f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Compress,
                                            contentDescription = null,
                                            tint = tealAccent,
                                            modifier = Modifier.size(28.dp)
                                        )
                                    }
                                    Text(
                                        text = currentStage.statusLabel,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    LinearProgressIndicator(
                                        progress = { currentStage.progressFraction.coerceIn(0.05f, 1f) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(8.dp)
                                            .clip(RoundedCornerShape(4.dp))
                                    )
                                }
                            }
                        }

                        is PortalCaptureStage.Ready -> {
                            val withinBudget = currentStage.actualBytes <= (currentStage.targetKbBudget * 1024L) + 1024L
                            val badgeColor = if (withinBudget) Color(0xFF2E7D32) else Color(0xFFE65100)
                            val extLabel = if (currentStage.outputMimeType == "application/pdf") ".pdf" else ".jpeg"

                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)),
                                shape = RoundedCornerShape(22.dp),
                                border = BorderStroke(1.5.dp, badgeColor.copy(alpha = 0.65f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    // Verified Size Banner
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = badgeColor.copy(alpha = 0.18f),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (withinBudget) Icons.Default.CheckCircle else Icons.Default.Tune,
                                                contentDescription = null,
                                                tint = if (withinBudget) Color(0xFF4CAF50) else Color(0xFFFF9800)
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = if (withinBudget) {
                                                        "Ready: ${PortalCaptureSpec.formatReadableSize(currentStage.actualBytes)} ✓"
                                                    } else {
                                                        "Compressed to ${PortalCaptureSpec.formatReadableSize(currentStage.actualBytes)}"
                                                    },
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.ExtraBold
                                                )
                                                Text(
                                                    text = if (withinBudget) {
                                                        "Fits safely under ${currentStage.targetKbBudget} KB • ${currentStage.pageCount} page${if (currentStage.pageCount == 1) "" else "s"}"
                                                    } else {
                                                        "Increase KB/MB target above & tap Apply if site rejects this size"
                                                    },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }

                                    // Preview Thumbnail
                                    if (currentStage.previewBitmap != null) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(min = 140.dp, max = 240.dp)
                                                .clip(RoundedCornerShape(16.dp))
                                                .background(Color.Black.copy(alpha = 0.35f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Image(
                                                bitmap = currentStage.previewBitmap.asImageBitmap(),
                                                contentDescription = "Captured Preview",
                                                contentScale = ContentScale.Fit,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(max = 240.dp)
                                            )
                                        }
                                    }

                                    if (currentStage.detectedDocumentType.isNotBlank() &&
                                        !currentStage.detectedDocumentType.equals("Document", ignoreCase = true) &&
                                        !currentStage.detectedDocumentType.equals("PDF Document", ignoreCase = true)
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = tealAccent.copy(alpha = 0.14f)
                                        ) {
                                            Text(
                                                text = "Detected: ${currentStage.detectedDocumentType}",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = tealAccent,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                            )
                                        }
                                    }

                                    OutlinedTextField(
                                        value = currentStage.outputBaseName,
                                        onValueChange = onUpdateOutputBaseName,
                                        label = { Text("Upload Filename") },
                                        singleLine = true,
                                        leadingIcon = {
                                            Icon(Icons.Default.Description, contentDescription = null)
                                        },
                                        suffix = {
                                            Text(
                                                text = extLabel,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    )

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Also save copy in Dasmo & Documents",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Switch(
                                            checked = saveCopyToDasmo,
                                            onCheckedChange = onToggleSaveCopyToDasmo
                                        )
                                    }

                                    val configDirty = safeTargetKb != currentStage.targetKbBudget ||
                                        outputAsPdf != (currentStage.outputMimeType == "application/pdf") ||
                                        autoEnhance != currentStage.usedAutoEnhance
                                    if (configDirty) {
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = MaterialTheme.colorScheme.tertiaryContainer,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = "Size/format changed above — tap \"Apply Updated\" above first if you want the new limit.",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                            )
                                        }
                                    }

                                    Button(
                                        onClick = onConfirmReturnOrShare,
                                        enabled = !isFinalizing,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Color(0xFF00C853),
                                            contentColor = Color.White
                                        ),
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 52.dp)
                                            .testTag("portal_attach_confirm_button")
                                    ) {
                                        Icon(
                                            imageVector = if (isPickerMode) Icons.Default.CloudUpload else Icons.Default.Share,
                                            contentDescription = null
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = when {
                                                isFinalizing -> "Preparing File..."
                                                isPickerMode -> "Attach & Upload to Website"
                                                else -> "Share Sized File"
                                            },
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.ExtraBold
                                        )
                                    }

                                    if (!isPickerMode) {
                                        OutlinedButton(
                                            onClick = onSaveCopyOnlyStandalone,
                                            enabled = !isFinalizing,
                                            shape = RoundedCornerShape(14.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .minimumInteractiveComponentSize()
                                        ) {
                                            Text(
                                                if (isFinalizing) "Saving..." else "Save to Documents & Dasmo History",
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }

                                    OutlinedButton(
                                        onClick = onSwitchBackToSource,
                                        enabled = !isFinalizing,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .minimumInteractiveComponentSize()
                                    ) {
                                        Text("Retake / Pick Different File", fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }

                        is PortalCaptureStage.Error -> {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                                shape = RoundedCornerShape(20.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(18.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ErrorOutline,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onErrorContainer
                                        )
                                        Text(
                                            text = currentStage.message,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Button(
                                        onClick = onSwitchBackToSource,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("Try Again")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FormatChoiceTile(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun SourceActionCard(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = accent.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accent.copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = accent,
                    modifier = Modifier.size(20.dp)
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp
            )
        }
    }
}
