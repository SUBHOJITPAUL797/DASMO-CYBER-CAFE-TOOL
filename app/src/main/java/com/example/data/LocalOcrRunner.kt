package com.example.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.example.network.DocumentAnalysisResult
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Reusable on-device ML Kit text recognizer + tilt-tolerant spatial row clustering +
 * 90/270/180 rotation retry, supporting both images and first-page PDF OCR across
 * HomeViewModel and PortalCaptureActivity.
 */
object LocalOcrRunner {

    private val sharedRecognizer: TextRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    suspend fun analyzeImageFile(imageFile: File): DocumentAnalysisResult = withContext(Dispatchers.IO) {
        if (!imageFile.exists() || imageFile.length() <= 0L) {
            return@withContext DocumentAnalysisResult("Unknown", "Document")
        }
        var bitmap: Bitmap? = null
        val deferredRecycle = AtomicBoolean(false)
        try {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(imageFile.absolutePath, options)
            if (options.outWidth <= 0 || options.outHeight <= 0) {
                return@withContext DocumentAnalysisResult("Unknown", "Document")
            }

            var inSampleSize = 1
            val reqWidth = 1600
            val reqHeight = 1600
            if (options.outHeight > reqHeight || options.outWidth > reqWidth) {
                val halfH = options.outHeight / 2
                val halfW = options.outWidth / 2
                while (halfH / inSampleSize >= reqHeight && halfW / inSampleSize >= reqWidth) {
                    inSampleSize *= 2
                }
            }
            options.inSampleSize = inSampleSize
            options.inJustDecodeBounds = false

            bitmap = BitmapFactory.decodeFile(imageFile.absolutePath, options)
                ?: return@withContext DocumentAnalysisResult("Unknown", "Document")

            val exifRotation = try {
                val exif = android.media.ExifInterface(imageFile.absolutePath)
                when (exif.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL)) {
                    android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } catch (_: Exception) {
                0
            }

            analyzeBitmapInternal(bitmap, exifRotation, deferredRecycle)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            DocumentAnalysisResult("Unknown", "Document")
        } finally {
            if (!deferredRecycle.get()) {
                try {
                    if (bitmap != null && !bitmap.isRecycled) bitmap.recycle()
                } catch (_: Exception) {}
            }
        }
    }

