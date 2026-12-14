package com.example

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.AppDatabase
import com.example.data.CompressionPresetSpec
import com.example.data.DocumentEntity
import com.example.data.ImageProcessor
import com.example.data.LocalDocumentOcrParser
import com.example.data.LocalOcrRunner
import com.example.data.PortalCaptureSpec
import com.example.data.PortalDocumentPreset
import com.example.data.PortalMimeMode
import com.example.data.PortalPresetSpec
import com.example.data.PortalRuleFormat
import com.example.data.PortalSizeUnit
import com.example.data.PresetMutationStatus
import com.example.data.SettingsRepository
import com.example.ui.PortalCaptureScreen
import com.example.ui.PortalCaptureStage
import com.example.ui.theme.MyApplicationTheme
import com.example.worker.DriveAutoSyncScheduler
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Dedicated System File Picker & Standalone Activity for direct portal size capture:
 * Appears in Android browser / portal `<input type="file">` pickers (`ACTION_GET_CONTENT`, `ACTION_PICK`)
 * AND can be opened directly from the Dashboard so users can scan/shoot/pick a photo or PDF
 * compressed straight to an exact KB/MB limit (e.g. 200 KB or 2 MB) in one step.
 */
class PortalCaptureActivity : ComponentActivity() {

    companion object {
        const val EXTRA_STANDALONE_MODE = "extra_standalone_mode"
        private const val PREFS_NAME = "portal_capture_prefs"
        private const val KEY_INPUT_VALUE = "last_target_input"
        private const val KEY_SIZE_UNIT = "last_size_unit"
        private const val KEY_ENABLE_PORTAL_OCR = "enable_portal_ocr"
        private const val STATE_PENDING_CAMERA_PATH = "state_pending_camera_path"
    }

    private sealed interface ActivePortalSource {
        data class ImagePages(
            val files: List<File>,
            val baseName: String,
            val personName: String,
            val documentType: String
        ) : ActivePortalSource

        data class PdfDocument(
            val pdfFile: File,
            val baseName: String,
            val personName: String,
            val documentType: String
        ) : ActivePortalSource
    }

    private var activeSource: ActivePortalSource? = null
    private val tempFilesToCleanup = mutableListOf<File>()
    private var pendingCameraTempFile: File? = null
    private var compressionJob: Job? = null

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pendingCameraTempFile?.absolutePath?.let { path ->
            outState.putString(STATE_PENDING_CAMERA_PATH, path)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        savedInstanceState?.getString(STATE_PENDING_CAMERA_PATH)?.let { restoredPath ->
            val restoredFile = File(restoredPath)
            pendingCameraTempFile = restoredFile
            tempFilesToCleanup.add(restoredFile)
        }

        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val settingsRepository = SettingsRepository(applicationContext)
        val database = AppDatabase.getInstance(applicationContext)

        val action = intent?.action
        val isSendAction = action == Intent.ACTION_SEND
        val sharedStreamUri = if (isSendAction) {
            intent?.let { IntentCompat.getParcelableExtra(it, Intent.EXTRA_STREAM, Uri::class.java) }
        } else {
            null
        }
        val forceStandalone = intent?.getBooleanExtra(EXTRA_STANDALONE_MODE, false) == true
        val isPickerMode = !forceStandalone && !isSendAction && (
            action == Intent.ACTION_GET_CONTENT ||
                action == Intent.ACTION_PICK ||
                callingActivity != null
            )

        val allowMultiple = intent?.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false) == true
        val requestConfig = PortalCaptureSpec.parsePortalRequestConfig(
            intentType = intent?.type,
            extraMimeTypes = intent?.getStringArrayExtra(Intent.EXTRA_MIME_TYPES),
            allowMultiple = allowMultiple
        )

        val savedValue = prefs.getString(KEY_INPUT_VALUE, "200")?.ifBlank { "200" } ?: "200"
        val savedUnit = runCatching {
            PortalSizeUnit.valueOf(prefs.getString(KEY_SIZE_UNIT, PortalSizeUnit.KB.name) ?: PortalSizeUnit.KB.name)
        }.getOrDefault(PortalSizeUnit.KB)
        val savedPortalOcr = prefs.getBoolean(KEY_ENABLE_PORTAL_OCR, true)

