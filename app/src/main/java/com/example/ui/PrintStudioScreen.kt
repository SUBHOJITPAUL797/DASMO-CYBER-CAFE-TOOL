package com.example.ui

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.RotateLeft
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.FaceRetouchingNatural
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import coil.compose.rememberAsyncImagePainter
import com.example.R
import com.example.data.LocalDocumentOcrParser
import com.example.data.NormalizedCropRect
import com.example.data.PrintCardScalePreset
import com.example.data.PrintSheetEngine
import com.example.data.PrintSheetItem
import com.example.data.PrintSheetLayoutMode
import com.example.data.PrintStudioSpec
import com.example.findActivity
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID

data class PrintDriveTarget(
    val folderId: String?,
    val folderName: String
)

private sealed interface PrintImportTarget {
    data class Slot(val sheetId: String, val isBackSlot: Boolean) : PrintImportTarget
    data class BatchAppend(val preferredMode: PrintSheetLayoutMode) : PrintImportTarget
}

private sealed interface PrintStudioBusyState {
    data object Idle : PrintStudioBusyState
    data class Importing(val label: String) : PrintStudioBusyState
    data class BuildingPdf(val progress: Float, val label: String) : PrintStudioBusyState
    data object DetectingName : PrintStudioBusyState
}

private data class PrintSheetPreviewModal(
    val sheet: PrintSheetItem,
    val previewBitmap: Bitmap?,
    val protectedPortraitCount: Int,
    val isLoading: Boolean
)

private data class PrintCropEditorModal(
    val sheetId: String,
    val isBackSlot: Boolean,
    val imagePath: String,
    val previewBitmap: Bitmap?,
    val cropRect: NormalizedCropRect = NormalizedCropRect(),
    val rotationDegrees: Int = 0,
    val isSaving: Boolean = false
)

private data class PrintExportBanner(
    val message: String,
    val isSuccess: Boolean,
    val isCloudSynced: Boolean,
    val savedFile: File?,
    val pageCount: Int
)

private val PrintSheetsSaver: Saver<List<PrintSheetItem>, String> = Saver(
    save = { items ->
        val arr = org.json.JSONArray()
        items.forEach { item ->
            val obj = org.json.JSONObject().apply {
                put("id", item.id)
                put("label", item.label)
                put("mode", item.layoutMode.name)
                if (item.frontImagePath != null) put("front", item.frontImagePath)
                if (item.backImagePath != null) put("back", item.backImagePath)
            }
            arr.put(obj)
        }
        arr.toString()
    },
    restore = { json ->
        try {
            val arr = org.json.JSONArray(json)
            val list = ArrayList<PrintSheetItem>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val modeName = obj.optString("mode", PrintSheetLayoutMode.ID_CARD_FRONT_BACK.name)
                val mode = PrintSheetLayoutMode.entries.find { it.name == modeName }
                    ?: PrintSheetLayoutMode.ID_CARD_FRONT_BACK
                val front = obj.optString("front").takeIf { it.isNotBlank() && File(it).exists() }
                val back = obj.optString("back").takeIf { it.isNotBlank() && File(it).exists() }
                list.add(
                    PrintSheetItem(
                        id = obj.optString("id").ifBlank { "sheet_${UUID.randomUUID()}" },
                        label = obj.optString("label").ifBlank { "Sheet ${i + 1}" },
                        layoutMode = mode,
                        frontImagePath = front,
                        backImagePath = back
                    )
                )
            }
            list.ifEmpty {
                listOf(
                    PrintSheetItem(
                        id = "sheet_${UUID.randomUUID()}",
                        label = "Sheet 1",
                        layoutMode = PrintSheetLayoutMode.ID_CARD_FRONT_BACK
                    )
                )
            }
        } catch (_: Exception) {
            listOf(
                PrintSheetItem(
                    id = "sheet_${UUID.randomUUID()}",
                    label = "Sheet 1",
                    layoutMode = PrintSheetLayoutMode.ID_CARD_FRONT_BACK
                )
            )
        }
    }
)

