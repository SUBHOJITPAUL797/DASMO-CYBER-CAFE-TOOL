package com.example.ui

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import coil.compose.rememberAsyncImagePainter
import com.example.data.CompressionPresetSpec
import com.example.data.LocalDocumentOcrParser
import com.example.data.MultiPageLayoutMode
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * Extracted confirmation dialog for scanned documents with live layout switching
 * and debounced live KB preview updates.
 */
@Composable
fun ConfirmDocumentDialog(
    doc: PendingDocument,
    defaultTargetSizeKb: Int,
    recentTargetSizesKb: List<Int>,
    customSizePresetsKb: List<Int>,
    nameBeforeType: Boolean,
    isUpdatingPreview: Boolean,
    onRefreshPreview: (layoutMode: MultiPageLayoutMode, targetSizeKb: Int, forceRefreshForKb: Boolean) -> Unit,
    onSaveCustomPreset: (Int) -> Unit,
    onUploadBackground: (personName: String, docType: String, format: UploadFormat, targetSizeKb: Int) -> Unit,
    onSyncDirectly: (personName: String, docType: String, format: UploadFormat, targetSizeKb: Int) -> Unit,
    onCancel: (format: UploadFormat) -> Unit
) {
    var tempPersonName by remember(doc.queueId) {
        mutableStateOf(
            if (doc.initialPersonName.equals("Unknown", ignoreCase = true)) "" else doc.initialPersonName
        )
    }
    var tempDocumentType by remember(doc.queueId) { mutableStateOf(doc.initialDocumentType) }
    var tempUploadFormat by remember(doc.queueId) { mutableStateOf(doc.initialFormat) }
    var tempTargetSize by remember(doc.queueId) {
        val initialKb = if (doc.previewTargetSizeKb > 0) doc.previewTargetSizeKb else defaultTargetSizeKb
        mutableStateOf(initialKb.toString())
    }
    var isPreviewExpanded by remember(doc.queueId) { mutableStateOf(false) }

    val presets = remember { LocalDocumentOcrParser.QUICK_DOCUMENT_CATEGORIES }
    val confirmPageCount = doc.pageFiles?.size ?: 0
    val latestLayoutMode by rememberUpdatedState(doc.layoutMode)

    // Live KB preview refresh (debounced) when user adjusts target KB for 1-page or multi-page documents
    LaunchedEffect(doc.queueId, tempTargetSize) {
        if (confirmPageCount < 1) return@LaunchedEffect
        val typedKb = tempTargetSize.toIntOrNull() ?: return@LaunchedEffect
        if (typedKb !in CompressionPresetSpec.MIN_PRESET_KB..CompressionPresetSpec.MAX_PRESET_KB) return@LaunchedEffect
        if (doc.previewTargetSizeKb > 0 && typedKb == doc.previewTargetSizeKb) return@LaunchedEffect
        delay(450L)
        onRefreshPreview(latestLayoutMode, typedKb, true)
    }

    AlertDialog(
        onDismissRequest = { onCancel(tempUploadFormat) },
        title = {
            Text(
                text = "Confirm Document Details",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            val configuration = LocalConfiguration.current
            val maxDialogHeight = (configuration.screenHeightDp * 0.62f).dp
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxDialogHeight)
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 4.dp)
            ) {
                Text(
                    text = "Dasmo AI analyzed the document content. Adjust the details to fit your governmental portal requirements.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                val compressedSizeKbLabel = remember(doc.compressedFile, doc.compressedFile.lastModified()) {
                    val kb = if (doc.compressedFile.exists()) doc.compressedFile.length() / 1024f else 0f
                    String.format(Locale.US, "%.1f KB", kb)
                }

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (isPreviewExpanded) 260.dp else 118.dp)
                        .clickable { isPreviewExpanded = !isPreviewExpanded }
                        .testTag("confirm_preview_card"),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                        Image(
                            painter = rememberAsyncImagePainter(model = doc.compressedFile),
                            contentDescription = "Analysis Preview",
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(6.dp)
                                .clip(RoundedCornerShape(8.dp)),
                            contentScale = if (isPreviewExpanded) ContentScale.Fit else ContentScale.Crop
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(10.dp)
                                .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = "Optimized: $compressedSizeKbLabel (${doc.pageFiles?.size ?: 1} pg)",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF00E676)
                            )
                        }
                        if (isUpdatingPreview) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = 0.45f)),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    strokeWidth = 3.dp,
                                    modifier = Modifier.size(30.dp)
                                )
                            }
                        }
                        if (!isPreviewExpanded && !isUpdatingPreview) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(10.dp)
                                    .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    "Tap to expand crop",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White
                                )
                            }
                        }
                    }
                }

                if (confirmPageCount >= 2) {
                    MultiPageLayoutPicker(
                        selectedMode = doc.layoutMode,
                        pageCount = confirmPageCount,
                        onSelectMode = { mode ->
                            val targetKb = tempTargetSize.toIntOrNull()
                                ?.coerceIn(CompressionPresetSpec.MIN_PRESET_KB, CompressionPresetSpec.MAX_PRESET_KB)
                                ?: defaultTargetSizeKb
                            onRefreshPreview(mode, targetKb, false)
                        },
                        title = "Sheet Layout ($confirmPageCount pages)",
                        enabled = !isUpdatingPreview,
                        tagPrefix = "confirm_layout"
                    )
                }

                OutlinedTextField(
                    value = tempPersonName,
                    onValueChange = { tempPersonName = it },
                    label = { Text("Person's Name") },
                    singleLine = true,
                    placeholder = { Text("e.g. Subhojit") },
                    trailingIcon = {
                        if (tempPersonName.isNotEmpty()) {
                            IconButton(onClick = { tempPersonName = "" }) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = "Clear Input",
                                    tint = Color.Gray,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clickable {
                                        tempPersonName = "Client_${System.currentTimeMillis() % 100000}"
                                    }
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f), RoundedCornerShape(12.dp))
                                    .padding(horizontal = 8.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    "Auto Name",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("confirm_person_name_input"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = MaterialTheme.colorScheme.onSurface,
                        unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
                        focusedLabelColor = MaterialTheme.colorScheme.primary,
                        unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        focusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unfocusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        cursorColor = MaterialTheme.colorScheme.primary
                    )
                )

                if (tempPersonName.trim().isEmpty()) {
                    Text(
                        text = "Blank will auto-generate: Client_xxxxx",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = Color(0xFFE65100),
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }

                OutlinedTextField(
                    value = tempDocumentType,
                    onValueChange = { tempDocumentType = it },
                    label = { Text("Document Type") },
                    singleLine = true,
                    placeholder = { Text("e.g. Aadhaar Card") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("confirm_doc_type_input"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = MaterialTheme.colorScheme.onSurface,
                        unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
                        focusedLabelColor = MaterialTheme.colorScheme.primary,
                        unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        focusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unfocusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        cursorColor = MaterialTheme.colorScheme.primary
                    )
                )

                Text(
                    text = "Upload Format",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { tempUploadFormat = UploadFormat.JPEG }
                            .padding(horizontal = 8.dp)
                            .testTag("confirm_format_jpeg")
                    ) {
                        RadioButton(
                            selected = tempUploadFormat == UploadFormat.JPEG,
                            onClick = { tempUploadFormat = UploadFormat.JPEG }
                        )
                        Text("JPEG", style = MaterialTheme.typography.bodySmall)
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { tempUploadFormat = UploadFormat.PDF }
                            .padding(horizontal = 8.dp)
                            .testTag("confirm_format_pdf")
                    ) {
                        RadioButton(
                            selected = tempUploadFormat == UploadFormat.PDF,
                            onClick = { tempUploadFormat = UploadFormat.PDF }
                        )
                        Text("PDF", style = MaterialTheme.typography.bodySmall)
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { tempUploadFormat = UploadFormat.BOTH }
                            .padding(horizontal = 8.dp)
                            .testTag("confirm_format_both")
                    ) {
                        RadioButton(
                            selected = tempUploadFormat == UploadFormat.BOTH,
                            onClick = { tempUploadFormat = UploadFormat.BOTH }
                        )
                        Text("Both", style = MaterialTheme.typography.bodySmall)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Target Output Size",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val displaySize = tempTargetSize.toIntOrNull() ?: defaultTargetSizeKb
                    Text(
                        text = "Limit: $displaySize KB",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                OutlinedTextField(
                    value = tempTargetSize,
                    onValueChange = { input ->
                        tempTargetSize = input.filter { it.isDigit() }.take(5)
                    },
                    label = { Text("Target Size (KB)") },
                    placeholder = { Text("e.g. 90") },
                    trailingIcon = {
                        Text(
                            "KB",
                            modifier = Modifier.padding(end = 12.dp),
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("confirm_target_kb_input"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = MaterialTheme.colorScheme.onSurface,
                        unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
                        focusedLabelColor = MaterialTheme.colorScheme.primary,
                        unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        focusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unfocusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        cursorColor = MaterialTheme.colorScheme.primary
                    )
                )

                LastUsedCompressSizeRow(
                    recentSizesKb = recentTargetSizesKb,
                    selectedKb = tempTargetSize.toIntOrNull(),
                    onSelectSize = { recentKb -> tempTargetSize = recentKb.toString() },
                    tagPrefix = "confirm_last_used"
                )

                TargetSizePresetChipGroup(
                    presetsKb = customSizePresetsKb,
                    selectedKb = tempTargetSize.toIntOrNull(),
                    onSelectPreset = { presetSize -> tempTargetSize = presetSize.toString() },
                    wrapRows = false,
                    tagPrefix = "confirm_preset"
                )

                val typedConfirmKb = tempTargetSize.toIntOrNull()
                if (typedConfirmKb != null &&
                    typedConfirmKb in CompressionPresetSpec.MIN_PRESET_KB..CompressionPresetSpec.MAX_PRESET_KB &&
                    typedConfirmKb !in customSizePresetsKb &&
                    customSizePresetsKb.size < CompressionPresetSpec.MAX_PRESET_COUNT
                ) {
                    TextButton(
                        onClick = { onSaveCustomPreset(typedConfirmKb) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("confirm_save_preset_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Save $typedConfirmKb KB to Presets", fontWeight = FontWeight.SemiBold)
                    }
                }

                Text(
                    text = "Quick Document Presets",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(presets.size) { index ->
                        val preset = presets[index]
                        val isSelected = tempDocumentType.equals(preset, ignoreCase = true)
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                            border = if (isSelected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clickable { tempDocumentType = preset }
                        ) {
                            Text(
                                text = preset,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            "PORTAL FILENAME PREVIEW",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        val displayPersonName = tempPersonName.trim().ifEmpty { "Client_xxxxx" }
                        val displayDocumentType = tempDocumentType.trim().ifEmpty { "Document" }
                        val displayBaseName = LocalDocumentOcrParser.buildLocalFileNameBase(
                            personName = displayPersonName,
                            documentType = displayDocumentType,
                            nameBeforeType = nameBeforeType
                        )
                        val fileExt = when (tempUploadFormat) {
                            UploadFormat.PDF -> ".pdf"
                            UploadFormat.JPEG -> ".jpeg"
                            UploadFormat.BOTH -> ".jpeg + .pdf"
                        }
                        val parsedSize = tempTargetSize.toIntOrNull()
                            ?.coerceIn(CompressionPresetSpec.MIN_PRESET_KB, CompressionPresetSpec.MAX_PRESET_KB)
                            ?: defaultTargetSizeKb
                        Text(
                            "$displayBaseName$fileExt (Max: $parsedSize KB)",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        },
        confirmButton = {
            val finalTargetSize = tempTargetSize.toIntOrNull()
                ?.coerceIn(CompressionPresetSpec.MIN_PRESET_KB, CompressionPresetSpec.MAX_PRESET_KB)
                ?: defaultTargetSizeKb
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = { onUploadBackground(tempPersonName, tempDocumentType, tempUploadFormat, finalTargetSize) },
                    enabled = !isUpdatingPreview,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF4CAF50)),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("confirm_upload_background_button")
                ) {
                    Text("Upload in Background", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = { onSyncDirectly(tempPersonName, tempDocumentType, tempUploadFormat, finalTargetSize) },
                    enabled = !isUpdatingPreview,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("confirm_sync_directly_button")
                ) {
                    Text("Sync Directly", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = { onCancel(tempUploadFormat) },
                modifier = Modifier.testTag("confirm_cancel_button")
            ) {
                Text("Cancel")
            }
        }
    )
}