        setContent {
            val scope = rememberCoroutineScope()
            var targetInputText by remember { mutableStateOf(savedValue) }
            var sizeUnit by remember { mutableStateOf(savedUnit) }
            var safeTargetKb by remember {
                mutableIntStateOf(
                    PortalCaptureSpec.computeSafeTargetKb(savedValue.toDoubleOrNull() ?: 200.0, savedUnit)
                )
            }
            var outputAsPdf by remember { mutableStateOf(requestConfig.defaultOutputAsPdf) }
            var autoEnhance by remember { mutableStateOf(true) }
            var enableLocalOcr by remember { mutableStateOf(savedPortalOcr) }
            var saveCopyToDasmo by remember { mutableStateOf(false) }
            var isFinalizing by remember { mutableStateOf(false) }
            var nameBeforeType by remember { mutableStateOf(true) }
            var hasUserEditedTarget by remember { mutableStateOf(false) }
            var stage by remember { mutableStateOf<PortalCaptureStage>(PortalCaptureStage.ChoosingSource) }
            var hasActiveSource by remember { mutableStateOf(false) }
            val recentDocs = remember { mutableStateListOf<DocumentEntity>() }
            val customPresetsKb by settingsRepository.customSizePresetsKb.collectAsStateWithLifecycle(
                initialValue = CompressionPresetSpec.DEFAULT_PRESETS_KB
            )
            val recentTargetSizesKb by settingsRepository.recentTargetSizesKb.collectAsStateWithLifecycle(
                initialValue = emptyList()
            )
            val portalProfiles by settingsRepository.portalProfiles.collectAsStateWithLifecycle(
                initialValue = emptyList()
            )
            val activePortalId by settingsRepository.activePortalId.collectAsStateWithLifecycle(
                initialValue = null
            )
            val activePortalRuleId by settingsRepository.activePortalRuleId.collectAsStateWithLifecycle(
                initialValue = null
            )

            fun persistSizePrefs(text: String, unit: PortalSizeUnit) {
                prefs.edit()
                    .putString(KEY_INPUT_VALUE, text)
                    .putString(KEY_SIZE_UNIT, unit.name)
                    .apply()
            }

            fun persistPortalOcrPref(enabled: Boolean) {
                prefs.edit()
                    .putBoolean(KEY_ENABLE_PORTAL_OCR, enabled)
                    .apply()
            }

            fun recomputeBudget(text: String, unit: PortalSizeUnit) {
                val parsed = text.toDoubleOrNull()
                if (parsed != null && parsed > 0.0) {
                    safeTargetKb = PortalCaptureSpec.computeSafeTargetKb(parsed, unit)
                    persistSizePrefs(text, unit)
                }
            }

            fun runCompressionFromSource(
                source: ActivePortalSource,
                targetPdf: Boolean,
                targetKbBudget: Int,
                enhance: Boolean
            ) {
                compressionJob?.cancel()
                hasActiveSource = true
                activeSource = source
                fun postProgress(fraction: Float, label: String) {
                    runOnUiThread {
                        stage = PortalCaptureStage.Processing(fraction.coerceIn(0.05f, 0.98f), label)
                    }
                }
                postProgress(0.12f, "Preparing compressed file...")
                compressionJob = scope.launch {
                    try {
                        val effectivePdf = when (requestConfig.mimeMode) {
                            PortalMimeMode.IMAGE_ONLY -> false
                            PortalMimeMode.PDF_ONLY -> true
                            PortalMimeMode.IMAGE_OR_PDF -> targetPdf
                        }
                        outputAsPdf = effectivePdf
                        runCatching {
                            val rawTypedKb = when (sizeUnit) {
                                PortalSizeUnit.KB -> targetInputText.toIntOrNull()
                                PortalSizeUnit.MB -> targetInputText.toDoubleOrNull()?.let { kotlin.math.round(it * 1000.0).toInt() }
                            }
                            settingsRepository.recordRecentTargetSize(rawTypedKb ?: targetKbBudget)
                        }

                        val outcomeStage = withContext(Dispatchers.IO) {
                            val sessionDir = File(
                                File(filesDir, "portal_exports"),
                                UUID.randomUUID().toString().take(8)
                            ).apply { mkdirs() }
                            val safeBase = LocalDocumentOcrParser.sanitizeFileNameToken(
                                when (source) {
                                    is ActivePortalSource.ImagePages -> source.baseName
                                    is ActivePortalSource.PdfDocument -> source.baseName
                                }
                            ).ifEmpty { "Portal_Document" }
                            val ext = if (effectivePdf) "pdf" else "jpeg"
                            val outFile = File(sessionDir, "$safeBase.$ext")
                            val mimeType = if (effectivePdf) "application/pdf" else "image/jpeg"

                            var actualPageCount = 1
                            when (source) {
                                is ActivePortalSource.ImagePages -> {
                                    val pages = source.files.filter { it.exists() && it.length() > 0L }
                                    if (pages.isEmpty()) throw IllegalStateException("Captured photo file not found.")

                                    if (effectivePdf) {
                                        actualPageCount = pages.size
                                        postProgress(
                                            0.45f,
                                            "Building ${pages.size}-page PDF under $targetKbBudget KB..."
                                        )
                                        val built = ImageProcessor.convertToMultiPagePdf(
                                            imageFiles = pages,
                                            outputFile = outFile,
                                            targetSizeKb = targetKbBudget,
                                            autoEnhance = enhance
                                        ) ?: throw IllegalStateException("Could not create PDF under $targetKbBudget KB.")
                                        if (!built.exists() || built.length() <= 0L) {
                                            throw IllegalStateException("Generated PDF was empty.")
                                        }
                                    } else {
                                        actualPageCount = 1
                                        val singleSourceFile = if (pages.size >= 2) {
                                            postProgress(0.32f, "Arranging multi-side card neatly...")
                                            val mergedFile = File(cacheDir, "portal_merged_${UUID.randomUUID()}.jpeg").also {
                                                tempFilesToCleanup.add(it)
                                            }
                                            val pagePaths = pages.map { it.absolutePath }
                                            val useCompactA4 = pages.size == 2 &&
                                                LocalDocumentOcrParser.isCompactIdCardType(source.documentType) &&
                                                ImageProcessor.canPairFitOnSingleA4IdSheet(pagePaths)
                                            val combined = if (useCompactA4) {
                                                ImageProcessor.combineImagesToA4(pagePaths, mergedFile)
                                            } else {
                                                ImageProcessor.combineImages(pagePaths, mergedFile)
                                            }
                                            combined ?: pages.first()
                                        } else {
                                            pages.first()
                                        }

                                        postProgress(
                                            0.55f,
                                            "Compressing photo cleanly to <= $targetKbBudget KB..."
                                        )
                                        val result = ImageProcessor.compressExistingImage(
                                            context = applicationContext,
                                            sourceImageFile = singleSourceFile,
                                            outputFile = outFile,
                                            targetSizeKb = targetKbBudget,
                                            outputAsPdf = false,
                                            codec = "JPEG",
                                            autoEnhance = enhance
                                        )
                                        if (result is ImageProcessor.PdfShrinkOutcome.Failure) {
                                            throw IllegalStateException(result.message)
                                        }
                                    }
                                }

                                is ActivePortalSource.PdfDocument -> {
                                    if (!source.pdfFile.exists() || source.pdfFile.length() <= 0L) {
                                        throw IllegalStateException("Selected PDF file is unavailable.")
                                    }
                                    if (effectivePdf) {
                                        val inspected = ImageProcessor.inspectPdfFile(source.pdfFile)
                                        actualPageCount = (inspected as? ImageProcessor.PdfInspectResult.Ready)?.pageCount ?: 1
                                        val outcome = ImageProcessor.compressExistingPdf(
                                            context = applicationContext,
                                            sourcePdfFile = source.pdfFile,
                                            outputPdfFile = outFile,
                                            targetSizeKb = targetKbBudget,
                                            autoEnhance = enhance
                                        ) { fraction, status ->
                                            postProgress(fraction.coerceIn(0.1f, 0.96f), status)
                                        }
                                        if (outcome is ImageProcessor.PdfShrinkOutcome.Failure) {
                                            throw IllegalStateException(outcome.message)
                                        }
                                        actualPageCount = (outcome as ImageProcessor.PdfShrinkOutcome.Success).pageCount
                                    } else {
                                        actualPageCount = 1
                                        postProgress(0.35f, "Rendering PDF page 1 into photo...")
                                        val renderedJpg = File(cacheDir, "portal_pdf_p1_${UUID.randomUUID()}.jpg").also {
                                            tempFilesToCleanup.add(it)
                                        }
                                        val renderedOk = ImageProcessor.renderPdfPageToImage(
                                            pdfFile = source.pdfFile,
                                            outputImageFile = renderedJpg,
                                            pageIndex = 0
                                        )
                                        if (!renderedOk) {
                                            throw IllegalStateException("Could not convert this PDF into a photo.")
                                        }
                                        val result = ImageProcessor.compressExistingImage(
                                            context = applicationContext,
                                            sourceImageFile = renderedJpg,
                                            outputFile = outFile,
                                            targetSizeKb = targetKbBudget,
                                            outputAsPdf = false,
                                            codec = "JPEG",
                                            autoEnhance = enhance
                                        )
                                        if (result is ImageProcessor.PdfShrinkOutcome.Failure) {
                                            throw IllegalStateException(result.message)
                                        }
                                    }
                                }
                            }

                            val previewBmp = decodePreviewBitmap(outFile)
                            val (personName, docType) = when (source) {
                                is ActivePortalSource.ImagePages -> source.personName to source.documentType
                                is ActivePortalSource.PdfDocument -> source.personName to source.documentType
                            }

                            PortalCaptureStage.Ready(
                                outputFile = outFile,
                                outputMimeType = mimeType,
                                outputBaseName = safeBase,
                                actualBytes = outFile.length(),
                                targetKbBudget = targetKbBudget,
                                usedAutoEnhance = enhance,
                                pageCount = actualPageCount,
                                previewBitmap = previewBmp,
                                detectedPersonName = personName,
                                detectedDocumentType = docType
                            )
                        }
                        stage = outcomeStage
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        e.printStackTrace()
                        stage = PortalCaptureStage.Error(
                            e.localizedMessage ?: "Failed to compress document."
                        )
                    }
                }
            }

            fun handleScannedPageUris(uris: List<Uri>) {
                if (uris.isEmpty()) return
                val runOcrNow = enableLocalOcr
                stage = PortalCaptureStage.Processing(
                    0.1f,
                    if (runOcrNow) "Inspecting scanned photo & reading document..." else "Preparing captured photo..."
                )
                scope.launch {
                    try {
                        val prepared = withContext(Dispatchers.IO) {
                            val copiedFiles = uris.mapIndexed { idx, uri ->
                                val out = File(cacheDir, "portal_scan_${UUID.randomUUID()}_$idx.jpg").also {
                                    tempFilesToCleanup.add(it)
                                }
                                ImageProcessor.fixImageOrientation(applicationContext, uri, out)
                                out
                            }
                            val activeRuleDocHint = portalProfiles
                                .find { it.id == activePortalId }
                                ?.rules
                                ?.find { it.id == activePortalRuleId }
                                ?.docName
                                ?.let { LocalDocumentOcrParser.sanitizeFileNameToken(it) }
                                ?.takeIf { it.isNotBlank() }

                            if (runOcrNow) {
                                val ocr = LocalOcrRunner.analyzeImageFile(copiedFiles.first())
                                val cleanPerson = LocalDocumentOcrParser.sanitizePersonName(ocr.personName)
                                val cleanType = LocalDocumentOcrParser.sanitizeDocumentType(ocr.documentType)
                                val smartBase = when {
                                    !cleanPerson.equals("Unknown", ignoreCase = true) ->
                                        LocalDocumentOcrParser.buildLocalFileNameBase(cleanPerson, cleanType, nameBeforeType)
                                    !cleanType.equals("Document", ignoreCase = true) ->
                                        LocalDocumentOcrParser.sanitizeFileNameToken(cleanType)
                                    activeRuleDocHint != null -> activeRuleDocHint
                                    else -> "Portal_Scan"
                                }
                                Triple(copiedFiles, smartBase, cleanPerson to cleanType)
                            } else {
                                Triple(
                                    copiedFiles,
                                    activeRuleDocHint ?: "Portal_Scan",
                                    "Unknown" to (activeRuleDocHint?.replace('_', ' ') ?: "Document")
                                )
                            }
                        }

                        val (copiedFiles, smartBase, identity) = prepared
                        val autoSwitchToPdf = requestConfig.mimeMode == PortalMimeMode.IMAGE_OR_PDF &&
                            copiedFiles.size >= 2 &&
                            (if (runOcrNow) !LocalDocumentOcrParser.isCompactIdCardType(identity.second) else outputAsPdf)
                        val desiredPdf = if (autoSwitchToPdf) true else outputAsPdf

                        runCompressionFromSource(
                            source = ActivePortalSource.ImagePages(
                                files = copiedFiles,
                                baseName = smartBase,
                                personName = identity.first,
                                documentType = identity.second
                            ),
                            targetPdf = desiredPdf,
                            targetKbBudget = safeTargetKb,
                            enhance = autoEnhance
                        )
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        stage = PortalCaptureStage.Error("Scan preparation failed: ${e.localizedMessage ?: "Unknown error"}")
                    }
                }
            }

            fun handlePickedExternalUri(uri: Uri) {
                val runOcrNow = enableLocalOcr
                stage = PortalCaptureStage.Processing(0.1f, "Opening selected file...")
                scope.launch {
                    try {
                        val resolvedName = resolveDisplayName(uri)
                        val resolvedMime = contentResolver.getType(uri)?.lowercase().orEmpty()
                        val mimeOrNamePdf = resolvedMime == "application/pdf" ||
                            resolvedMime == "application/x-pdf" ||
                            resolvedName.lowercase().endsWith(".pdf")

                        val (tempFile, actualIsPdf) = withContext(Dispatchers.IO) {
                            val rawOut = File(cacheDir, "portal_picked_${UUID.randomUUID()}.tmp").also {
                                tempFilesToCleanup.add(it)
                            }
                            contentResolver.openInputStream(uri)?.use { input ->
                                rawOut.outputStream().use { dest -> input.copyTo(dest) }
                            } ?: throw IllegalStateException("Unable to read selected file.")
                            if (!rawOut.exists() || rawOut.length() <= 0L) {
                                throw IllegalStateException("Selected file is empty.")
                            }

                            val detectedPdf = mimeOrNamePdf || fileStartsWithPdfMagic(rawOut)
                            if (!detectedPdf) {
                                val rotated = File(cacheDir, "portal_picked_rot_${UUID.randomUUID()}.jpg").also {
                                    tempFilesToCleanup.add(it)
                                }
                                ImageProcessor.fixImageOrientation(applicationContext, Uri.fromFile(rawOut), rotated)
                                if (!rotated.exists() || rotated.length() <= 0L) {
                                    throw IllegalStateException("Selected file is not a supported photo or PDF.")
                                }
                                rotated to false
                            } else {
                                rawOut to true
                            }
                        }

                        val activeRuleDocHint = portalProfiles
                            .find { it.id == activePortalId }
                            ?.rules
                            ?.find { it.id == activePortalRuleId }
                            ?.docName
                            ?.let { LocalDocumentOcrParser.sanitizeFileNameToken(it) }
                            ?.takeIf { it.isNotBlank() }

                        if (actualIsPdf) {
                            val (smartBase, cleanPerson, cleanType) = withContext(Dispatchers.IO) {
                                val rawBase = resolvedName.substringBeforeLast(".").trim().ifEmpty { "Portal_Document" }
                                val sanitizedRawBase = LocalDocumentOcrParser.sanitizeFileNameToken(rawBase)
                                    .ifEmpty { activeRuleDocHint ?: "Portal_Document" }
                                val isGenericName = LocalDocumentOcrParser.isGenericCameraOrMessagingFileName(resolvedName) ||
                                    sanitizedRawBase == "Portal_Document" ||
                                    sanitizedRawBase == "Document"
                                if (runOcrNow) {
                                    val ocr = runCatching { LocalOcrRunner.analyzePdfFirstPage(tempFile) }.getOrNull()
                                    val p = ocr?.let { LocalDocumentOcrParser.sanitizePersonName(it.personName) } ?: "Unknown"
                                    val t = ocr?.let { LocalDocumentOcrParser.sanitizeDocumentType(it.documentType) } ?: "Document"
                                    val base = if (isGenericName) {
                                        when {
                                            !p.equals("Unknown", ignoreCase = true) ->
                                                LocalDocumentOcrParser.buildLocalFileNameBase(p, t, nameBeforeType)
                                            !t.equals("Document", ignoreCase = true) ->
                                                LocalDocumentOcrParser.sanitizeFileNameToken(t)
                                            activeRuleDocHint != null -> activeRuleDocHint
                                            else -> sanitizedRawBase
                                        }
                                    } else {
                                        sanitizedRawBase
                                    }
                                    Triple(
                                        base,
                                        p,
                                        t.takeUnless { it.equals("Document", ignoreCase = true) }
                                            ?: activeRuleDocHint?.replace('_', ' ')
                                            ?: "PDF Document"
                                    )
                                } else {
                                    val chosenBase = if (isGenericName && activeRuleDocHint != null) activeRuleDocHint else sanitizedRawBase
                                    val chosenType = activeRuleDocHint?.replace('_', ' ') ?: "PDF Document"
                                    Triple(chosenBase, "Unknown", chosenType)
                                }
                            }
                            val desiredPdf = requestConfig.mimeMode != PortalMimeMode.IMAGE_ONLY
                            runCompressionFromSource(
                                source = ActivePortalSource.PdfDocument(
                                    pdfFile = tempFile,
                                    baseName = smartBase,
                                    personName = cleanPerson,
                                    documentType = cleanType
                                ),
                                targetPdf = desiredPdf,
                                targetKbBudget = safeTargetKb,
                                enhance = autoEnhance
                            )
                        } else {
                            val (smartBase, cleanPerson, cleanType) = withContext(Dispatchers.IO) {
                                val sanitizedRawBase = LocalDocumentOcrParser.sanitizeFileNameToken(
                                    resolvedName.substringBeforeLast(".")
                                ).ifEmpty { activeRuleDocHint ?: "Portal_Photo" }
                                val isGenericName = LocalDocumentOcrParser.isGenericCameraOrMessagingFileName(resolvedName) ||
                                    sanitizedRawBase == "Portal_Photo" ||
                                    sanitizedRawBase == "Document"
                                if (runOcrNow) {
                                    val ocr = LocalOcrRunner.analyzeImageFile(tempFile)
                                    val p = LocalDocumentOcrParser.sanitizePersonName(ocr.personName)
                                    val t = LocalDocumentOcrParser.sanitizeDocumentType(ocr.documentType)
                                    val base = if (isGenericName) {
                                        when {
                                            !p.equals("Unknown", ignoreCase = true) ->
                                                LocalDocumentOcrParser.buildLocalFileNameBase(p, t, nameBeforeType)
                                            !t.equals("Document", ignoreCase = true) ->
                                                LocalDocumentOcrParser.sanitizeFileNameToken(t)
                                            activeRuleDocHint != null -> activeRuleDocHint
                                            else -> "Portal_Photo"
                                        }
                                    } else {
                                        sanitizedRawBase
                                    }
                                    Triple(
                                        base,
                                        p,
                                        t.takeUnless { it.equals("Document", ignoreCase = true) }
                                            ?: activeRuleDocHint?.replace('_', ' ')
                                            ?: "Document"
                                    )
                                } else {
                                    val chosenBase = if (isGenericName && activeRuleDocHint != null) activeRuleDocHint else sanitizedRawBase
                                    val chosenType = activeRuleDocHint?.replace('_', ' ') ?: "Document"
                                    Triple(chosenBase, "Unknown", chosenType)
                                }
                            }
                            runCompressionFromSource(
                                source = ActivePortalSource.ImagePages(
                                    files = listOf(tempFile),
                                    baseName = smartBase,
                                    personName = cleanPerson,
                                    documentType = cleanType
                                ),
                                targetPdf = outputAsPdf,
                                targetKbBudget = safeTargetKb,
                                enhance = autoEnhance
                            )
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        stage = PortalCaptureStage.Error(e.localizedMessage ?: "Failed to open selected file.")
                    }
                }
            }

            // Launchers
            val scannerLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.StartIntentSenderForResult()
            ) { result ->
                if (result.resultCode == Activity.RESULT_OK) {
                    val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
                    val uris = scanResult?.pages?.map { it.imageUri }.orEmpty()
                    if (uris.isNotEmpty()) {
                        handleScannedPageUris(uris)
                    }
                }
            }

            val takePictureLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.TakePicture()
            ) { success ->
                val file = pendingCameraTempFile
                pendingCameraTempFile = null
                if (success && file != null && file.exists() && file.length() > 0L) {
                    handleScannedPageUris(listOf(Uri.fromFile(file)))
                } else {
                    try { file?.delete() } catch (_: Exception) {}
                }
            }