private val PrintImportTargetSaver: Saver<PrintImportTarget, String> = Saver(
    save = { target ->
        when (target) {
            is PrintImportTarget.Slot -> org.json.JSONObject().apply {
                put("type", "slot")
                put("sheetId", target.sheetId)
                put("isBack", target.isBackSlot)
            }.toString()
            is PrintImportTarget.BatchAppend -> org.json.JSONObject().apply {
                put("type", "batch")
                put("mode", target.preferredMode.name)
            }.toString()
        }
    },
    restore = { json ->
        try {
            val obj = org.json.JSONObject(json)
            if (obj.optString("type") == "slot") {
                PrintImportTarget.Slot(
                    sheetId = obj.optString("sheetId"),
                    isBackSlot = obj.optBoolean("isBack", false)
                )
            } else {
                val modeName = obj.optString("mode", PrintSheetLayoutMode.ID_CARD_FRONT_BACK.name)
                val mode = PrintSheetLayoutMode.entries.find { it.name == modeName }
                    ?: PrintSheetLayoutMode.ID_CARD_FRONT_BACK
                PrintImportTarget.BatchAppend(mode)
            }
        } catch (_: Exception) {
            PrintImportTarget.BatchAppend(PrintSheetLayoutMode.ID_CARD_FRONT_BACK)
        }
    }
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PrintStudioScreen(
    onBack: () -> Unit,
    googleEmail: String? = null,
    isPcMode: Boolean = false,
    isDestinationConnected: Boolean = !googleEmail.isNullOrBlank(),
    driveTarget: PrintDriveTarget = PrintDriveTarget(null, "My Drive"),
    isCustomDriveFolder: Boolean = false,
    onResetDriveFolderToDefault: () -> Unit = {},
    onChooseDriveFolder: () -> Unit = {},
    onSaveAndUploadPrintPdf: (
        tempPdfFile: File,
        jobTitle: String,
        pageCount: Int,
        uploadToDrive: Boolean,
        onResult: (success: Boolean, message: String, uploadedToCloud: Boolean, savedFile: File?) -> Unit
    ) -> Unit = { tempFile, _, _, _, onResult ->
        onResult(true, "Saved ${tempFile.name}", false, tempFile)
    }
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sessionCacheDir = remember {
        File(context.cacheDir, "print_studio_session").apply { mkdirs() }
    }

    var sheets by rememberSaveable(stateSaver = PrintSheetsSaver) {
        mutableStateOf(
            listOf(
                PrintSheetItem(
                    id = "sheet_${UUID.randomUUID()}",
                    label = "Sheet 1",
                    layoutMode = PrintSheetLayoutMode.ID_CARD_FRONT_BACK
                )
            )
        )
    }
    var cardScalePreset by rememberSaveable { mutableStateOf(PrintCardScalePreset.LARGE_CLEAR) }
    var enhanceEnabled by rememberSaveable { mutableStateOf(true) }
    var protectPhotoRegion by rememberSaveable { mutableStateOf(true) }
    var useGoogleScannerFilter by rememberSaveable { mutableStateOf(false) }
    var drawCardBorder by rememberSaveable { mutableStateOf(true) }
    var jobTitleInput by rememberSaveable { mutableStateOf("") }

    var pendingImportTarget by rememberSaveable(stateSaver = PrintImportTargetSaver) {
        mutableStateOf<PrintImportTarget>(PrintImportTarget.BatchAppend(PrintSheetLayoutMode.ID_CARD_FRONT_BACK))
    }
    var busyState by remember { mutableStateOf<PrintStudioBusyState>(PrintStudioBusyState.Idle) }
    var sheetPreviewModal by remember { mutableStateOf<PrintSheetPreviewModal?>(null) }
    var cropEditorModal by remember { mutableStateOf<PrintCropEditorModal?>(null) }
    var exportBanner by remember { mutableStateOf<PrintExportBanner?>(null) }

    val isBusy = busyState != PrintStudioBusyState.Idle
    val readyPageCount = remember(sheets) { sheets.count { it.hasAnyImage() } }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val active = sheets.flatMap { listOfNotNull(it.frontImagePath, it.backImagePath) }.toSet()
            PrintSheetEngine.cleanupStalePrintCache(sessionCacheDir, active)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            try {
                sheetPreviewModal?.previewBitmap?.let { if (!it.isRecycled) it.recycle() }
                cropEditorModal?.previewBitmap?.let { if (!it.isRecycled) it.recycle() }
            } catch (_: Exception) {}
        }
    }

    BackHandler {
        when {
            cropEditorModal != null -> {
                cropEditorModal?.previewBitmap?.let { if (!it.isRecycled) it.recycle() }
                cropEditorModal = null
            }
            sheetPreviewModal != null -> {
                sheetPreviewModal?.previewBitmap?.let { if (!it.isRecycled) it.recycle() }
                sheetPreviewModal = null
            }
            !isBusy -> onBack()
        }
    }

    fun applyImportedFiles(newPaths: List<String>, target: PrintImportTarget) {
        if (newPaths.isEmpty()) return
        exportBanner = null
        sheets = when (target) {
            is PrintImportTarget.Slot -> {
                val updated = sheets.map { sheet ->
                    if (sheet.id != target.sheetId) {
                        sheet
                    } else if (target.isBackSlot) {
                        sheet.copy(backImagePath = newPaths.first())
                    } else {
                        sheet.copy(frontImagePath = newPaths.first())
                    }
                }
                if (newPaths.size > 1) {
                    PrintStudioSpec.assignImagesToSheets(
                        existingSheets = updated,
                        newImagePaths = newPaths.drop(1),
                        preferredMode = PrintSheetLayoutMode.ID_CARD_FRONT_BACK,
                        idGenerator = { "sheet_${UUID.randomUUID()}" }
                    )
                } else {
                    updated
                }
            }
            is PrintImportTarget.BatchAppend -> {
                PrintStudioSpec.assignImagesToSheets(
                    existingSheets = sheets,
                    newImagePaths = newPaths,
                    preferredMode = target.preferredMode,
                    idGenerator = { "sheet_${UUID.randomUUID()}" }
                )
            }
        }
    }

    val googleScannerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
        val pages = scanResult?.pages.orEmpty()
        if (pages.isEmpty()) return@rememberLauncherForActivityResult

        val activeTarget = pendingImportTarget
        busyState = PrintStudioBusyState.Importing("Importing ${pages.size} cropped page${if (pages.size == 1) "" else "s"}...")
        scope.launch {
            val savedPaths = withContext(Dispatchers.IO) {
                pages.mapNotNull { page ->
                    PrintSheetEngine.copyScannerImageToPrintTempFile(
                        context = context,
                        uri = page.imageUri,
                        cacheSubDir = sessionCacheDir
                    )?.absolutePath
                }
            }
            busyState = PrintStudioBusyState.Idle
            if (savedPaths.isNotEmpty()) {
                applyImportedFiles(savedPaths, activeTarget)
            } else {
                Toast.makeText(context, "Could not import scanned pages.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val singlePhotoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val activeTarget = pendingImportTarget
        busyState = PrintStudioBusyState.Importing("Auto-trimming & preparing image...")
        scope.launch {
            val savedPath = withContext(Dispatchers.IO) {
                PrintSheetEngine.importUriToPrintTempFile(
                    context = context,
                    uri = uri,
                    cacheSubDir = sessionCacheDir,
                    autoTrimMargins = true
                )?.absolutePath
            }
            busyState = PrintStudioBusyState.Idle
            if (savedPath != null) {
                applyImportedFiles(listOf(savedPath), activeTarget)
            } else {
                Toast.makeText(context, "Could not open selected image.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val multiPhotoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(20)
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val activeTarget = pendingImportTarget
        busyState = PrintStudioBusyState.Importing("Auto-trimming ${uris.size} gallery image${if (uris.size == 1) "" else "s"}...")
        scope.launch {
            val savedPaths = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    PrintSheetEngine.importUriToPrintTempFile(
                        context = context,
                        uri = uri,
                        cacheSubDir = sessionCacheDir,
                        autoTrimMargins = true
                    )?.absolutePath
                }
            }
            busyState = PrintStudioBusyState.Idle
            if (savedPaths.isNotEmpty()) {
                applyImportedFiles(savedPaths, activeTarget)
            } else {
                Toast.makeText(context, "Could not decode selected gallery images.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val filesAndPdfPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val activeTarget = pendingImportTarget
        busyState = PrintStudioBusyState.Importing("Importing & auto-cropping ${uris.size} file${if (uris.size == 1) "" else "s"}...")
        scope.launch {
            val savedPaths = withContext(Dispatchers.IO) {
                uris.flatMap { uri ->
                    PrintSheetEngine.importUriToPrintTempFiles(
                        context = context,
                        uri = uri,
                        cacheSubDir = sessionCacheDir,
                        autoTrimMargins = true
                    ).map { it.absolutePath }
                }
            }
            busyState = PrintStudioBusyState.Idle
            if (savedPaths.isNotEmpty()) {
                applyImportedFiles(savedPaths, activeTarget)
            } else {
                Toast.makeText(context, "Could not decode selected file(s).", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun launchGoogleAutoCropScanner(target: PrintImportTarget, pageLimit: Int) {
        if (isBusy) return
        val activity = context.findActivity()
        if (activity == null) {
            Toast.makeText(context, "Unable to open scanner from current screen.", Toast.LENGTH_SHORT).show()
            return
        }
        pendingImportTarget = target
        val scannerMode = if (useGoogleScannerFilter) {
            GmsDocumentScannerOptions.SCANNER_MODE_FULL
        } else {
            // Keep raw un-bleached colors from Google's perspective cropper so Photo-Safe Enhance preserves faces
            GmsDocumentScannerOptions.SCANNER_MODE_BASE
        }
        val options = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(pageLimit.coerceIn(1, 20))
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .setScannerMode(scannerMode)
            .build()

        GmsDocumentScanning.getClient(options)
            .getStartScanIntent(activity)
            .addOnSuccessListener { sender ->
                googleScannerLauncher.launch(IntentSenderRequest.Builder(sender).build())
            }
            .addOnFailureListener { err ->
                Toast.makeText(
                    context,
                    "Scanner unavailable (${err.localizedMessage ?: "error"}) — use Gallery Pick or Files.",
                    Toast.LENGTH_LONG
                ).show()
            }
    }

    fun openGalleryMultiPick(target: PrintImportTarget, singleOnly: Boolean = false) {
        if (isBusy) return
        pendingImportTarget = target
        val req = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        if (singleOnly) {
            singlePhotoPickerLauncher.launch(req)
        } else {
            multiPhotoPickerLauncher.launch(req)
        }
    }

    fun openFilesAndPdfPicker(target: PrintImportTarget) {
        if (isBusy) return
        pendingImportTarget = target
        filesAndPdfPickerLauncher.launch(arrayOf("image/*", "application/pdf"))
    }

    fun pasteImageFromClipboard(target: PrintImportTarget) {
        if (isBusy) return
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = cm?.primaryClip
        if (clip == null || clip.itemCount == 0) {
            Toast.makeText(context, "Clipboard is empty — copy an image first.", Toast.LENGTH_SHORT).show()
            return
        }
        val uris = (0 until clip.itemCount).mapNotNull { i -> clip.getItemAt(i).uri }
        if (uris.isEmpty()) {
            Toast.makeText(context, "No image found in clipboard. Use Gallery Pick or Files.", Toast.LENGTH_SHORT).show()
            return
        }
        busyState = PrintStudioBusyState.Importing("Pasting & auto-cropping image...")
        scope.launch {
            val savedPaths = withContext(Dispatchers.IO) {
                uris.flatMap { uri ->
                    PrintSheetEngine.importUriToPrintTempFiles(
                        context = context,
                        uri = uri,
                        cacheSubDir = sessionCacheDir,
                        autoTrimMargins = true
                    ).map { it.absolutePath }
                }
            }
            busyState = PrintStudioBusyState.Idle
            if (savedPaths.isNotEmpty()) {
                applyImportedFiles(savedPaths, target)
            } else {
                Toast.makeText(context, "Could not read image from clipboard URI.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun quickRotateSlot90(sheetId: String, isBackSlot: Boolean, imagePath: String) {
        if (isBusy) return
        busyState = PrintStudioBusyState.Importing("Rotating card 90°...")
        scope.launch {
            val rotatedFile = PrintSheetEngine.rotateImageFile90(
                sourcePath = imagePath,
                cacheSubDir = sessionCacheDir,
                clockwise = true
            )
            busyState = PrintStudioBusyState.Idle
            if (rotatedFile != null) {
                sheets = sheets.map { item ->
                    if (item.id != sheetId) item
                    else if (isBackSlot) item.copy(backImagePath = rotatedFile.absolutePath)
                    else item.copy(frontImagePath = rotatedFile.absolutePath)
                }
            } else {
                Toast.makeText(context, "Rotate failed.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun openCropEditor(sheetId: String, isBackSlot: Boolean, imagePath: String) {
        if (isBusy) return
        scope.launch {
            val preview = withContext(Dispatchers.IO) {
                PrintSheetEngine.decodePrintBitmapFromFile(imagePath, 1400)
            }
            if (preview == null) {
                Toast.makeText(context, "Could not open image for cropping.", Toast.LENGTH_SHORT).show()
                return@launch
            }
            cropEditorModal = PrintCropEditorModal(
                sheetId = sheetId,
                isBackSlot = isBackSlot,
                imagePath = imagePath,
                previewBitmap = preview
            )
        }
    }

    fun openSheetPreview(sheet: PrintSheetItem) {
        if (!sheet.hasAnyImage() || isBusy) return
        sheetPreviewModal?.previewBitmap?.let { if (!it.isRecycled) it.recycle() }
        sheetPreviewModal = PrintSheetPreviewModal(
            sheet = sheet,
            previewBitmap = null,
            protectedPortraitCount = 0,
            isLoading = true
        )
        scope.launch {
            val rendered = PrintSheetEngine.renderPrintSheetBitmap(
                sheet = sheet,
                targetWidth = PrintStudioSpec.A4_PREVIEW_WIDTH_PX,
                targetHeight = PrintStudioSpec.A4_PREVIEW_HEIGHT_PX,
                cardScalePreset = cardScalePreset,
                enhanceEnabled = enhanceEnabled,
                protectPhotoRegion = protectPhotoRegion,
                drawCardBorder = drawCardBorder
            )
            sheetPreviewModal = PrintSheetPreviewModal(
                sheet = sheet,
                previewBitmap = rendered.bitmap,
                protectedPortraitCount = rendered.protectedPortraitCount,
                isLoading = false
            )
        }
    }

    fun runOcrAutoJobName() {
        val firstPath = sheets.firstNotNullOfOrNull { it.frontImagePath ?: it.backImagePath }
        if (firstPath.isNullOrBlank()) {
            Toast.makeText(context, "Add an ID card or page first to auto-detect name.", Toast.LENGTH_SHORT).show()
            return
        }
        busyState = PrintStudioBusyState.DetectingName
        scope.launch {
            val suggested = withContext(Dispatchers.IO) {
                val bmp = PrintSheetEngine.decodePrintBitmapFromFile(firstPath, 1600) ?: return@withContext null
                val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                try {
                    val result = recognizer.process(InputImage.fromBitmap(bmp, 0)).await()
                    val parsed = LocalDocumentOcrParser.extractDetails(result.text)
                    val cleanName = LocalDocumentOcrParser.sanitizeFileNameToken(parsed.personName)
                    val cleanType = LocalDocumentOcrParser.sanitizeFileNameToken(parsed.documentType)
                    listOf(cleanName, cleanType)
                        .filter { it.isNotBlank() && !it.equals("Unknown", ignoreCase = true) }
                        .joinToString("_")
                        .ifBlank { null }
                } catch (_: Exception) {
                    null
                } finally {
                    try { recognizer.close() } catch (_: Exception) {}
                    if (!bmp.isRecycled) bmp.recycle()
                }
            }
            busyState = PrintStudioBusyState.Idle
            if (!suggested.isNullOrBlank()) {
                jobTitleInput = suggested
                Toast.makeText(context, "Detected: $suggested", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "No readable text found — enter a name manually.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun buildAndExportPrintPdf(uploadToDrive: Boolean) {
        if (isBusy || readyPageCount == 0) return
        exportBanner = null
        scope.launch {
            busyState = PrintStudioBusyState.BuildingPdf(0.05f, "Preparing print sheets...")
            val tempPdf = File(sessionCacheDir, "print_out_${System.currentTimeMillis()}.pdf")
            val buildResult = PrintSheetEngine.buildPrintReadyA4Pdf(
                sheets = sheets,
                outputFile = tempPdf,
                cardScalePreset = cardScalePreset,
                enhanceEnabled = enhanceEnabled,
                protectPhotoRegion = protectPhotoRegion,
                drawCardBorder = drawCardBorder,
                onProgress = { progress, status ->
                    busyState = PrintStudioBusyState.BuildingPdf(progress, status)
                }
            )
            if (buildResult == null) {
                busyState = PrintStudioBusyState.Idle
                Toast.makeText(context, "Failed to build print PDF.", Toast.LENGTH_LONG).show()
                return@launch
            }

            busyState = PrintStudioBusyState.BuildingPdf(
                0.96f,
                if (uploadToDrive) "Uploading to ${driveTarget.folderName}..." else "Saving Print PDF..."
            )
            onSaveAndUploadPrintPdf(
                buildResult.outputFile,
                jobTitleInput,
                buildResult.pageCount,
                uploadToDrive
            ) { success, message, cloudSynced, savedFile ->
                busyState = PrintStudioBusyState.Idle
                exportBanner = PrintExportBanner(
                    message = message,
                    isSuccess = success,
                    isCloudSynced = cloudSynced,
                    savedFile = savedFile,
                    pageCount = buildResult.pageCount
                )
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
        }
    }

    // 1. Live Full A4 Sheet Preview Modal
    val activePreviewModal = sheetPreviewModal
    if (activePreviewModal != null) {
        Dialog(
            onDismissRequest = {
                activePreviewModal.previewBitmap?.let { if (!it.isRecycled) it.recycle() }
                sheetPreviewModal = null
            },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 20.dp)
                    .widthIn(max = 560.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${activePreviewModal.sheet.label} • A4 Print Preview",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = buildString {
                                    append(activePreviewModal.sheet.layoutMode.title)
                                    if (enhanceEnabled && protectPhotoRegion && activePreviewModal.protectedPortraitCount > 0) {
                                        append(" • ${activePreviewModal.protectedPortraitCount} photo protected")
                                    }
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        IconButton(
                            onClick = {
                                activePreviewModal.previewBitmap?.let { if (!it.isRecycled) it.recycle() }
                                sheetPreviewModal = null
                            },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Close Preview")
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(210f / 297f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        val bmp = activePreviewModal.previewBitmap
                        if (activePreviewModal.isLoading || bmp == null) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(32.dp))
                                Text(
                                    text = "Rendering A4 & protecting portraits...",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.DarkGray
                                )
                            }
                        } else {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "A4 Print Preview",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }

                    Button(
                        onClick = {
                            activePreviewModal.previewBitmap?.let { if (!it.isRecycled) it.recycle() }
                            sheetPreviewModal = null
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Text("Done", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    // 2. Interactive Crop & 90-Degree Rotate Editor Modal
    val activeCropModal = cropEditorModal
    if (activeCropModal != null) {
        PrintCropRotateDialog(
            state = activeCropModal,
            onDismiss = {
                if (!activeCropModal.isSaving) {
                    activeCropModal.previewBitmap?.let { if (!it.isRecycled) it.recycle() }
                    cropEditorModal = null
                }
            },
            onAutoTrim = {
                scope.launch {
                    val bmp = activeCropModal.previewBitmap ?: return@launch
                    val detected = withContext(Dispatchers.Default) {
                        PrintSheetEngine.detectUniformBorderCropNorm(bmp)
                    }
                    cropEditorModal = activeCropModal.copy(cropRect = detected)
                    val msg = if (detected.isFullImage()) {
                        "Edges already clean"
                    } else {
                        "Detected & trimmed outer margin"
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            },
            onUpdateCrop = { updatedRect ->
                cropEditorModal = activeCropModal.copy(cropRect = updatedRect)
            },
            onRotate90 = { clockwise ->
                scope.launch {
                    cropEditorModal = activeCropModal.copy(isSaving = true)
                    val rotatedFile = PrintSheetEngine.rotateImageFile90(
                        sourcePath = activeCropModal.imagePath,
                        cacheSubDir = sessionCacheDir,
                        clockwise = clockwise
                    )
                    if (rotatedFile != null) {
                        val freshPreview = withContext(Dispatchers.IO) {
                            PrintSheetEngine.decodePrintBitmapFromFile(rotatedFile.absolutePath, 1400)
                        }
                        activeCropModal.previewBitmap?.let { if (!it.isRecycled) it.recycle() }
                        sheets = sheets.map { sheet ->
                            if (sheet.id != activeCropModal.sheetId) sheet
                            else if (activeCropModal.isBackSlot) sheet.copy(backImagePath = rotatedFile.absolutePath)
                            else sheet.copy(frontImagePath = rotatedFile.absolutePath)
                        }
                        cropEditorModal = activeCropModal.copy(
                            imagePath = rotatedFile.absolutePath,
                            previewBitmap = freshPreview,
                            cropRect = NormalizedCropRect(),
                            isSaving = false
                        )
                    } else {
                        cropEditorModal = activeCropModal.copy(isSaving = false)
                        Toast.makeText(context, "Rotation failed.", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onApplyCrop = {
                scope.launch {
                    cropEditorModal = activeCropModal.copy(isSaving = true)
                    val editedFile = PrintSheetEngine.cropAndRotateImageFile(
                        sourcePath = activeCropModal.imagePath,
                        cacheSubDir = sessionCacheDir,
                        cropRect = activeCropModal.cropRect,
                        rotationDegrees = 0
                    )
                    if (editedFile != null) {
                        sheets = sheets.map { sheet ->
                            if (sheet.id != activeCropModal.sheetId) sheet
                            else if (activeCropModal.isBackSlot) sheet.copy(backImagePath = editedFile.absolutePath)
                            else sheet.copy(frontImagePath = editedFile.absolutePath)
                        }
                        activeCropModal.previewBitmap?.let { if (!it.isRecycled) it.recycle() }
                        cropEditorModal = null
                    } else {
                        cropEditorModal = activeCropModal.copy(isSaving = false)
                        Toast.makeText(context, "Could not apply crop.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                navigationIcon = {
                    IconButton(
                        onClick = { if (!isBusy) onBack() },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("print_studio_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back to Dashboard"
                        )
                    }
                },
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.print_studio_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "300 DPI Crisp A4 • Photo-Safe Enhance",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                },
                actions = {
                    if (readyPageCount > 0 || sheets.size > 1) {
                        TextButton(
                            onClick = {
                                exportBanner = null
                                jobTitleInput = ""
                                sheets = listOf(
                                    PrintSheetItem(
                                        id = "sheet_${UUID.randomUUID()}",
                                        label = "Sheet 1",
                                        layoutMode = PrintSheetLayoutMode.ID_CARD_FRONT_BACK
                                    )
                                )
                            },
                            enabled = !isBusy,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("print_clear_workspace_button")
                        ) {
                            Text("Clear", fontWeight = FontWeight.Bold)
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.padding(end = 12.dp)
                    ) {
                        Text(
                            text = "$readyPageCount A4 Page${if (readyPageCount == 1) "" else "s"}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .background(MaterialTheme.colorScheme.background)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 12.dp)
                .navigationBarsPadding()
                .imePadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Dedicated Print Drive Folder Bar
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.FolderOpen,
                            contentDescription = "Print Drive Folder",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isPcMode) "PC Local Print Folder" else "PC Print Drive Folder",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = driveTarget.folderName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!isDestinationConnected) {
                            Text(
                                text = if (isPcMode) {
                                    "Pair PC Server in Sync tab to send directly"
                                } else {
                                    "Sign in on Home to upload directly to PC Drive"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    if (isCustomDriveFolder) {
                        TextButton(
                            onClick = onResetDriveFolderToDefault,
                            enabled = !isBusy,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Text("Reset", fontWeight = FontWeight.SemiBold)
                        }
                    }
                    FilledActionPill(
                        label = "Change",
                        enabled = !isBusy,
                        onClick = onChooseDriveFolder,
                        testTag = "print_choose_folder_button"
                    )
                }
            }

            // 2. Rush-Hour Fast Add Card (Google Auto-Crop + Quick Gallery Multi-Pick)
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Add Customer Cards or Pages",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = "Zero KB loss • Auto-crops & fills open slots cleanly",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                launchGoogleAutoCropScanner(
                                    target = PrintImportTarget.BatchAppend(PrintSheetLayoutMode.ID_CARD_FRONT_BACK),
                                    pageLimit = 12
                                )
                            },
                            enabled = !isBusy,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 50.dp)
                                .testTag("print_google_autocrop_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DocumentScanner,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Google Auto-Crop",
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        OutlinedButton(
                            onClick = {
                                openGalleryMultiPick(
                                    target = PrintImportTarget.BatchAppend(PrintSheetLayoutMode.ID_CARD_FRONT_BACK)
                                )
                            },
                            enabled = !isBusy,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 50.dp)
                                .testTag("print_gallery_multipick_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.PhotoLibrary,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Gallery Pick",
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                openFilesAndPdfPicker(
                                    target = PrintImportTarget.BatchAppend(PrintSheetLayoutMode.ID_CARD_FRONT_BACK)
                                )
                            },
                            enabled = !isBusy,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("print_files_pdf_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.FileOpen,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Files / PDF",
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        OutlinedButton(
                            onClick = {
                                pasteImageFromClipboard(
                                    target = PrintImportTarget.BatchAppend(PrintSheetLayoutMode.ID_CARD_FRONT_BACK)
                                )
                            },
                            enabled = !isBusy,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("print_paste_clipboard_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentPaste,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Paste Image",
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // Card Scale & Photo-Safe Enhancement Controls
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "ID Card Print Size on A4",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            PrintCardScalePreset.entries.forEach { preset ->
                                FilterChip(
                                    selected = cardScalePreset == preset,
                                    onClick = { cardScalePreset = preset },
                                    label = {
                                        Text(
                                            text = preset.title,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1
                                        )
                                    },
                                    enabled = !isBusy,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("print_scale_${preset.name.lowercase()}")
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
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
                                    text = "Crisp Print Enhance",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Brightens paper & sharpens dark text",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = enhanceEnabled,
                            onCheckedChange = { enhanceEnabled = it },
                            enabled = !isBusy,
                            modifier = Modifier.testTag("print_enhance_switch")
                        )
                    }

                    AnimatedVisibility(visible = enhanceEnabled) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.FaceRetouchingNatural,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column {
                                    Text(
                                        text = "Protect ID Face / Photo",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Keeps user photo natural — never bleached or blurry",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Switch(
                                checked = protectPhotoRegion,
                                onCheckedChange = { protectPhotoRegion = it },
                                enabled = !isBusy,
                                modifier = Modifier.testTag("print_protect_photo_switch")
                            )
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilterChip(
                            selected = drawCardBorder,
                            onClick = { drawCardBorder = !drawCardBorder },
                            label = { Text("Card Cut Border") },
                            enabled = !isBusy
                        )
                        FilterChip(
                            selected = useGoogleScannerFilter,
                            onClick = { useGoogleScannerFilter = !useGoogleScannerFilter },
                            label = { Text("Google Filter UI") },
                            enabled = !isBusy
                        )
                    }
                }
            }

            // Busy Progress Card
            if (busyState !is PrintStudioBusyState.Idle) {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val label = when (val s = busyState) {
                            is PrintStudioBusyState.Importing -> s.label
                            is PrintStudioBusyState.BuildingPdf -> s.label
                            PrintStudioBusyState.DetectingName -> "Reading document text (Local OCR)..."
                            PrintStudioBusyState.Idle -> ""
                        }
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        when (val s = busyState) {
                            is PrintStudioBusyState.BuildingPdf -> {
                                LinearProgressIndicator(
                                    progress = { s.progress.coerceIn(0f, 1f) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                )
                            }
                            else -> {
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                )
                            }
                        }
                    }
                }
            }

            // 3. Multi-Page A4 Sheet Cards
            sheets.forEachIndexed { index, sheet ->
                PrintSheetBuilderCard(
                    sheet = sheet,
                    index = index,
                    isBusy = isBusy,
                    onChangeLayoutMode = { newMode ->
                        sheets = sheets.map { item ->
                            if (item.id != sheet.id) item
                            else {
                                // Preserve Front image; if Front is empty and Back exists when switching to single/full, promote Back
                                val promotedFront = item.frontImagePath ?: item.backImagePath
                                if (newMode == PrintSheetLayoutMode.ID_CARD_FRONT_BACK) {
                                    item.copy(layoutMode = newMode)
                                } else {
                                    item.copy(
                                        layoutMode = newMode,
                                        frontImagePath = promotedFront
                                    )
                                }
                            }
                        }
                    },
                    onPickSlotGallery = { isBack ->
                        openGalleryMultiPick(
                            target = PrintImportTarget.Slot(sheet.id, isBack),
                            singleOnly = true
                        )
                    },
                    onScanSlotGoogle = { isBack ->
                        launchGoogleAutoCropScanner(
                            target = PrintImportTarget.Slot(sheet.id, isBack),
                            pageLimit = if (!isBack && sheet.layoutMode == PrintSheetLayoutMode.ID_CARD_FRONT_BACK) 2 else 1
                        )
                    },
                    onOpenCropRotate = { isBack, path ->
                        openCropEditor(sheet.id, isBack, path)
                    },
                    onQuickRotate90 = { isBack, path ->
                        quickRotateSlot90(sheet.id, isBack, path)
                    },
                    onClearSlot = { isBack ->
                        sheets = sheets.map { item ->
                            if (item.id != sheet.id) item
                            else if (isBack) item.copy(backImagePath = null)
                            else item.copy(frontImagePath = null)
                        }
                    },
                    onSwapFrontBack = {
                        sheets = sheets.map { item ->
                            if (item.id != sheet.id) item
                            else item.copy(
                                frontImagePath = item.backImagePath,
                                backImagePath = item.frontImagePath
                            )
                        }
                    },
                    onDuplicateSheet = if (sheet.hasAnyImage()) {
                        {
                            val mutable = sheets.toMutableList()
                            val duplicate = sheet.copy(
                                id = "sheet_${UUID.randomUUID()}",
                                label = "Sheet ${sheets.size + 1}"
                            )
                            mutable.add(index + 1, duplicate)
                            sheets = PrintStudioSpec.renumberSheetLabels(mutable)
                            Toast.makeText(context, "Duplicated copy of ${sheet.label}", Toast.LENGTH_SHORT).show()
                        }
                    } else null,
                    onPreviewSheet = { openSheetPreview(sheet) },
                    onMoveUp = if (index > 0) {
                        {
                            val mutable = sheets.toMutableList()
                            val moved = mutable.removeAt(index)
                            mutable.add(index - 1, moved)
                            sheets = PrintStudioSpec.renumberSheetLabels(mutable)
                        }
                    } else null,
                    onMoveDown = if (index < sheets.lastIndex) {
                        {
                            val mutable = sheets.toMutableList()
                            val moved = mutable.removeAt(index)
                            mutable.add(index + 1, moved)
                            sheets = PrintStudioSpec.renumberSheetLabels(mutable)
                        }
                    } else null,
                    onDeleteSheet = if (sheets.size > 1) {
                        {
                            val remaining = sheets.filterNot { it.id == sheet.id }
                            sheets = PrintStudioSpec.renumberSheetLabels(remaining)
                        }
                    } else null
                )
            }

            // 4. Quick "+ Add Sheet" Row
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "+ Add Another A4 Page to This PDF",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PrintSheetLayoutMode.entries.forEach { mode ->
                            OutlinedButton(
                                onClick = {
                                    val nextNum = sheets.size + 1
                                    sheets = sheets + PrintSheetItem(
                                        id = "sheet_${UUID.randomUUID()}",
                                        label = "Sheet $nextNum",
                                        layoutMode = mode
                                    )
                                },
                                enabled = !isBusy,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("print_add_sheet_${mode.name.lowercase()}")
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = mode.shortLabel,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // 5. Filename & Build Print PDF Card
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Print PDF Name & Export",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.ExtraBold
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = jobTitleInput,
                            onValueChange = { jobTitleInput = it },
                            label = { Text("Customer / Job Name (optional)") },
                            placeholder = { Text("e.g. Subhojit_Aadhaar_Voter") },
                            singleLine = true,
                            enabled = !isBusy,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("print_job_name_input")
                        )
                        OutlinedButton(
                            onClick = { runOcrAutoJobName() },
                            enabled = !isBusy && readyPageCount > 0,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
                            modifier = Modifier
                                .heightIn(min = 52.dp)
                                .testTag("print_ocr_name_button")
                        ) {
                            Icon(Icons.Default.AutoAwesome, contentDescription = "Auto Detect Name", modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("OCR", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { buildAndExportPrintPdf(uploadToDrive = false) },
                            enabled = !isBusy && readyPageCount > 0,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 50.dp)
                                .testTag("print_save_local_button")
                        ) {
                            Icon(Icons.Default.SaveAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Save PDF",
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }

                        Button(
                            onClick = { buildAndExportPrintPdf(uploadToDrive = true) },
                            enabled = !isBusy && readyPageCount > 0,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1.45f)
                                .heightIn(min = 50.dp)
                                .testTag("print_upload_drive_button")
                        ) {
                            Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (!isDestinationConnected) {
                                    if (isPcMode) "Save (Pair PC to Sync)" else "Save (Sign in to Sync)"
                                } else {
                                    "Save & Upload (${driveTarget.folderName.take(12)})"
                                },
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // 6. Export Completed Actions (Print via Phone / Share / New Job)
            val banner = exportBanner
            if (banner != null) {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (banner.isSuccess) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                        } else {
                            MaterialTheme.colorScheme.errorContainer
                        }
                    ),
                    border = BorderStroke(
                        1.dp,
                        if (banner.isSuccess) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                        else MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = if (banner.isCloudSynced) Icons.Default.CloudDone else Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = if (banner.isSuccess) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                            )
                            Text(
                                text = banner.message,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        val pdfFile = banner.savedFile
                        if (pdfFile != null && pdfFile.exists()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = { printPdfViaSystemPrintManager(context, pdfFile, banner.pageCount) },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("print_system_print_button")
                                ) {
                                    Icon(Icons.Default.Print, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Print Now", fontWeight = FontWeight.Bold, maxLines = 1)
                                }

                                OutlinedButton(
                                    onClick = { sharePdfFile(context, pdfFile) },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("print_share_pdf_button")
                                ) {
                                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Share PDF", fontWeight = FontWeight.Bold, maxLines = 1)
                                }

                                OutlinedButton(
                                    onClick = {
                                        exportBanner = null
                                        jobTitleInput = ""
                                        sheets = listOf(
                                            PrintSheetItem(
                                                id = "sheet_${UUID.randomUUID()}",
                                                label = "Sheet 1",
                                                layoutMode = PrintSheetLayoutMode.ID_CARD_FRONT_BACK
                                            )
                                        )
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("print_new_job_button")
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = "Start New Print Job", modifier = Modifier.size(18.dp))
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
private fun PrintSheetBuilderCard(
    sheet: PrintSheetItem,
    index: Int,
    isBusy: Boolean,
    onChangeLayoutMode: (PrintSheetLayoutMode) -> Unit,
    onPickSlotGallery: (isBackSlot: Boolean) -> Unit,
    onScanSlotGoogle: (isBackSlot: Boolean) -> Unit,
    onOpenCropRotate: (isBackSlot: Boolean, imagePath: String) -> Unit,
    onQuickRotate90: (isBackSlot: Boolean, imagePath: String) -> Unit,
    onClearSlot: (isBackSlot: Boolean) -> Unit,
    onSwapFrontBack: () -> Unit,
    onDuplicateSheet: (() -> Unit)?,
    onPreviewSheet: () -> Unit,
    onMoveUp: (() -> Unit)?,
    onMoveDown: (() -> Unit)?,
    onDeleteSheet: (() -> Unit)?
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            1.dp,
            if (sheet.hasAnyImage()) MaterialTheme.colorScheme.primary.copy(alpha = 0.38f)
            else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("print_sheet_card_$index")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Card Header + Sheet Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "${index + 1}",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Column {
                        Text(
                            text = sheet.label,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.ExtraBold
                        )
                        val statusHint = when (sheet.layoutMode) {
                            PrintSheetLayoutMode.ID_CARD_FRONT_BACK -> when {
                                !sheet.frontImagePath.isNullOrBlank() && !sheet.backImagePath.isNullOrBlank() -> "Front + Back ready • equal size on A4"
                                !sheet.frontImagePath.isNullOrBlank() -> "Front ready • add Back or print as-is"
                                !sheet.backImagePath.isNullOrBlank() -> "Back added • add Front or swap"
                                else -> sheet.layoutMode.subtitle
                            }
                            PrintSheetLayoutMode.SINGLE_CARD -> if (!sheet.frontImagePath.isNullOrBlank()) "Single ID card ready on A4" else sheet.layoutMode.subtitle
                            PrintSheetLayoutMode.FULL_A4_PAGE -> if (!sheet.frontImagePath.isNullOrBlank()) "Full A4 document ready" else sheet.layoutMode.subtitle
                        }
                        Text(
                            text = statusHint,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (sheet.hasAnyImage()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (onDuplicateSheet != null) {
                        IconButton(
                            onClick = onDuplicateSheet,
                            enabled = !isBusy,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Duplicate Sheet Copy", modifier = Modifier.size(18.dp))
                        }
                    }
                    if (onMoveUp != null) {
                        IconButton(
                            onClick = onMoveUp,
                            enabled = !isBusy,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Default.ArrowUpward, contentDescription = "Move Sheet Up", modifier = Modifier.size(18.dp))
                        }
                    }
                    if (onMoveDown != null) {
                        IconButton(
                            onClick = onMoveDown,
                            enabled = !isBusy,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Default.ArrowDownward, contentDescription = "Move Sheet Down", modifier = Modifier.size(18.dp))
                        }
                    }
                    if (onDeleteSheet != null) {
                        IconButton(
                            onClick = onDeleteSheet,
                            enabled = !isBusy,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Remove Sheet",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            // 1-Tap Layout Mode Switcher (Front+Back / Single Card / Full A4)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                PrintSheetLayoutMode.entries.forEach { mode ->
                    val selected = sheet.layoutMode == mode
                    FilterChip(
                        selected = selected,
                        onClick = { onChangeLayoutMode(mode) },
                        enabled = !isBusy,
                        label = {
                            Text(
                                text = mode.shortLabel,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("print_sheet_${index}_mode_${mode.name.lowercase()}")
                    )
                }
            }

            // Image Slots
            when (sheet.layoutMode) {
                PrintSheetLayoutMode.ID_CARD_FRONT_BACK -> {
                    PrintSlotBox(
                        title = "Top Slot • Front Side",
                        imagePath = sheet.frontImagePath,
                        isBusy = isBusy,
                        onPickGallery = { onPickSlotGallery(false) },
                        onScanGoogle = { onScanSlotGoogle(false) },
                        onCropRotate = { sheet.frontImagePath?.let { onOpenCropRotate(false, it) } },
                        onQuickRotate90 = { sheet.frontImagePath?.let { onQuickRotate90(false, it) } },
                        onClear = { onClearSlot(false) }
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        TextButton(
                            onClick = onSwapFrontBack,
                            enabled = !isBusy && (!sheet.frontImagePath.isNullOrBlank() || !sheet.backImagePath.isNullOrBlank()),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Default.SwapVert, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Swap Front ↔ Back", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    PrintSlotBox(
                        title = "Bottom Slot • Back Side",
                        imagePath = sheet.backImagePath,
                        isBusy = isBusy,
                        onPickGallery = { onPickSlotGallery(true) },
                        onScanGoogle = { onScanSlotGoogle(true) },
                        onCropRotate = { sheet.backImagePath?.let { onOpenCropRotate(true, it) } },
                        onQuickRotate90 = { sheet.backImagePath?.let { onQuickRotate90(true, it) } },
                        onClear = { onClearSlot(true) }
                    )
                }
                PrintSheetLayoutMode.SINGLE_CARD -> {
                    PrintSlotBox(
                        title = "Single ID Card (e.g. PAN / Front-Only Aadhaar)",
                        imagePath = sheet.frontImagePath,
                        isBusy = isBusy,
                        onPickGallery = { onPickSlotGallery(false) },
                        onScanGoogle = { onScanSlotGoogle(false) },
                        onCropRotate = { sheet.frontImagePath?.let { onOpenCropRotate(false, it) } },
                        onQuickRotate90 = { sheet.frontImagePath?.let { onQuickRotate90(false, it) } },
                        onClear = { onClearSlot(false) }
                    )
                }
                PrintSheetLayoutMode.FULL_A4_PAGE -> {
                    PrintSlotBox(
                        title = "Full A4 Document Page",
                        imagePath = sheet.frontImagePath,
                        isBusy = isBusy,
                        onPickGallery = { onPickSlotGallery(false) },
                        onScanGoogle = { onScanSlotGoogle(false) },
                        onCropRotate = { sheet.frontImagePath?.let { onOpenCropRotate(false, it) } },
                        onQuickRotate90 = { sheet.frontImagePath?.let { onQuickRotate90(false, it) } },
                        onClear = { onClearSlot(false) }
                    )
                }
            }

            if (sheet.hasAnyImage()) {
                OutlinedButton(
                    onClick = onPreviewSheet,
                    enabled = !isBusy,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("print_preview_sheet_$index")
                ) {
                    Icon(Icons.Default.Visibility, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Preview Exact A4 Print Sheet", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun PrintSlotBox(
    title: String,
    imagePath: String?,
    isBusy: Boolean,
    onPickGallery: () -> Unit,
    onScanGoogle: () -> Unit,
    onCropRotate: () -> Unit,
    onQuickRotate90: () -> Unit,
    onClear: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.38f),
        border = BorderStroke(
            1.dp,
            if (!imagePath.isNullOrBlank()) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        if (imagePath.isNullOrBlank()) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onScanGoogle,
                        enabled = !isBusy,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Default.DocumentScanner, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Google Crop", fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onPickGallery,
                        enabled = !isBusy,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Default.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Gallery", fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Image(
                    painter = rememberAsyncImagePainter(model = File(imagePath)),
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(width = 96.dp, height = 64.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                        .clickable(enabled = !isBusy) { onCropRotate() }
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        OutlinedButton(
                            onClick = onCropRotate,
                            enabled = !isBusy,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Default.Crop, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Crop", fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                        IconButton(
                            onClick = onQuickRotate90,
                            enabled = !isBusy,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.RotateRight,
                                contentDescription = "Rotate 90 Degrees",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = onClear,
                            enabled = !isBusy,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Clear Slot",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PrintCropRotateDialog(
    state: PrintCropEditorModal,
    onDismiss: () -> Unit,
    onAutoTrim: () -> Unit,
    onUpdateCrop: (NormalizedCropRect) -> Unit,
    onRotate90: (clockwise: Boolean) -> Unit,
    onApplyCrop: () -> Unit
) {
    val crop = state.cropRect.normalized()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
                .widthIn(max = 540.dp)
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Crop & Rotate Card",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold
                    )
                    IconButton(
                        onClick = onDismiss,
                        enabled = !state.isSaving,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Close Crop Editor")
                    }
                }

                // Live Preview with pixel-exact fitted Crop Rectangle Overlay
                val bmp = state.previewBitmap
                if (bmp != null) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(250.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.Black),
                        contentAlignment = Alignment.Center
                    ) {
                        val imgRatio = (bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat())
                            .coerceAtLeast(0.1f)
                        val boxRatio = if (maxHeight.value > 0f) maxWidth.value / maxHeight.value else 1f
                        val fittedW = if (imgRatio > boxRatio) maxWidth else maxHeight * imgRatio
                        val fittedH = if (imgRatio > boxRatio) maxWidth / imgRatio else maxHeight

                        Box(modifier = Modifier.size(fittedW, fittedH)) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "Crop Target",
                                contentScale = ContentScale.FillBounds,
                                modifier = Modifier.fillMaxSize()
                            )
                            val overlayColor = MaterialTheme.colorScheme.primary
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val cl = crop.left * size.width
                                val ct = crop.top * size.height
                                val cr = crop.right * size.width
                                val cb = crop.bottom * size.height
                                drawRect(
                                    color = Color.Black.copy(alpha = 0.45f),
                                    topLeft = Offset.Zero,
                                    size = Size(size.width, ct)
                                )
                                drawRect(
                                    color = Color.Black.copy(alpha = 0.45f),
                                    topLeft = Offset(0f, cb),
                                    size = Size(size.width, (size.height - cb).coerceAtLeast(0f))
                                )
                                drawRect(
                                    color = Color.Black.copy(alpha = 0.45f),
                                    topLeft = Offset(0f, ct),
                                    size = Size(cl, (cb - ct).coerceAtLeast(0f))
                                )
                                drawRect(
                                    color = Color.Black.copy(alpha = 0.45f),
                                    topLeft = Offset(cr, ct),
                                    size = Size((size.width - cr).coerceAtLeast(0f), (cb - ct).coerceAtLeast(0f))
                                )
                                drawRect(
                                    color = overlayColor,
                                    topLeft = Offset(cl, ct),
                                    size = Size((cr - cl).coerceAtLeast(1f), (cb - ct).coerceAtLeast(1f)),
                                    style = Stroke(width = 2.5.dp.toPx())
                                )
                            }
                        }
                    }
                }

                // Quick Rotate & Auto-Trim Actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { onRotate90(false) },
                        enabled = !state.isSaving,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.RotateLeft, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("90° Left", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = { onRotate90(true) },
                        enabled = !state.isSaving,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.RotateRight, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("90° Right", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = onAutoTrim,
                        enabled = !state.isSaving,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Default.ContentCut, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Auto Trim", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }

                // Edge Sliders for Exact Fine Adjustment
                EdgeCropSlider("Left Edge", crop.left, 0f..(crop.right - 0.1f).coerceAtLeast(0.05f)) {
                    onUpdateCrop(crop.copy(left = it).normalized())
                }
                EdgeCropSlider("Right Edge", crop.right, (crop.left + 0.1f).coerceAtMost(0.95f)..1f) {
                    onUpdateCrop(crop.copy(right = it).normalized())
                }
                EdgeCropSlider("Top Edge", crop.top, 0f..(crop.bottom - 0.1f).coerceAtLeast(0.05f)) {
                    onUpdateCrop(crop.copy(top = it).normalized())
                }
                EdgeCropSlider("Bottom Edge", crop.bottom, (crop.top + 0.1f).coerceAtMost(0.95f)..1f) {
                    onUpdateCrop(crop.copy(bottom = it).normalized())
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { onUpdateCrop(NormalizedCropRect()) },
                        enabled = !state.isSaving,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) {
                        Text("Reset Box", fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = onApplyCrop,
                        enabled = !state.isSaving,
                        modifier = Modifier
                            .weight(1.4f)
                            .height(48.dp)
                    ) {
                        if (state.isSaving) {
                            CircularProgressIndicator(
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(20.dp)
                            )
                        } else {
                            Text("Apply Crop", fontWeight = FontWeight.ExtraBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EdgeCropSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.width(80.dp)
        )
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun FilledActionPill(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .testTag(testTag)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    }
}

private fun sharePdfFile(context: Context, pdfFile: File) {
    try {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", pdfFile)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share A4 Print PDF"))
    } catch (e: Exception) {
        Toast.makeText(context, "Unable to share PDF: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
    }
}

private fun printPdfViaSystemPrintManager(context: Context, pdfFile: File, pageCount: Int) {
    try {
        val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager
        if (printManager == null) {
            Toast.makeText(context, "System Print service unavailable.", Toast.LENGTH_SHORT).show()
            return
        }
        val safePageCount = pageCount.coerceAtLeast(1)
        val adapter = object : PrintDocumentAdapter() {
            override fun onLayout(
                oldAttributes: PrintAttributes?,
                newAttributes: PrintAttributes,
                cancellationSignal: CancellationSignal?,
                callback: LayoutResultCallback,
                extras: Bundle?
            ) {
                if (cancellationSignal?.isCanceled == true) {
                    callback.onLayoutCancelled()
                    return
                }
                val info = PrintDocumentInfo.Builder(pdfFile.name)
                    .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                    .setPageCount(safePageCount)
                    .build()
                callback.onLayoutFinished(info, true)
            }

            override fun onWrite(
                pages: Array<out PageRange>?,
                destination: ParcelFileDescriptor,
                cancellationSignal: CancellationSignal?,
                callback: WriteResultCallback
            ) {
                try {
                    FileInputStream(pdfFile).use { input ->
                        FileOutputStream(destination.fileDescriptor).use { output ->
                            val buffer = ByteArray(16 * 1024)
                            var bytesRead: Int
                            while (input.read(buffer).also { bytesRead = it } >= 0) {
                                if (cancellationSignal?.isCanceled == true) {
                                    callback.onWriteCancelled()
                                    return
                                }
                                output.write(buffer, 0, bytesRead)
                            }
                        }
                    }
                    callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                } catch (e: Exception) {
                    callback.onWriteFailed(e.localizedMessage ?: "Print write failed")
                }
            }
        }
        val attrs = PrintAttributes.Builder()
            .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
            .build()
        printManager.print("Dasmo Print: ${pdfFile.nameWithoutExtension}", adapter, attrs)
    } catch (e: Exception) {
        Toast.makeText(context, "Print failed: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
    }
}
