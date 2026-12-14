package com.example.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import com.example.data.CompressionPresetSpec
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.example.data.ImageProcessor
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

sealed interface ShrinkPdfUiState {
    data object Idle : ShrinkPdfUiState
    data object Inspecting : ShrinkPdfUiState
    data class Selected(
        val sourceUri: Uri,
        val tempSourceFile: File,
        val displayName: String,
        val originalBytes: Long,
        val pageCount: Int,
        val sourceKind: ImageProcessor.ShrinkSourceKind = ImageProcessor.ShrinkSourceKind.PDF,
        val imageWidthPx: Int = 0,
        val imageHeightPx: Int = 0,
        val suggestedOutputBaseName: String? = null,
        val detectedPersonName: String? = null,
        val detectedDocumentType: String? = null
    ) : ShrinkPdfUiState

    data class Compressing(
        val displayName: String,
        val originalBytes: Long,
        val pageCount: Int,
        val progressFraction: Float,
        val statusLabel: String,
        val sourceKind: ImageProcessor.ShrinkSourceKind = ImageProcessor.ShrinkSourceKind.PDF
    ) : ShrinkPdfUiState

    data class Completed(
        val outputFileName: String,
        val originalBytes: Long,
        val compressedBytes: Long,
        val pageCount: Int,
        val savedFile: File,
        val uploadRequested: Boolean,
        val isUploadedToDrive: Boolean,
        val driveFolderLabel: String,
        val outputMimeType: String = "application/pdf"
    ) : ShrinkPdfUiState

    data class Error(val message: String) : ShrinkPdfUiState
}