            fun startDirectCameraCapture() {
                val photoFile = File(cacheDir, "portal_cam_${UUID.randomUUID()}.jpg").also {
                    tempFilesToCleanup.add(it)
                }
                pendingCameraTempFile = photoFile
                val photoUri = FileProvider.getUriForFile(
                    this@PortalCaptureActivity,
                    "${packageName}.provider",
                    photoFile
                )
                takePictureLauncher.launch(photoUri)
            }

            val cameraPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) { granted ->
                if (granted) {
                    startDirectCameraCapture()
                } else {
                    Toast.makeText(
                        this@PortalCaptureActivity,
                        "Camera permission is needed for Quick Camera capture.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }

            val filePickerLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocument()
            ) { uri: Uri? ->
                if (uri != null) {
                    handlePickedExternalUri(uri)
                }
            }

            LaunchedEffect(Unit) {
                autoEnhance = runCatching { settingsRepository.autoEnhanceEnabled.first() }.getOrDefault(true)
                nameBeforeType = runCatching { settingsRepository.nameBeforeType.first() }.getOrDefault(true)
                val initPortalId = runCatching { settingsRepository.activePortalId.first() }.getOrNull()
                val initRuleId = runCatching { settingsRepository.activePortalRuleId.first() }.getOrNull()
                val initProfiles = runCatching { settingsRepository.portalProfiles.first() }.getOrDefault(emptyList())
                val initRule = if (!initPortalId.isNullOrBlank() && !initRuleId.isNullOrBlank()) {
                    initProfiles.find { it.id == initPortalId }?.rules?.find { it.id == initRuleId }
                } else null
                if (!hasUserEditedTarget && initRule != null) {
                    val useMb = initRule.targetKb >= 1000 && initRule.targetKb % 1000 == 0
                    val unit = if (useMb) PortalSizeUnit.MB else PortalSizeUnit.KB
                    val value = if (useMb) (initRule.targetKb / 1000).toDouble() else initRule.targetKb.toDouble()
                    val text = value.toInt().toString()
                    targetInputText = text
                    sizeUnit = unit
                    safeTargetKb = PortalCaptureSpec.computeSafeTargetKb(value, unit)
                    persistSizePrefs(text, unit)
                    if (requestConfig.mimeMode == PortalMimeMode.IMAGE_OR_PDF) {
                        when (initRule.format) {
                            PortalRuleFormat.PDF -> outputAsPdf = true
                            PortalRuleFormat.JPEG -> outputAsPdf = false
                            PortalRuleFormat.AUTO -> Unit
                        }
                    }
                }
                if (sharedStreamUri != null) {
                    handlePickedExternalUri(sharedStreamUri)
                }
                withContext(Dispatchers.IO) {
                    pruneOldPortalExports()
                    val docs = runCatching {
                        database.documentDao().getAllDocuments().first()
                            .filter { File(it.localFilePath).let { f -> f.exists() && f.length() > 0L } }
                            .take(12)
                    }.getOrDefault(emptyList())
                    withContext(Dispatchers.Main) {
                        recentDocs.clear()
                        recentDocs.addAll(docs)
                    }
                }
            }

            suspend fun finalizeReadyFileForReturnOrSave(ready: PortalCaptureStage.Ready, saveHistoryToo: Boolean): File? = withContext(Dispatchers.IO) {
                val cleanBase = LocalDocumentOcrParser.sanitizeFileNameToken(ready.outputBaseName)
                    .ifEmpty { "Portal_Document" }
                val ext = if (ready.outputMimeType == "application/pdf") "pdf" else "jpeg"
                val finalName = "$cleanBase.$ext"

                val finalExportFile = if (ready.outputFile.name == finalName) {
                    ready.outputFile
                } else {
                    val renamed = File(ready.outputFile.parentFile, finalName)
                    ready.outputFile.copyTo(renamed, overwrite = true)
                    renamed
                }

                if (saveHistoryToo) {
                    var historyFile = File(filesDir, finalName)
                    if (historyFile.exists()) {
                        historyFile = File(filesDir, "${cleanBase}_${System.currentTimeMillis() % 10000}.$ext")
                    }
                    finalExportFile.copyTo(historyFile, overwrite = true)
                    ImageProcessor.exportToPublicDocuments(
                        applicationContext,
                        historyFile,
                        historyFile.name,
                        ready.outputMimeType
                    )
                    val entity = DocumentEntity(
                        fileName = historyFile.name,
                        personName = ready.detectedPersonName.takeIf { !it.equals("Unknown", ignoreCase = true) }
                            ?: cleanBase.replace("_", " "),
                        documentType = ready.detectedDocumentType,
                        localFilePath = historyFile.absolutePath,
                        timestamp = System.currentTimeMillis(),
                        isUploaded = false,
                        drivePath = null
                    )
                    database.documentDao().insertDocument(entity)
                    val email = runCatching { settingsRepository.googleEmail.first() }.getOrNull()
                    if (!email.isNullOrBlank()) {
                        DriveAutoSyncScheduler.enqueuePendingSync(applicationContext, initialDelaySec = 3L)
                    }
                }
                finalExportFile
            }

            MyApplicationTheme(darkTheme = true, dynamicColor = false) {
                PortalCaptureScreen(
                    isPickerMode = isPickerMode,
                    requestConfig = requestConfig,
                    targetInputText = targetInputText,
                    sizeUnit = sizeUnit,
                    safeTargetKb = safeTargetKb,
                    customPresetsKb = customPresetsKb,
                    recentTargetSizesKb = recentTargetSizesKb,
                    portalProfiles = portalProfiles,
                    activePortalId = activePortalId,
                    activePortalRuleId = activePortalRuleId,
                    outputAsPdf = outputAsPdf,
                    autoEnhance = autoEnhance,
                    enableLocalOcr = enableLocalOcr,
                    saveCopyToDasmo = saveCopyToDasmo,
                    isFinalizing = isFinalizing,
                    recentDocs = recentDocs,
                    stage = stage,
                    hasActiveCapturedSource = hasActiveSource,
                    onTargetInputChange = { raw ->
                        var dotSeen = false
                        val filtered = raw.filter { ch ->
                            ch.isDigit() || (sizeUnit == PortalSizeUnit.MB && ch == '.' && !dotSeen).also { kept ->
                                if (kept && ch == '.') dotSeen = true
                            }
                        }
                        if (filtered.length <= 6) {
                            hasUserEditedTarget = true
                            targetInputText = filtered
                            recomputeBudget(filtered, sizeUnit)
                            val portalIdSnapshot = activePortalId
                            val ruleIdSnapshot = activePortalRuleId
                            if (portalIdSnapshot != null && ruleIdSnapshot != null) {
                                val activeRule = portalProfiles.find { it.id == portalIdSnapshot }?.rules?.find { it.id == ruleIdSnapshot }
                                val parsedKb = filtered.toDoubleOrNull()?.let { v ->
                                    if (sizeUnit == PortalSizeUnit.MB) kotlin.math.round(v * 1000.0).toInt() else v.toInt()
                                }
                                if (activeRule != null && parsedKb != activeRule.targetKb) {
                                    scope.launch { settingsRepository.setActivePortalSelection(portalIdSnapshot, null) }
                                }
                            }
                        }
                    },
                    onSelectPreset = { value, unit ->
                        hasUserEditedTarget = true
                        val text = if (value % 1.0 == 0.0) value.toInt().toString() else value.toString()
                        targetInputText = text
                        sizeUnit = unit
                        safeTargetKb = PortalCaptureSpec.computeSafeTargetKb(value, unit)
                        persistSizePrefs(text, unit)
                        val portalIdSnapshot = activePortalId
                        if (portalIdSnapshot != null && activePortalRuleId != null) {
                            scope.launch { settingsRepository.setActivePortalSelection(portalIdSnapshot, null) }
                        }
                    },
                    onSelectUnit = { newUnit ->
                        if (newUnit != sizeUnit) {
                            hasUserEditedTarget = true
                            val converted = PortalCaptureSpec.convertTargetBetweenUnits(
                                currentText = targetInputText,
                                fromUnit = sizeUnit,
                                toUnit = newUnit
                            )
                            sizeUnit = newUnit
                            targetInputText = converted
                            recomputeBudget(converted, newUnit)
                            val portalIdSnapshot = activePortalId
                            val ruleIdSnapshot = activePortalRuleId
                            if (portalIdSnapshot != null && ruleIdSnapshot != null) {
                                val activeRule = portalProfiles.find { it.id == portalIdSnapshot }?.rules?.find { it.id == ruleIdSnapshot }
                                val parsedKb = converted.toDoubleOrNull()?.let { v ->
                                    if (newUnit == PortalSizeUnit.MB) kotlin.math.round(v * 1000.0).toInt() else v.toInt()
                                }
                                if (activeRule != null && parsedKb != activeRule.targetKb) {
                                    scope.launch { settingsRepository.setActivePortalSelection(portalIdSnapshot, null) }
                                }
                            }
                        }
                    },
                    onSelectPortalProfile = { portalId ->
                        scope.launch {
                            settingsRepository.setActivePortalSelection(portalId, null)
                        }
                    },
                    onSelectPortalDocumentRule = { portalId, rule ->
                        hasUserEditedTarget = true
                        val useMb = rule.targetKb >= 1000 && rule.targetKb % 1000 == 0
                        val unit = if (useMb) PortalSizeUnit.MB else PortalSizeUnit.KB
                        val value = if (useMb) (rule.targetKb / 1000).toDouble() else rule.targetKb.toDouble()
                        val text = value.toInt().toString()
                        targetInputText = text
                        sizeUnit = unit
                        safeTargetKb = PortalCaptureSpec.computeSafeTargetKb(value, unit)
                        persistSizePrefs(text, unit)
                        if (requestConfig.mimeMode == PortalMimeMode.IMAGE_OR_PDF) {
                            when (rule.format) {
                                PortalRuleFormat.PDF -> outputAsPdf = true
                                PortalRuleFormat.JPEG -> outputAsPdf = false
                                PortalRuleFormat.AUTO -> Unit
                            }
                        }
                        scope.launch {
                            settingsRepository.setActivePortalSelection(portalId, rule.id)
                            settingsRepository.recordRecentTargetSize(rule.targetKb)
                        }
                    },
                    onSaveCustomPresetKb = { kb ->
                        scope.launch {
                            val res = settingsRepository.addCustomSizePreset(kb)
                            val msg = res.feedbackMessage ?: if (res.status == PresetMutationStatus.SUCCESS) {
                                "Saved $kb KB preset"
                            } else {
                                "Could not save preset"
                            }
                            Toast.makeText(this@PortalCaptureActivity, msg, Toast.LENGTH_SHORT).show()
                        }
                    },
                    onToggleOutputPdf = { wantPdf ->
                        outputAsPdf = wantPdf
                        val portalIdSnapshot = activePortalId
                        val ruleIdSnapshot = activePortalRuleId
                        if (portalIdSnapshot != null && ruleIdSnapshot != null) {
                            val activeRule = portalProfiles.find { it.id == portalIdSnapshot }?.rules?.find { it.id == ruleIdSnapshot }
                            val formatConflicts = activeRule != null && (
                                (activeRule.format == PortalRuleFormat.PDF && !wantPdf) ||
                                    (activeRule.format == PortalRuleFormat.JPEG && wantPdf)
                                )
                            if (formatConflicts) {
                                scope.launch { settingsRepository.setActivePortalSelection(portalIdSnapshot, null) }
                            }
                        }
                    },
                    onToggleAutoEnhance = { autoEnhance = it },
                    onToggleEnableLocalOcr = { enabled ->
                        enableLocalOcr = enabled
                        persistPortalOcrPref(enabled)
                    },
                    onToggleSaveCopyToDasmo = { saveCopyToDasmo = it },
                    onLaunchDocumentScanner = {
                        val options = GmsDocumentScannerOptions.Builder()
                            .setGalleryImportAllowed(true)
                            .setPageLimit(if (outputAsPdf) 15 else 2)
                            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
                            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
                            .build()
                        GmsDocumentScanning.getClient(options)
                            .getStartScanIntent(this@PortalCaptureActivity)
                            .addOnSuccessListener { sender ->
                                scannerLauncher.launch(IntentSenderRequest.Builder(sender).build())
                            }
                            .addOnFailureListener {
                                Toast.makeText(
                                    this@PortalCaptureActivity,
                                    "Smart scanner unavailable — opening Normal Camera...",
                                    Toast.LENGTH_SHORT
                                ).show()
                                val hasCam = ContextCompat.checkSelfPermission(
                                    this@PortalCaptureActivity,
                                    Manifest.permission.CAMERA
                                ) == PackageManager.PERMISSION_GRANTED
                                if (hasCam) startDirectCameraCapture()
                                else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                            }
                    },
                    onLaunchQuickCamera = {
                        val hasCam = ContextCompat.checkSelfPermission(
                            this@PortalCaptureActivity,
                            Manifest.permission.CAMERA
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasCam) {
                            startDirectCameraCapture()
                        } else {
                            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                        }
                    },
                    onPickPhoneFile = {
                        filePickerLauncher.launch(arrayOf("image/*", "application/pdf"))
                    },
                    onSelectRecentDoc = { doc ->
                        val localFile = File(doc.localFilePath)
                        if (!localFile.exists() || localFile.length() <= 0L) {
                            Toast.makeText(this@PortalCaptureActivity, "File not found on disk.", Toast.LENGTH_SHORT).show()
                        } else {
                            val isPdfDoc = doc.fileName.endsWith(".pdf", ignoreCase = true) ||
                                doc.localFilePath.endsWith(".pdf", ignoreCase = true) ||
                                fileStartsWithPdfMagic(localFile)
                            val smartBase = LocalDocumentOcrParser.buildLocalFileNameBase(
                                personName = doc.personName,
                                documentType = doc.documentType,
                                nameBeforeType = nameBeforeType
                            )
                            val source = if (isPdfDoc) {
                                ActivePortalSource.PdfDocument(
                                    pdfFile = localFile,
                                    baseName = smartBase,
                                    personName = doc.personName,
                                    documentType = doc.documentType
                                )
                            } else {
                                ActivePortalSource.ImagePages(
                                    files = listOf(localFile),
                                    baseName = smartBase,
                                    personName = doc.personName,
                                    documentType = doc.documentType
                                )
                            }
                            runCompressionFromSource(
                                source = source,
                                targetPdf = outputAsPdf,
                                targetKbBudget = safeTargetKb,
                                enhance = autoEnhance
                            )
                        }
                    },
                    onUpdateOutputBaseName = { newName ->
                        val current = stage as? PortalCaptureStage.Ready ?: return@PortalCaptureScreen
                        stage = current.copy(outputBaseName = newName)
                    },
                    onRecompressExistingSource = {
                        val src = activeSource ?: return@PortalCaptureScreen
                        runCompressionFromSource(
                            source = src,
                            targetPdf = outputAsPdf,
                            targetKbBudget = safeTargetKb,
                            enhance = autoEnhance
                        )
                    },
                    onSwitchBackToSource = {
                        compressionJob?.cancel()
                        activeSource = null
                        hasActiveSource = false
                        stage = PortalCaptureStage.ChoosingSource
                    },
                    onConfirmReturnOrShare = {
                        if (isFinalizing) return@PortalCaptureScreen
                        val ready = stage as? PortalCaptureStage.Ready ?: return@PortalCaptureScreen
                        isFinalizing = true
                        scope.launch {
                            try {
                                val finalFile = finalizeReadyFileForReturnOrSave(ready, saveHistoryToo = saveCopyToDasmo)
                                    ?: return@launch
                                val contentUri = FileProvider.getUriForFile(
                                    this@PortalCaptureActivity,
                                    "${packageName}.provider",
                                    finalFile
                                )
                                if (isPickerMode) {
                                    val resultIntent = Intent().apply {
                                        data = contentUri
                                        clipData = ClipData.newRawUri(finalFile.name, contentUri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    setResult(Activity.RESULT_OK, resultIntent)
                                    finish()
                                } else {
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = ready.outputMimeType
                                        putExtra(Intent.EXTRA_STREAM, contentUri)
                                        putExtra(Intent.EXTRA_SUBJECT, finalFile.name)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    startActivity(Intent.createChooser(shareIntent, "Upload / Share Sized File"))
                                }
                            } finally {
                                isFinalizing = false
                            }
                        }
                    },
                    onSaveCopyOnlyStandalone = {
                        if (isFinalizing) return@PortalCaptureScreen
                        val ready = stage as? PortalCaptureStage.Ready ?: return@PortalCaptureScreen
                        isFinalizing = true
                        scope.launch {
                            try {
                                val saved = finalizeReadyFileForReturnOrSave(ready, saveHistoryToo = true)
                                if (saved != null) {
                                    Toast.makeText(
                                        this@PortalCaptureActivity,
                                        "Saved ${saved.name} (${PortalCaptureSpec.formatReadableSize(saved.length())}) to Documents/Dasmo Scan",
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            } finally {
                                isFinalizing = false
                            }
                        }
                    },
                    onClose = {
                        if (isPickerMode) setResult(Activity.RESULT_CANCELED)
                        finish()
                    }
                )
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        compressionJob?.cancel()
        tempFilesToCleanup.forEach { f ->
            try { f.delete() } catch (_: Exception) {}
        }
    }

    private fun fileStartsWithPdfMagic(file: File): Boolean {
        return try {
            val header = ByteArray(4)
            val read = file.inputStream().use { it.read(header) }
            read == 4 && PortalCaptureSpec.isPdfMagicBytes(header)
        } catch (_: Exception) {
            false
        }
    }

    private fun pruneOldPortalExports() {
        val exportDir = File(filesDir, "portal_exports")
        if (!exportDir.exists()) return
        val cutoff = System.currentTimeMillis() - (24L * 60L * 60L * 1000L)
        exportDir.listFiles()?.forEach { child ->
            if (child.lastModified() < cutoff) {
                try { child.deleteRecursively() } catch (_: Exception) {}
            }
        }
    }

    private suspend fun decodePreviewBitmap(file: File): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val thumb = ImageProcessor.getOrCreateThumbnailFile(applicationContext, file.absolutePath) ?: file
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(thumb.absolutePath, bounds)
            var sample = 1
            while ((bounds.outWidth / sample) > 1200 || (bounds.outHeight / sample) > 1200) {
                sample *= 2
            }
            BitmapFactory.decodeFile(thumb.absolutePath, BitmapFactory.Options().apply {
                inSampleSize = sample
            })
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveDisplayName(uri: Uri): String {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = cursor.getString(idx)?.trim()
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        } catch (_: Exception) {}
        return uri.lastPathSegment?.substringAfterLast('/')?.trim()?.ifEmpty { "Document" } ?: "Document"
    }
}