    /**
     * Renders Page 1 of a PDF on a white canvas (up to 1600 px) and runs the same
     * spatial row-clustered OCR + orientation retry pipeline as scanned photos.
     */
    suspend fun analyzePdfFirstPage(pdfFile: File): DocumentAnalysisResult = withContext(Dispatchers.IO) {
        if (!pdfFile.exists() || pdfFile.length() <= 0L) {
            return@withContext DocumentAnalysisResult("Unknown", "Document")
        }
        var bitmap: Bitmap? = null
        val deferredRecycle = AtomicBoolean(false)
        var pfd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        try {
            pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(pfd)
            if (renderer.pageCount <= 0) {
                return@withContext DocumentAnalysisResult("Unknown", "Document")
            }
            val page = renderer.openPage(0)
            try {
                if (page.width <= 0 || page.height <= 0) {
                    return@withContext DocumentAnalysisResult("Unknown", "Document")
                }
                val maxDim = max(page.width, page.height).toFloat()
                val scale = (1500f / maxDim).coerceIn(0.5f, 2.5f)
                val targetW = (page.width * scale).roundToInt().coerceIn(320, 1600)
                val targetH = (page.height * scale).roundToInt().coerceIn(320, 1600)
                val rendered = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                bitmap = rendered
                Canvas(rendered).drawColor(Color.WHITE)
                page.render(rendered, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            } finally {
                try { page.close() } catch (_: Exception) {}
            }
            // Close renderer/fd before OCR passes so file handle is freed promptly
            try { renderer.close() } catch (_: Exception) {}
            renderer = null
            try { pfd.close() } catch (_: Exception) {}
            pfd = null

            val bmp = bitmap ?: return@withContext DocumentAnalysisResult("Unknown", "Document")
            analyzeBitmapInternal(bmp, exifRotation = 0, deferredRecycle = deferredRecycle)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            DocumentAnalysisResult("Unknown", "Document")
        } finally {
            try { renderer?.close() } catch (_: Exception) {}
            try { pfd?.close() } catch (_: Exception) {}
            if (!deferredRecycle.get()) {
                try {
                    if (bitmap != null && !bitmap.isRecycled) bitmap.recycle()
                } catch (_: Exception) {}
            }
        }
    }

    private suspend fun analyzeBitmapInternal(
        bitmap: Bitmap,
        exifRotation: Int,
        deferredRecycle: AtomicBoolean
    ): DocumentAnalysisResult {
        fun scorePass(text: String, res: DocumentAnalysisResult): Int {
            var score = 0
            if (res.documentType != "Document") score += 45
            if (res.personName != "Unknown") score += 40
            score += text.count { it in 'a'..'z' || it in 'A'..'Z' }.coerceAtMost(35)
            return score
        }

        val (initialText, initialResult) = runPass(sharedRecognizer, bitmap, exifRotation, deferredRecycle)
        var bestResult = initialResult
        var bestScore = scorePass(initialText, initialResult)

        val initialLatinCount = initialText.count { it in 'a'..'z' || it in 'A'..'Z' }
        val needsRotationRetry = (initialResult.personName == "Unknown" && initialResult.documentType == "Document") ||
            initialLatinCount < 18

        if (needsRotationRetry) {
            val fallbackRotations = listOf(
                (exifRotation + 90) % 360,
                (exifRotation + 270) % 360,
                (exifRotation + 180) % 360
            )
            for (rot in fallbackRotations) {
                val (altText, altResult) = runPass(sharedRecognizer, bitmap, rot, deferredRecycle)
                val altScore = scorePass(altText, altResult)
                if (altScore > bestScore) {
                    bestScore = altScore
                    bestResult = altResult
                }
                if (bestResult.personName != "Unknown" && bestResult.documentType != "Document") {
                    break
                }
            }
        }

        return bestResult
    }

    private suspend fun runPass(
        recognizer: TextRecognizer,
        bitmap: Bitmap,
        rotationDegrees: Int,
        deferredRecycle: AtomicBoolean
    ): Pair<String, DocumentAnalysisResult> = suspendCancellableCoroutine { continuation ->
        val taskCompleted = AtomicBoolean(false)
        continuation.invokeOnCancellation {
            // If ML Kit task is still reading this bitmap asynchronously, defer recycle until onComplete
            if (!taskCompleted.get()) {
                deferredRecycle.set(true)
            }
        }

        try {
            val image = InputImage.fromBitmap(bitmap, rotationDegrees)
            recognizer.process(image)
                .addOnSuccessListener { visionText ->
                    taskCompleted.set(true)
                    if (!continuation.isActive) return@addOnSuccessListener
                    val allLines = visionText.textBlocks.flatMap { it.lines }
                    val lineHeights = allLines.mapNotNull { it.boundingBox?.height()?.takeIf { h -> h > 0 } }.sorted()
                    val medianHeight = if (lineHeights.isNotEmpty()) lineHeights[lineHeights.size / 2] else 24
                    val rowTolerancePx = (medianHeight * 0.65f).toInt().coerceIn(14, 44)

                    val linesByTop = allLines.sortedBy { it.boundingBox?.top ?: Int.MAX_VALUE }
                    val clusteredRows = mutableListOf<MutableList<com.google.mlkit.vision.text.Text.Line>>()
                    var currentRowAnchorTop: Int? = null
                    for (line in linesByTop) {
                        val top = line.boundingBox?.top
                        if (top == null || currentRowAnchorTop == null || abs(top - currentRowAnchorTop) > rowTolerancePx) {
                            clusteredRows.add(mutableListOf(line))
                            currentRowAnchorTop = top
                        } else {
                            clusteredRows.last().add(line)
                        }
                    }

                    val orderedText = clusteredRows
                        .flatMap { row -> row.sortedBy { it.boundingBox?.left ?: Int.MAX_VALUE } }
                        .map { it.text.trim() }
                        .filter { it.isNotEmpty() }
                        .joinToString("\n")
                        .ifBlank { visionText.text }

                    val parsed = try {
                        LocalDocumentOcrParser.extractDetails(orderedText)
                    } catch (_: Exception) {
                        DocumentAnalysisResult("Unknown", "Document")
                    }
                    continuation.resume(orderedText to parsed)
                }
                .addOnFailureListener {
                    taskCompleted.set(true)
                    if (continuation.isActive) {
                        continuation.resume("" to DocumentAnalysisResult("Unknown", "Document"))
                    }
                }
                .addOnCompleteListener {
                    taskCompleted.set(true)
                    if (deferredRecycle.get() && !bitmap.isRecycled) {
                        try { bitmap.recycle() } catch (_: Exception) {}
                    }
                }
        } catch (_: Throwable) {
            taskCompleted.set(true)
            if (continuation.isActive) {
                continuation.resume("" to DocumentAnalysisResult("Unknown", "Document"))
            }
        }
    }
}