@Composable
fun ShrinkPdfDialog(
    state: ShrinkPdfUiState,
    defaultTargetKb: Int,
    customPresetsKb: List<Int> = CompressionPresetSpec.DEFAULT_PRESETS_KB,
    recentTargetSizesKb: List<Int> = emptyList(),
    defaultAutoEnhance: Boolean,
    isGoogleSignedIn: Boolean,
    activeDriveFolderLabel: String,
    onSaveCustomPreset: ((Int) -> Unit)? = null,
    onPdfPicked: (Uri) -> Unit,
    onStartShrink: (
        targetSizeKb: Int,
        autoEnhance: Boolean,
        uploadToDrive: Boolean,
        outputBaseName: String,
        outputAsPdf: Boolean
    ) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val supportedMimeTypes = remember {
        arrayOf("application/pdf", "image/jpeg", "image/png", "image/webp")
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            onPdfPicked(uri)
        }
    }

    val presetSizes = remember(customPresetsKb) {
        CompressionPresetSpec.normalizePresets(customPresetsKb)
    }

    var targetKb by remember(state) {
        mutableIntStateOf(
            when (state) {
                is ShrinkPdfUiState.Selected -> {
                    val origKb = ((state.originalBytes + 512L) / 1024L).toInt().coerceAtLeast(20)
                    when {
                        defaultTargetKb < origKb -> defaultTargetKb.coerceIn(
                            CompressionPresetSpec.MIN_PRESET_KB,
                            CompressionPresetSpec.MAX_PRESET_KB
                        )
                        origKb > 400 -> (origKb * 0.65f).roundToInt().coerceIn(50, 2000)
                        origKb > 200 -> 150
                        else -> (origKb * 0.6f).roundToInt().coerceIn(30, 200)
                    }
                }
                else -> defaultTargetKb.coerceIn(
                    CompressionPresetSpec.MIN_PRESET_KB,
                    CompressionPresetSpec.MAX_PRESET_KB
                )
            }
        )
    }
    var customKbText by remember(state) { mutableStateOf(targetKb.toString()) }
    var autoEnhance by remember { mutableStateOf(defaultAutoEnhance) }
    var uploadToDrive by remember(isGoogleSignedIn) { mutableStateOf(isGoogleSignedIn) }
    var outputAsPdf by remember(state) {
        mutableStateOf(
            when (state) {
                is ShrinkPdfUiState.Selected -> state.sourceKind == ImageProcessor.ShrinkSourceKind.PDF
                else -> true
            }
        )
    }
    var outputBaseName by remember(state) {
        mutableStateOf(
            if (state is ShrinkPdfUiState.Selected) {
                val suggested = state.suggestedOutputBaseName?.trim()
                if (!suggested.isNullOrEmpty()) {
                    suggested
                } else {
                    val base = state.displayName.substringBeforeLast(".").trim().ifEmpty { "Document" }
                    "${base}_shrunk"
                }
            } else ""
        )
    }

    val isBusy = state is ShrinkPdfUiState.Inspecting || state is ShrinkPdfUiState.Compressing

    Dialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = !isBusy,
            dismissOnClickOutside = !isBusy
        )
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 8.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 18.dp)
                .widthIn(max = 560.dp)
                .navigationBarsPadding()
                .imePadding()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(
                                        MaterialTheme.colorScheme.primary,
                                        Color(0xFF00BFA5)
                                    )
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Compress,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Shrink Any PDF or Image",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Ghostscript-grade compression for phone & WhatsApp files",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (!isBusy) {
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("shrink_pdf_close_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close Shrink Tool",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                when (state) {
                    ShrinkPdfUiState.Idle -> {
                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f),
                            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("shrink_pdf_pick_button")
                                .clickable { filePickerLauncher.launch(supportedMimeTypes) }
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(56.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xFFE53935).copy(alpha = 0.14f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PictureAsPdf,
                                            contentDescription = null,
                                            tint = Color(0xFFE53935),
                                            modifier = Modifier.size(30.dp)
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(56.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Image,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(30.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = "Tap to Pick Any PDF or Photo",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Pick a large marksheet, Aadhaar, WhatsApp photo, or downloaded PDF to shrink straight to an exact KB target.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Button(
                                    onClick = { filePickerLauncher.launch(supportedMimeTypes) },
                                    shape = RoundedCornerShape(14.dp),
                                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.FolderOpen,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Browse PDFs & Photos", fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ShrinkFeaturePill("Exact KB Limit", Modifier.weight(1f))
                            ShrinkFeaturePill("PDF & JPEG", Modifier.weight(1f))
                            ShrinkFeaturePill("Drive Sync", Modifier.weight(1f))
                        }
                    }

                    ShrinkPdfUiState.Inspecting -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                            Text(
                                text = "Inspecting selected file...",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    is ShrinkPdfUiState.Selected -> {
                        val originalKb = ((state.originalBytes + 512L) / 1024L).coerceAtLeast(1L)
                        val isImageSource = state.sourceKind == ImageProcessor.ShrinkSourceKind.IMAGE
                        val effectiveOutputPdf = if (isImageSource) outputAsPdf else true
                        val outputExtension = if (effectiveOutputPdf) ".pdf" else ".jpeg"

                        // Selected File Summary Card
                        Card(
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(42.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(
                                            if (isImageSource) {
                                                Color(0xFF00897B).copy(alpha = 0.16f)
                                            } else {
                                                Color(0xFFE53935).copy(alpha = 0.15f)
                                            }
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (isImageSource) Icons.Default.Image else Icons.Default.PictureAsPdf,
                                        contentDescription = null,
                                        tint = if (isImageSource) Color(0xFF00897B) else Color(0xFFE53935),
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = state.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val detailSubtitle = if (isImageSource && state.imageWidthPx > 0 && state.imageHeightPx > 0) {
                                        "${formatFileBytes(state.originalBytes)}  •  ${state.imageWidthPx}×${state.imageHeightPx} px"
                                    } else {
                                        "${formatFileBytes(state.originalBytes)}  •  ${state.pageCount} page${if (state.pageCount == 1) "" else "s"}"
                                    }
                                    Text(
                                        text = detailSubtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                TextButton(
                                    onClick = { filePickerLauncher.launch(supportedMimeTypes) }
                                ) {
                                    Text("Change", fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        // Output Format Choice when compressing an Image
                        if (isImageSource) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "OUTPUT FORMAT",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    FilterChip(
                                        selected = !outputAsPdf,
                                        onClick = { outputAsPdf = false },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Default.Image,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        },
                                        label = { Text("Image (JPEG)", fontWeight = FontWeight.Bold) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                            selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("shrink_output_jpeg_chip")
                                    )
                                    FilterChip(
                                        selected = outputAsPdf,
                                        onClick = { outputAsPdf = true },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Default.PictureAsPdf,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        },
                                        label = { Text("Convert to PDF", fontWeight = FontWeight.Bold) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                            selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("shrink_output_pdf_chip")
                                    )
                                }
                            }
                        }

                        // Output File Name
                        OutlinedTextField(
                            value = outputBaseName,
                            onValueChange = { outputBaseName = it },
                            label = { Text(if (effectiveOutputPdf) "Output PDF Name" else "Output Image Name") },
                            suffix = { Text(outputExtension, fontWeight = FontWeight.Bold) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )

                        // Target KB Presets
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "TARGET SIZE LIMIT",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "Now: ${formatFileBytes(state.originalBytes)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            LastUsedCompressSizeRow(
                                recentSizesKb = recentTargetSizesKb,
                                selectedKb = targetKb,
                                onSelectSize = { recentKb ->
                                    targetKb = recentKb
                                    customKbText = recentKb.toString()
                                },
                                tagPrefix = "shrink_last_used"
                            )

                            TargetSizePresetChipGroup(
                                presetsKb = presetSizes,
                                selectedKb = targetKb,
                                onSelectPreset = { preset ->
                                    targetKb = preset
                                    customKbText = preset.toString()
                                },
                                wrapRows = false,
                                tagPrefix = "shrink_pdf_preset"
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Slider(
                                    value = targetKb.toFloat().coerceIn(CompressionPresetSpec.MIN_PRESET_KB.toFloat(), 2000f),
                                    onValueChange = { value ->
                                        val snapped = ((value / 10f).roundToInt() * 10)
                                            .coerceIn(CompressionPresetSpec.MIN_PRESET_KB, 2000)
                                        targetKb = snapped
                                        customKbText = snapped.toString()
                                    },
                                    valueRange = CompressionPresetSpec.MIN_PRESET_KB.toFloat()..2000f,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = customKbText,
                                    onValueChange = { input ->
                                        val digits = input.filter { it.isDigit() }.take(5)
                                        customKbText = digits
                                        digits.toIntOrNull()?.let { parsed ->
                                            if (parsed in CompressionPresetSpec.MIN_PRESET_KB..CompressionPresetSpec.MAX_PRESET_KB) {
                                                targetKb = parsed
                                            }
                                        }
                                    },
                                    suffix = { Text("KB", fontSize = 11.sp) },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.width(104.dp)
                                )
                            }

                            val parsedCustomKb = customKbText.toIntOrNull()
                            val effectiveTargetKb = (parsedCustomKb ?: targetKb).coerceIn(
                                CompressionPresetSpec.MIN_PRESET_KB,
                                CompressionPresetSpec.MAX_PRESET_KB
                            )

                            if (onSaveCustomPreset != null &&
                                parsedCustomKb != null &&
                                parsedCustomKb in CompressionPresetSpec.MIN_PRESET_KB..CompressionPresetSpec.MAX_PRESET_KB &&
                                parsedCustomKb !in presetSizes &&
                                presetSizes.size < CompressionPresetSpec.MAX_PRESET_COUNT
                            ) {
                                TextButton(
                                    onClick = { onSaveCustomPreset(parsedCustomKb) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("shrink_pdf_save_preset_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Save $parsedCustomKb KB to Presets", fontWeight = FontWeight.SemiBold)
                                }
                            }

                            if (parsedCustomKb != null && parsedCustomKb < CompressionPresetSpec.MIN_PRESET_KB) {
                                Text(
                                    text = "Minimum readable target is ${CompressionPresetSpec.MIN_PRESET_KB} KB (will use ${CompressionPresetSpec.MIN_PRESET_KB} KB).",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFFFF9800),
                                    fontWeight = FontWeight.SemiBold
                                )
                            } else if (effectiveTargetKb.toLong() >= originalKb) {
                                Text(
                                    text = "Tip: Original file is already ${originalKb} KB. Pick a smaller KB target to reduce size.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFFFF9800),
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        // Enhancement & Drive Upload Toggles
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.AutoFixHigh,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Column {
                                            Text(
                                                text = "Crisp Text & Paper Cleanup",
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = "Sharpen dark ink & remove camera/scan haze",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    Switch(checked = autoEnhance, onCheckedChange = { autoEnhance = it })
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.CloudUpload,
                                            contentDescription = null,
                                            tint = if (isGoogleSignedIn) Color(0xFF00C853) else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Column {
                                            Text(
                                                text = "Upload to Google Drive",
                                                style = MaterialTheme.typography.bodySmall,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = if (isGoogleSignedIn) {
                                                    "Folder: $activeDriveFolderLabel • Auto-retries offline"
                                                } else {
                                                    "Sign in to Google Drive to enable cloud upload"
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    Switch(
                                        checked = uploadToDrive && isGoogleSignedIn,
                                        enabled = isGoogleSignedIn,
                                        onCheckedChange = { uploadToDrive = it }
                                    )
                                }
                            }
                        }

                        // Primary CTA
                        val ctaTargetKb = (customKbText.toIntOrNull() ?: targetKb).coerceIn(
                            CompressionPresetSpec.MIN_PRESET_KB,
                            CompressionPresetSpec.MAX_PRESET_KB
                        )
                        val ctaLabel = when {
                            isImageSource && effectiveOutputPdf -> "Convert & Shrink PDF to $ctaTargetKb KB"
                            isImageSource -> "Shrink Image to $ctaTargetKb KB"
                            else -> "Shrink PDF to $ctaTargetKb KB"
                        }
                        Button(
                            onClick = {
                                onStartShrink(
                                    ctaTargetKb,
                                    autoEnhance,
                                    uploadToDrive && isGoogleSignedIn,
                                    outputBaseName,
                                    effectiveOutputPdf
                                )
                            },
                            shape = RoundedCornerShape(16.dp),
                            contentPadding = PaddingValues(vertical = 14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("shrink_pdf_start_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Compress,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = ctaLabel,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }

                    is ShrinkPdfUiState.Compressing -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 22.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(
                                color = MaterialTheme.colorScheme.primary,
                                strokeWidth = 3.5.dp,
                                modifier = Modifier.size(44.dp)
                            )
                            Text(
                                text = state.statusLabel,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center
                            )
                            LinearProgressIndicator(
                                progress = { state.progressFraction.coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                                color = MaterialTheme.colorScheme.primary
                            )
                            val metaLabel = if (state.sourceKind == ImageProcessor.ShrinkSourceKind.IMAGE) {
                                "${state.displayName}  •  Image"
                            } else {
                                "${state.displayName}  •  ${state.pageCount} page${if (state.pageCount == 1) "" else "s"}"
                            }
                            Text(
                                text = metaLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    is ShrinkPdfUiState.Completed -> {
                        val isPdfOutput = state.outputMimeType.equals("application/pdf", ignoreCase = true)
                        val savedPercent = if (state.originalBytes > 0L) {
                            (((state.originalBytes - state.compressedBytes).toDouble() / state.originalBytes.toDouble()) * 100.0)
                                .roundToInt()
                                .coerceIn(0, 99)
                        } else 0

                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = Color(0xFF00C853).copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, Color(0xFF00C853).copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = Color(0xFF00C853),
                                    modifier = Modifier.size(38.dp)
                                )
                                Text(
                                    text = if (isPdfOutput) "PDF Compressed Successfully!" else "Image Compressed Successfully!",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = formatFileBytes(state.originalBytes),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = "→",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF00C853)
                                    )
                                    Text(
                                        text = formatFileBytes(state.compressedBytes),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = Color(0xFF00C853)
                                    )
                                }
                                if (savedPercent > 0) {
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = Color(0xFF00C853)
                                    ) {
                                        val badgeSuffix = if (isPdfOutput) {
                                            "${state.pageCount} PAGE${if (state.pageCount == 1) "" else "S"}"
                                        } else {
                                            "JPEG IMAGE"
                                        }
                                        Text(
                                            text = "$savedPercent% SMALLER  •  $badgeSuffix",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = Color.White,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // Storage & Drive Status summary
                        Card(
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Description,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "Saved to Documents/Dasmo Scan/${state.outputFileName}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (state.uploadRequested) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (state.isUploadedToDrive) Icons.Default.CloudDone else Icons.Default.Sync,
                                            contentDescription = null,
                                            tint = if (state.isUploadedToDrive) Color(0xFF00C853) else Color(0xFFFF9800),
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = if (state.isUploadedToDrive) {
                                                "Uploaded to Google Drive (${state.driveFolderLabel})"
                                            } else {
                                                "Saved locally — background auto-retry queued for Drive"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (state.isUploadedToDrive) Color(0xFF00C853) else Color(0xFFFF9800)
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    try {
                                        val uri = FileProvider.getUriForFile(
                                            context,
                                            "${context.packageName}.provider",
                                            state.savedFile
                                        )
                                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                            type = state.outputMimeType
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            clipData = android.content.ClipData.newRawUri(state.outputFileName, uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        val chooserTitle = if (isPdfOutput) "Share Compressed PDF" else "Share Compressed Image"
                                        val chooser = Intent.createChooser(shareIntent, chooserTitle).apply {
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(chooser)
                                    } catch (e: Exception) {
                                        e.printStackTrace()
                                    }
                                },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("shrink_pdf_share_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Share,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (isPdfOutput) "Share PDF" else "Share Image", fontWeight = FontWeight.Bold)
                            }

                            Button(
                                onClick = {
                                    onReset()
                                    filePickerLauncher.launch(supportedMimeTypes)
                                },
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("shrink_pdf_another_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Shrink Another", fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    is ShrinkPdfUiState.Error -> {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(34.dp)
                                )
                                Text(
                                    text = state.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.Center,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                        Button(
                            onClick = {
                                onReset()
                                filePickerLauncher.launch(supportedMimeTypes)
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Pick Another File", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShrinkFeaturePill(text: String, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        modifier = modifier
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)
        )
    }
}

private fun formatFileBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 KB"
    val kb = bytes / 1024.0
    return if (kb >= 1024.0) {
        String.format(Locale.US, "%.2f MB", kb / 1024.0)
    } else {
        "${kb.roundToInt().coerceAtLeast(1)} KB"
    }
}
