package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class PrintRenderOutcome(
    val bitmap: Bitmap,
    val protectedPortraitCount: Int
)

data class PrintPdfBuildResult(
    val outputFile: File,
    val pageCount: Int,
    val totalBytes: Long,
    val protectedPortraitCount: Int
)

object PrintSheetEngine {

    private val highQualityPaint = Paint(
        Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG
    )

    suspend fun importUriToPrintTempFiles(
        context: Context,
        uri: Uri,
        cacheSubDir: File,
        autoTrimMargins: Boolean = true,
        maxDimensionPx: Int = 2600,
        maxPdfPages: Int = 6
    ): List<File> = withContext(Dispatchers.IO) {
        val mime = try {
            context.contentResolver.getType(uri)?.lowercase()
        } catch (_: Exception) {
            null
        }
        val uriText = uri.toString().lowercase()
        val isPdf = mime == "application/pdf" || uriText.endsWith(".pdf")

        if (isPdf) {
            return@withContext renderPdfUriToPrintTempFiles(
                context = context,
                uri = uri,
                cacheSubDir = cacheSubDir,
                maxDimensionPx = maxDimensionPx,
                maxPdfPages = maxPdfPages
            )
        }

        val single = importUriToPrintTempFile(
            context = context,
            uri = uri,
            cacheSubDir = cacheSubDir,
            autoTrimMargins = autoTrimMargins,
            maxDimensionPx = maxDimensionPx
        )
        if (single != null) listOf(single) else emptyList()
    }

    private fun renderPdfUriToPrintTempFiles(
        context: Context,
        uri: Uri,
        cacheSubDir: File,
        maxDimensionPx: Int,
        maxPdfPages: Int
    ): List<File> {
        val tempPdf = File(cacheSubDir, "pdf_in_${UUID.randomUUID()}.pdf")
        val outputs = mutableListOf<File>()
        try {
            if (!cacheSubDir.exists()) cacheSubDir.mkdirs()
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempPdf).use { output ->
                    input.copyTo(output)
                }
            } ?: return emptyList()

            if (!tempPdf.exists() || tempPdf.length() <= 0L) return emptyList()

            android.os.ParcelFileDescriptor.open(
                tempPdf,
                android.os.ParcelFileDescriptor.MODE_READ_ONLY
            ).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val count = min(renderer.pageCount, maxPdfPages.coerceAtLeast(1))
                    for (i in 0 until count) {
                        renderer.openPage(i).use { page ->
                            val maxPageDim = max(page.width, page.height).coerceAtLeast(1)
                            val scale = (maxDimensionPx.toFloat() / maxPageDim.toFloat()).coerceIn(1f, 3.6f)
                            val outW = (page.width * scale).roundToInt().coerceIn(320, maxDimensionPx)
                            val outH = (page.height * scale).roundToInt().coerceIn(320, maxDimensionPx)
                            val pageBmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                            try {
                                Canvas(pageBmp).drawColor(0xFFFFFFFF.toInt())
                                page.render(pageBmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                val outFile = File(cacheSubDir, "print_pdf_p${i + 1}_${UUID.randomUUID()}.jpg")
                                FileOutputStream(outFile).use { fos ->
                                    pageBmp.compress(Bitmap.CompressFormat.JPEG, 96, fos)
                                }
                                if (outFile.exists() && outFile.length() > 0L) {
                                    outputs.add(outFile)
                                }
                            } finally {
                                if (!pageBmp.isRecycled) pageBmp.recycle()
                            }
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            t.printStackTrace()
        } finally {
            try { tempPdf.delete() } catch (_: Exception) {}
        }
        return outputs
    }

    suspend fun importUriToPrintTempFile(
        context: Context,
        uri: Uri,
        cacheSubDir: File,
        autoTrimMargins: Boolean = true,
        maxDimensionPx: Int = 2600
    ): File? = withContext(Dispatchers.IO) {
        var workingBmp = decodePrintBitmapFromUri(context, uri, maxDimensionPx) ?: return@withContext null
        try {
            if (autoTrimMargins) {
                val trimRect = detectSmartDocumentCropNorm(workingBmp)
                if (!trimRect.isFullImage()) {
                    val trimmed = cropNormalizedBitmap(workingBmp, trimRect)
                    if (trimmed != null && trimmed !== workingBmp) {
                        workingBmp.recycle()
                        workingBmp = trimmed
                    }
                }
            }
            if (!cacheSubDir.exists()) cacheSubDir.mkdirs()
            val outFile = File(cacheSubDir, "print_src_${UUID.randomUUID()}.jpg")
            FileOutputStream(outFile).use { fos ->
                workingBmp.compress(Bitmap.CompressFormat.JPEG, 96, fos)
            }
            if (outFile.exists() && outFile.length() > 0L) outFile else null
        } catch (e: Throwable) {
            e.printStackTrace()
            null
        } finally {
            if (!workingBmp.isRecycled) workingBmp.recycle()
        }
    }

    suspend fun copyScannerImageToPrintTempFile(
        context: Context,
        uri: Uri,
        cacheSubDir: File,
        maxDimensionPx: Int = 2800
    ): File? = withContext(Dispatchers.IO) {
        // Google ML Kit Document Scanner already produces a tightly cropped upright image;
        // normalize EXIF / resolution safely without re-trimming card edges.
        importUriToPrintTempFile(
            context = context,
            uri = uri,
            cacheSubDir = cacheSubDir,
            autoTrimMargins = false,
            maxDimensionPx = maxDimensionPx
        )
    }

    fun cleanupStalePrintCache(cacheSubDir: File, activePaths: Set<String>, maxAgeMs: Long = 24L * 60L * 60L * 1000L) {
        try {
            if (!cacheSubDir.exists()) return
            val cutoff = System.currentTimeMillis() - maxAgeMs
            cacheSubDir.listFiles()?.forEach { f ->
                if (f.isFile && f.absolutePath !in activePaths && f.lastModified() < cutoff) {
                    try { f.delete() } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {}
    }

    suspend fun cropAndRotateImageFile(
        sourcePath: String,
        cacheSubDir: File,
        cropRect: NormalizedCropRect,
        rotationDegrees: Int,
        maxDimensionPx: Int = 2600
    ): File? = withContext(Dispatchers.IO) {
        var base = decodePrintBitmapFromFile(sourcePath, maxDimensionPx) ?: return@withContext null
        try {
            val normalizedRot = ((rotationDegrees % 360) + 360) % 360
            if (normalizedRot != 0) {
                val matrix = Matrix().apply { postRotate(normalizedRot.toFloat()) }
                val rotated = Bitmap.createBitmap(base, 0, 0, base.width, base.height, matrix, true)
                if (rotated !== base) {
                    base.recycle()
                    base = rotated
                }
            }
            val safeCrop = cropRect.normalized(minSpan = 0.08f)
            if (!safeCrop.isFullImage()) {
                val cropped = cropNormalizedBitmap(base, safeCrop)
                if (cropped != null && cropped !== base) {
                    base.recycle()
                    base = cropped
                }
            }
            if (!cacheSubDir.exists()) cacheSubDir.mkdirs()
            val outFile = File(cacheSubDir, "print_edit_${UUID.randomUUID()}.jpg")
            FileOutputStream(outFile).use { fos ->
                base.compress(Bitmap.CompressFormat.JPEG, 96, fos)
            }
            if (outFile.exists() && outFile.length() > 0L) outFile else null
        } catch (e: Throwable) {
            e.printStackTrace()
            null
        } finally {
            if (!base.isRecycled) base.recycle()
        }
    }

    suspend fun rotateImageFile90(
        sourcePath: String,
        cacheSubDir: File,
        clockwise: Boolean = true
    ): File? = cropAndRotateImageFile(
        sourcePath = sourcePath,
        cacheSubDir = cacheSubDir,
        cropRect = NormalizedCropRect(),
        rotationDegrees = if (clockwise) 90 else 270
    )

    suspend fun autoTrimImageFileMargins(
        sourcePath: String,
        cacheSubDir: File
    ): Pair<File?, Boolean> = withContext(Dispatchers.IO) {
        val base = decodePrintBitmapFromFile(sourcePath, 2600) ?: return@withContext (null to false)
        try {
            val trimRect = detectSmartDocumentCropNorm(base)
            if (trimRect.isFullImage(epsilon = 0.015f)) {
                return@withContext (File(sourcePath) to false)
            }
            val cropped = cropNormalizedBitmap(base, trimRect) ?: return@withContext (File(sourcePath) to false)
            try {
                if (!cacheSubDir.exists()) cacheSubDir.mkdirs()
                val outFile = File(cacheSubDir, "print_trim_${UUID.randomUUID()}.jpg")
                FileOutputStream(outFile).use { fos ->
                    cropped.compress(Bitmap.CompressFormat.JPEG, 96, fos)
                }
                if (outFile.exists() && outFile.length() > 0L) {
                    outFile to true
                } else {
                    File(sourcePath) to false
                }
            } finally {
                if (cropped !== base && !cropped.isRecycled) cropped.recycle()
            }
        } catch (e: Throwable) {
            e.printStackTrace()
            File(sourcePath) to false
        } finally {
            if (!base.isRecycled) base.recycle()
        }
    }

    /**
     * Detects uniform border strips (e.g. black WhatsApp screenshot letterboxes, solid dark table
     * padding, or wide flat white margins) and returns a safe tight [NormalizedCropRect].
     * Returns full bounds when borders are non-uniform or content area would fall below 35%.
     */
    internal fun detectUniformBorderCropNorm(bitmap: Bitmap): NormalizedCropRect {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 64 || h < 64) return NormalizedCropRect()

        val rowSamplesX = 28
        val colSamplesY = 28

        fun isRowUniformEdge(y: Int): Boolean {
            var minLum = 255
            var maxLum = 0
            var maxSat = 0
            val pFirst = bitmap.getPixel(w / 8, y)
            val r0 = (pFirst shr 16) and 0xFF
            val g0 = (pFirst shr 8) and 0xFF
            val b0 = pFirst and 0xFF
            val lum0 = (299 * r0 + 587 * g0 + 114 * b0) / 1000
            // Must look like dark letterbox (< 42) or bright white/near-white flat margin (> 228)
            if (lum0 in 42..228) return false

            for (i in 1 until rowSamplesX - 1) {
                val x = (i * w) / rowSamplesX
                val p = bitmap.getPixel(x, y)
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                val lum = (299 * r + 587 * g + 114 * b) / 1000
                val sat = maxOf(r, g, b) - minOf(r, g, b)
                if (lum < minLum) minLum = lum
                if (lum > maxLum) maxLum = lum
                if (sat > maxSat) maxSat = sat
            }
            val lumRange = maxLum - minLum
            return lumRange <= 24 && maxSat <= 28 && (maxLum < 45 || minLum > 224)
        }

        fun isColUniformEdge(x: Int): Boolean {
            var minLum = 255
            var maxLum = 0
            var maxSat = 0
            val pFirst = bitmap.getPixel(x, h / 8)
            val r0 = (pFirst shr 16) and 0xFF
            val g0 = (pFirst shr 8) and 0xFF
            val b0 = pFirst and 0xFF
            val lum0 = (299 * r0 + 587 * g0 + 114 * b0) / 1000
            if (lum0 in 42..228) return false

            for (i in 1 until colSamplesY - 1) {
                val y = (i * h) / colSamplesY
                val p = bitmap.getPixel(x, y)
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                val lum = (299 * r + 587 * g + 114 * b) / 1000
                val sat = maxOf(r, g, b) - minOf(r, g, b)
                if (lum < minLum) minLum = lum
                if (lum > maxLum) maxLum = lum
                if (sat > maxSat) maxSat = sat
            }
            val lumRange = maxLum - minLum
            return lumRange <= 24 && maxSat <= 28 && (maxLum < 45 || minLum > 224)
        }

        val stepY = max(1, h / 220)
        val stepX = max(1, w / 220)

        var topPx = 0
        while (topPx < h * 0.35f && isRowUniformEdge(topPx)) {
            topPx += stepY
        }

        var bottomPx = h - 1
        while (bottomPx > h * 0.65f && isRowUniformEdge(bottomPx)) {
            bottomPx -= stepY
        }

        var leftPx = 0
        while (leftPx < w * 0.35f && isColUniformEdge(leftPx)) {
            leftPx += stepX
        }

        var rightPx = w - 1
        while (rightPx > w * 0.65f && isColUniformEdge(rightPx)) {
            rightPx -= stepX
        }

        val l = (leftPx.toFloat() / w.toFloat()).coerceIn(0f, 0.35f)
        val t = (topPx.toFloat() / h.toFloat()).coerceIn(0f, 0.35f)
        val r = ((rightPx + 1).toFloat() / w.toFloat()).coerceIn(0.65f, 1f)
        val b = ((bottomPx + 1).toFloat() / h.toFloat()).coerceIn(0.65f, 1f)

        val rect = NormalizedCropRect(l, t, r, b).normalized()
        // Never over-crop if detected region would cover < 35% of original frame
        if (rect.widthFraction * rect.heightFraction < 0.35f) {
            return NormalizedCropRect()
        }
        return rect
    }

    /**
     * Multi-signal document & ID card boundary detector:
     * 1. First trims solid black WhatsApp screenshot letterboxes & flat white borders cleanly.
     * 2. If still full-frame, analyzes a fast downsampled luminance/chromatic/gradient grid
     *    against the outer perimeter table/desk background so casual phone photos crop tightly
     *    around the ID card or document with a safe corner cushion.
     */
    internal fun detectSmartDocumentCropNorm(bitmap: Bitmap): NormalizedCropRect {
        val uniform = detectUniformBorderCropNorm(bitmap)
        if (!uniform.isFullImage(epsilon = 0.02f)) {
            return uniform
        }
        if (bitmap.width < 96 || bitmap.height < 96) {
            return NormalizedCropRect()
        }

        val gridW = 140
        val gridH = ((bitmap.height.toFloat() / bitmap.width.toFloat()) * gridW).roundToInt()
            .coerceIn(72, 200)
        val small = Bitmap.createScaledBitmap(bitmap, gridW, gridH, true)
        try {
            val pixels = IntArray(gridW * gridH)
            small.getPixels(pixels, 0, gridW, 0, 0, gridW, gridH)

            // Build outer 2-pixel ring background color profile
            var bgRSum = 0L
            var bgGSum = 0L
            var bgBSum = 0L
            var bgCount = 0
            for (y in 0 until gridH) {
                for (x in 0 until gridW) {
                    if (y < 2 || y >= gridH - 2 || x < 2 || x >= gridW - 2) {
                        val p = pixels[y * gridW + x]
                        bgRSum += (p shr 16) and 0xFF
                        bgGSum += (p shr 8) and 0xFF
                        bgBSum += p and 0xFF
                        bgCount++
                    }
                }
            }
            if (bgCount <= 0) return NormalizedCropRect()

            val bgR = (bgRSum / bgCount).toInt()
            val bgG = (bgGSum / bgCount).toInt()
            val bgB = (bgBSum / bgCount).toInt()
            val bgLum = (299 * bgR + 587 * bgG + 114 * bgB) / 1000

            // Measure perimeter uniformity: if border pixels themselves look crisp/colorful/varied like
            // document content already touching all edges, skip table-trim so nothing gets clipped!
            var bgDevSum = 0L
            for (y in 0 until gridH) {
                for (x in 0 until gridW) {
                    if (y < 2 || y >= gridH - 2 || x < 2 || x >= gridW - 2) {
                        val p = pixels[y * gridW + x]
                        val dr = abs(((p shr 16) and 0xFF) - bgR)
                        val dg = abs(((p shr 8) and 0xFF) - bgG)
                        val db = abs((p and 0xFF) - bgB)
                        bgDevSum += dr + dg + db
                    }
                }
            }
            val meanBgDeviation = bgDevSum.toFloat() / bgCount.toFloat()
            // Heavily cluttered perimeter (> 95 RGB sum diff) means photo is already tightly framed
            if (meanBgDeviation > 95f) {
                return NormalizedCropRect()
            }

            val colorDiffGate = max(48f, meanBgDeviation * 1.45f)
            val isForeground = BooleanArray(gridW * gridH)
            for (y in 1 until gridH - 1) {
                val rowOff = y * gridW
                for (x in 1 until gridW - 1) {
                    val p = pixels[rowOff + x]
                    val r = (p shr 16) and 0xFF
                    val g = (p shr 8) and 0xFF
                    val b = p and 0xFF
                    val lum = (299 * r + 587 * g + 114 * b) / 1000
                    val bgDist = (abs(r - bgR) + abs(g - bgG) + abs(b - bgB)).toFloat()

                    val pRight = pixels[rowOff + x + 1]
                    val pDown = pixels[(y + 1) * gridW + x]
                    val rR = (pRight shr 16) and 0xFF
                    val gR = (pRight shr 8) and 0xFF
                    val bR = pRight and 0xFF
                    val rD = (pDown shr 16) and 0xFF
                    val gD = (pDown shr 8) and 0xFF
                    val bD = pDown and 0xFF
                    val lumRight = (299 * rR + 587 * gR + 114 * bR) / 1000
                    val lumDown = (299 * rD + 587 * gD + 114 * bD) / 1000
                    val edgeStrength = abs(lum - lumRight) + abs(lum - lumDown)

                    // Bright card paper contrasting against dark/medium table OR crisp printed text/lines
                    val brightCardLift = (lum - bgLum >= 36 && lum >= 150)
                    isForeground[rowOff + x] = bgDist >= colorDiffGate || edgeStrength >= 26 || brightCardLift
                }
            }

            val rowRatios = FloatArray(gridH)
            for (y in 0 until gridH) {
                var hits = 0
                val rowOff = y * gridW
                for (x in 0 until gridW) {
                    if (isForeground[rowOff + x]) hits++
                }
                rowRatios[y] = hits.toFloat() / gridW.toFloat()
            }

            val colRatios = FloatArray(gridW)
            for (x in 0 until gridW) {
                var hits = 0
                for (y in 0 until gridH) {
                    if (isForeground[y * gridW + x]) hits++
                }
                colRatios[x] = hits.toFloat() / gridH.toFloat()
            }

            return PrintStudioSpec.computeSmartCropFromGridSignals(
                rowForegroundRatios = rowRatios,
                colForegroundRatios = colRatios
            )
        } finally {
            if (small !== bitmap && !small.isRecycled) {
                small.recycle()
            }
        }
    }

    private fun cropNormalizedBitmap(src: Bitmap, cropRect: NormalizedCropRect): Bitmap? {
        val norm = cropRect.normalized(minSpan = 0.08f)
        val x = (norm.left * src.width).roundToInt().coerceIn(0, src.width - 2)
        val y = (norm.top * src.height).roundToInt().coerceIn(0, src.height - 2)
        val w = (norm.widthFraction * src.width).roundToInt().coerceIn(2, src.width - x)
        val h = (norm.heightFraction * src.height).roundToInt().coerceIn(2, src.height - y)
        return Bitmap.createBitmap(src, x, y, w, h)
    }

    /**
     * Detects all human faces in the document/card and expands each face rectangle into a
     * full ID portrait box (head + hair + ears + neck + shoulders) in [src] pixel coordinates.
     */
    suspend fun detectPortraitBoxes(src: Bitmap): List<PrintSlotRect> = withContext(Dispatchers.Default) {
        val maxDetectDim = 1400
        val scale = if (max(src.width, src.height) > maxDetectDim) {
            maxDetectDim.toFloat() / max(src.width, src.height).toFloat()
        } else {
            1f
        }

        var detectBmp = src
        var allocatedDetectBmp = false
        val detectorOptions = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setMinFaceSize(0.025f)
            .build()
        val detector = FaceDetection.getClient(detectorOptions)

        try {
            if (scale < 0.99f) {
                val dw = (src.width * scale).roundToInt().coerceAtLeast(32)
                val dh = (src.height * scale).roundToInt().coerceAtLeast(32)
                detectBmp = Bitmap.createScaledBitmap(src, dw, dh, true)
                allocatedDetectBmp = detectBmp !== src
            }

            val inputImage = InputImage.fromBitmap(detectBmp, 0)
            val faces = detector.process(inputImage).await()
            if (faces.isEmpty()) return@withContext emptyList()

            val invScaleX = src.width.toFloat() / detectBmp.width.toFloat()
            val invScaleY = src.height.toFloat() / detectBmp.height.toFloat()

            faces.mapNotNull { face ->
                val box = face.boundingBox
                if (box.width() <= 0 || box.height() <= 0) return@mapNotNull null
                PrintStudioSpec.expandFaceRectToPortraitBox(
                    faceLeft = box.left * invScaleX,
                    faceTop = box.top * invScaleY,
                    faceRight = box.right * invScaleX,
                    faceBottom = box.bottom * invScaleY,
                    imageWidth = src.width,
                    imageHeight = src.height
                )
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            t.printStackTrace()
            emptyList()
        } finally {
            try { detector.close() } catch (_: Exception) {}
            if (allocatedDetectBmp && !detectBmp.isRecycled) {
                detectBmp.recycle()
            }
        }
    }

    /**
     * Print-grade enhancement with Selective Portrait Protection:
     * 1. Detects human faces/ID portraits on the raw card/document.
     * 2. Enhances the document paper, seals, QR codes, and text strokes for sharp physical printing.
     * 3. Composites the untouched, natural-tone portrait pixels back inside each expanded ID portrait box
     *    with a smooth feathered alpha transition so user photos NEVER bleach out, wash out, or blur!
     */
    suspend fun enhanceBitmapWithPhotoProtection(
        src: Bitmap,
        enhanceEnabled: Boolean,
        protectPhotoRegion: Boolean
    ): PrintRenderOutcome = withContext(Dispatchers.Default) {
        if (!enhanceEnabled) {
            return@withContext PrintRenderOutcome(bitmap = src, protectedPortraitCount = 0)
        }

        val portraitBoxes = if (protectPhotoRegion) detectPortraitBoxes(src) else emptyList()
        val enhanced = applyPrintDocumentEnhancement(src)

        if (portraitBoxes.isEmpty()) {
            return@withContext PrintRenderOutcome(bitmap = enhanced, protectedPortraitCount = 0)
        }

        val w = enhanced.width
        val h = enhanced.height
        val scaleX = w.toFloat() / src.width.toFloat()
        val scaleY = h.toFloat() / src.height.toFloat()

        // Ensure raw source matches enhanced dimensions (almost always 1:1 since cap is 2480)
        val rawAligned = if (src.width == w && src.height == h) {
            src
        } else {
            Bitmap.createScaledBitmap(src, w, h, true)
        }

        try {
            val scaledBoxes = portraitBoxes.map { b ->
                PrintSlotRect(
                    left = b.left * scaleX,
                    top = b.top * scaleY,
                    right = b.right * scaleX,
                    bottom = b.bottom * scaleY
                )
            }
            val featherPx = max(10f, min(w, h) * 0.014f)
            val minY = scaledBoxes.minOf { it.top }.toInt().coerceIn(0, h - 1)
            val maxY = scaledBoxes.maxOf { it.bottom }.roundToInt().coerceIn(minY, h - 1)
            val minX = scaledBoxes.minOf { it.left }.toInt().coerceIn(0, w - 1)
            val maxX = scaledBoxes.maxOf { it.right }.roundToInt().coerceIn(minX, w - 1)

            val rawRow = IntArray(w)
            val enhRow = IntArray(w)

            for (y in minY..maxY) {
                rawAligned.getPixels(rawRow, 0, w, 0, y, w, 1)
                enhanced.getPixels(enhRow, 0, w, 0, y, w, 1)
                for (x in minX..maxX) {
                    var keepWeight = 0f
                    val px = x.toFloat()
                    val py = y.toFloat()
                    for (box in scaledBoxes) {
                        val wBox = PrintStudioSpec.computeFeatheredBoxWeight(
                            px = px,
                            py = py,
                            box = box,
                            featherPx = featherPx
                        )
                        if (wBox > keepWeight) keepWeight = wBox
                        if (keepWeight >= 0.995f) break
                    }
                    if (keepWeight >= 0.995f) {
                        enhRow[x] = rawRow[x]
                    } else if (keepWeight > 0.005f) {
                        val rawP = rawRow[x]
                        val enhP = enhRow[x]
                        val rRaw = (rawP shr 16) and 0xFF
                        val gRaw = (rawP shr 8) and 0xFF
                        val bRaw = rawP and 0xFF

                        val rEnh = (enhP shr 16) and 0xFF
                        val gEnh = (enhP shr 8) and 0xFF
                        val bEnh = enhP and 0xFF

                        val inv = 1f - keepWeight
                        val rOut = (rRaw * keepWeight + rEnh * inv).roundToInt().coerceIn(0, 255)
                        val gOut = (gRaw * keepWeight + gEnh * inv).roundToInt().coerceIn(0, 255)
                        val bOut = (bRaw * keepWeight + bEnh * inv).roundToInt().coerceIn(0, 255)
                        enhRow[x] = (0xFF shl 24) or (rOut shl 16) or (gOut shl 8) or bOut
                    }
                }
                enhanced.setPixels(enhRow, 0, w, 0, y, w, 1)
            }

            PrintRenderOutcome(bitmap = enhanced, protectedPortraitCount = scaledBoxes.size)
        } finally {
            if (rawAligned !== src && !rawAligned.isRecycled) {
                rawAligned.recycle()
            }
        }
    }

    /**
     * High-clarity document enhancement designed for physical A4 printing:
     * - Suppresses camera grain on flat paper/card regions
     * - Cleanly brightens off-white/shadowed paper backgrounds without washing out colorful emblems/headers
     * - Deepens dark text strokes & QR codes for razor-sharp inkjet/laser print legibility
     */
    internal fun applyPrintDocumentEnhancement(src: Bitmap): Bitmap {
        val maxDim = 2500
        val working = if (src.width > maxDim || src.height > maxDim) {
            val scale = maxDim.toFloat() / max(src.width, src.height).toFloat()
            val sw = (src.width * scale).roundToInt().coerceAtLeast(1)
            val sh = (src.height * scale).roundToInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(src, sw, sh, true)
        } else {
            src
        }

        val w = working.width
        val h = working.height
        val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val rowIn = IntArray(w)
        val rowOut = IntArray(w)

        for (y in 0 until h) {
            working.getPixels(rowIn, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val p = rowIn[x]
                var r = (p shr 16) and 0xFF
                var g = (p shr 8) and 0xFF
                var b = p and 0xFF

                val maxC = maxOf(r, g, b)
                val minC = minOf(r, g, b)
                val sat = maxC - minC
                val lum = (299 * r + 587 * g + 114 * b) / 1000

                val pL = if (x > 0) rowIn[x - 1] else p
                val pR = if (x < w - 1) rowIn[x + 1] else p
                val rL = (pL shr 16) and 0xFF
                val gL = (pL shr 8) and 0xFF
                val bL = pL and 0xFF
                val rR = (pR shr 16) and 0xFF
                val gR = (pR shr 8) and 0xFF
                val bR = pR and 0xFF

                val diffL = abs(r - rL) + abs(g - gL) + abs(b - bL)
                val diffR = abs(r - rR) + abs(g - gR) + abs(b - bR)

                if (sat <= 26 && lum >= 165 && diffL <= 24 && diffR <= 24) {
                    // Clean hazy neutral paper/card white toward crisp bright print paper
                    val avgR = (rL + (r shl 1) + rR) shr 2
                    val avgG = (gL + (g shl 1) + gR) shr 2
                    val avgB = (bL + (b shl 1) + bR) shr 2
                    val paperLift = ((lum - 165).toFloat() / 90f).coerceIn(0f, 1f)
                    val targetWhite = 250
                    val liftBlend = 0.25f + 0.55f * paperLift
                    r = (avgR + (targetWhite - avgR) * liftBlend).roundToInt().coerceIn(0, 255)
                    g = (avgG + (targetWhite - avgG) * liftBlend).roundToInt().coerceIn(0, 255)
                    b = (avgB + (targetWhite - avgB) * liftBlend).roundToInt().coerceIn(0, 255)
                } else if (diffL <= 20 && diffR <= 20 && lum >= 120) {
                    // Smooth colorful flat tint / background cleanly while preserving authentic hues
                    r = (rL + (r shl 1) + rR) shr 2
                    g = (gL + (g shl 1) + gR) shr 2
                    b = (bL + (b shl 1) + bR) shr 2
                } else if (sat <= 28 && lum < 126) {
                    // Crisp dark text, numbers, signatures, and QR modules
                    val neighborLum = (299 * (rL + rR) + 587 * (gL + gR) + 114 * (bL + bR)) / 2000
                    val edgeBoost = if (neighborLum - lum > 22) 0.70f else 0.78f
                    val factor = edgeBoost + (1f - edgeBoost) * (lum.toFloat() / 126f)
                    r = (r * factor).roundToInt().coerceIn(0, 255)
                    g = (g * factor).roundToInt().coerceIn(0, 255)
                    b = (b * factor).roundToInt().coerceIn(0, 255)
                }

                rowOut[x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
            result.setPixels(rowOut, 0, w, 0, y, w, 1)
        }

        if (working !== src && !working.isRecycled) {
            working.recycle()
        }
        return result
    }

    /**
     * Renders a single [PrintSheetItem] onto a crisp white A4 canvas at [targetWidth] x [targetHeight].
     */
    suspend fun renderPrintSheetBitmap(
        sheet: PrintSheetItem,
        targetWidth: Int,
        targetHeight: Int,
        cardScalePreset: PrintCardScalePreset,
        enhanceEnabled: Boolean,
        protectPhotoRegion: Boolean,
        drawCardBorder: Boolean
    ): PrintRenderOutcome = withContext(Dispatchers.Default) {
        val a4Bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(a4Bitmap)
        canvas.drawColor(0xFFFFFFFF.toInt())

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0xFFC5CDD8.toInt()
            strokeWidth = max(1.5f, targetWidth * 0.0012f)
        }

        var totalProtectedFaces = 0

        suspend fun drawProcessedImageIntoSlot(imagePath: String?, slot: PrintSlotRect, showBorder: Boolean) {
            if (imagePath.isNullOrBlank()) return
            val maxSourceDim = max(slot.width, slot.height).roundToInt().coerceIn(720, 2500)
            val decoded = withContext(Dispatchers.IO) {
                decodePrintBitmapFromFile(imagePath, maxSourceDim)
            } ?: return

            var processed: Bitmap = decoded
            try {
                val outcome = enhanceBitmapWithPhotoProtection(
                    src = decoded,
                    enhanceEnabled = enhanceEnabled,
                    protectPhotoRegion = protectPhotoRegion
                )
                processed = outcome.bitmap
                totalProtectedFaces += outcome.protectedPortraitCount

                val drawRect = PrintStudioSpec.fitImageInsideSlot(processed.width, processed.height, slot)
                val destRectF = RectF(drawRect.left, drawRect.top, drawRect.right, drawRect.bottom)
                canvas.drawBitmap(processed, null, destRectF, highQualityPaint)
                if (showBorder) {
                    canvas.drawRect(destRectF, borderPaint)
                }
            } finally {
                if (processed !== decoded && !processed.isRecycled) {
                    processed.recycle()
                }
                if (!decoded.isRecycled) {
                    decoded.recycle()
                }
            }
        }

        when (sheet.layoutMode) {
            PrintSheetLayoutMode.ID_CARD_FRONT_BACK -> {
                val (frontSlot, backSlot) = PrintStudioSpec.computeIdCardPairSlots(
                    pageWidth = targetWidth,
                    pageHeight = targetHeight,
                    cardWidthFraction = cardScalePreset.widthFraction
                )
                drawProcessedImageIntoSlot(sheet.frontImagePath, frontSlot, showBorder = drawCardBorder)
                drawProcessedImageIntoSlot(sheet.backImagePath, backSlot, showBorder = drawCardBorder)
            }
            PrintSheetLayoutMode.SINGLE_CARD -> {
                val singleSlot = PrintStudioSpec.computeSingleCardSlot(
                    pageWidth = targetWidth,
                    pageHeight = targetHeight,
                    cardWidthFraction = cardScalePreset.widthFraction
                )
                val cardPath = sheet.frontImagePath ?: sheet.backImagePath
                drawProcessedImageIntoSlot(cardPath, singleSlot, showBorder = drawCardBorder)
            }
            PrintSheetLayoutMode.FULL_A4_PAGE -> {
                val a4Slot = PrintStudioSpec.computeFullA4Slot(
                    pageWidth = targetWidth,
                    pageHeight = targetHeight
                )
                val docPath = sheet.frontImagePath ?: sheet.backImagePath
                drawProcessedImageIntoSlot(docPath, a4Slot, showBorder = false)
            }
        }

        PrintRenderOutcome(bitmap = a4Bitmap, protectedPortraitCount = totalProtectedFaces)
    }

    /**
     * Generates a crisp 300 DPI multi-page print-ready A4 PDF without destructive KB compression.
     * Pages are encoded and recycled strictly one-by-one to prevent OOM on large jobs.
     */
    suspend fun buildPrintReadyA4Pdf(
        sheets: List<PrintSheetItem>,
        outputFile: File,
        cardScalePreset: PrintCardScalePreset = PrintCardScalePreset.LARGE_CLEAR,
        enhanceEnabled: Boolean = true,
        protectPhotoRegion: Boolean = true,
        drawCardBorder: Boolean = true,
        onProgress: (fraction: Float, statusLabel: String) -> Unit = { _, _ -> }
    ): PrintPdfBuildResult? = withContext(Dispatchers.IO) {
        val activeSheets = sheets.filter { it.hasAnyImage() }
        if (activeSheets.isEmpty()) return@withContext null

        val encodedPages = mutableListOf<DirectDctPdfEngine.EncodedPdfPage>()
        var totalProtectedFaces = 0

        for ((index, sheet) in activeSheets.withIndex()) {
            onProgress(
                0.08f + (index.toFloat() / activeSheets.size.toFloat()) * 0.80f,
                "Rendering A4 Page ${index + 1} of ${activeSheets.size} (300 DPI)..."
            )
            val rendered = renderPrintSheetBitmap(
                sheet = sheet,
                targetWidth = PrintStudioSpec.A4_PRINT_WIDTH_PX,
                targetHeight = PrintStudioSpec.A4_PRINT_HEIGHT_PX,
                cardScalePreset = cardScalePreset,
                enhanceEnabled = enhanceEnabled,
                protectPhotoRegion = protectPhotoRegion,
                drawCardBorder = drawCardBorder
            )
            totalProtectedFaces += rendered.protectedPortraitCount

            try {
                val baos = ByteArrayOutputStream(512 * 1024)
                rendered.bitmap.compress(
                    Bitmap.CompressFormat.JPEG,
                    PrintStudioSpec.PRINT_JPEG_QUALITY,
                    baos
                )
                val jpegBytes = baos.toByteArray()
                encodedPages.add(
                    DirectDctPdfEngine.EncodedPdfPage(
                        jpegBytes = jpegBytes,
                        widthPx = rendered.bitmap.width,
                        heightPx = rendered.bitmap.height,
                        qualityUsed = PrintStudioSpec.PRINT_JPEG_QUALITY,
                        isMonochromeOptimized = false
                    )
                )
            } finally {
                if (!rendered.bitmap.isRecycled) {
                    rendered.bitmap.recycle()
                }
            }
        }

        if (encodedPages.isEmpty()) return@withContext null
        onProgress(0.92f, "Assembling print-ready PDF...")
        val pdfBytes = DirectDctPdfEngine.assembleDirectDctPdfBytes(encodedPages)
        if (pdfBytes.isEmpty()) return@withContext null

        outputFile.parentFile?.mkdirs()
        FileOutputStream(outputFile).use { fos ->
            fos.write(pdfBytes)
        }
        if (!outputFile.exists() || outputFile.length() <= 0L) return@withContext null

        PrintPdfBuildResult(
            outputFile = outputFile,
            pageCount = encodedPages.size,
            totalBytes = outputFile.length(),
            protectedPortraitCount = totalProtectedFaces
        )
    }

    fun decodePrintBitmapFromFile(path: String, maxDimensionPx: Int): Bitmap? {
        return try {
            val file = File(path)
            if (!file.exists() || file.length() <= 0L) return null
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, opts)
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return null

            var inSampleSize = 1
            val maxRaw = max(opts.outWidth, opts.outHeight)
            while (maxRaw / (inSampleSize * 2) >= maxDimensionPx) {
                inSampleSize *= 2
            }

            opts.inJustDecodeBounds = false
            opts.inSampleSize = inSampleSize
            var bmp = BitmapFactory.decodeFile(path, opts) ?: return null

            val exifOrientation = try {
                ExifInterface(path).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } catch (_: Exception) {
                ExifInterface.ORIENTATION_NORMAL
            }
            bmp = applyExifTransform(bmp, exifOrientation)
            capBitmapDimension(bmp, maxDimensionPx)
        } catch (t: Throwable) {
            t.printStackTrace()
            null
        }
    }

    fun decodePrintBitmapFromUri(context: Context, uri: Uri, maxDimensionPx: Int): Bitmap? {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            }
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return null

            var inSampleSize = 1
            val maxRaw = max(opts.outWidth, opts.outHeight)
            while (maxRaw / (inSampleSize * 2) >= maxDimensionPx) {
                inSampleSize *= 2
            }

            opts.inJustDecodeBounds = false
            opts.inSampleSize = inSampleSize
            var bmp = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            } ?: return null

            val exifOrientation = try {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    ExifInterface(stream).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                } ?: ExifInterface.ORIENTATION_NORMAL
            } catch (_: Exception) {
                ExifInterface.ORIENTATION_NORMAL
            }
            bmp = applyExifTransform(bmp, exifOrientation)
            capBitmapDimension(bmp, maxDimensionPx)
        } catch (t: Throwable) {
            t.printStackTrace()
            null
        }
    }

    private fun applyExifTransform(src: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        var needsTransform = false
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> { matrix.postRotate(90f); needsTransform = true }
            ExifInterface.ORIENTATION_ROTATE_180 -> { matrix.postRotate(180f); needsTransform = true }
            ExifInterface.ORIENTATION_ROTATE_270 -> { matrix.postRotate(270f); needsTransform = true }
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> { matrix.preScale(-1f, 1f); needsTransform = true }
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> { matrix.preScale(1f, -1f); needsTransform = true }
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.preScale(-1f, 1f); needsTransform = true }
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.preScale(-1f, 1f); needsTransform = true }
        }
        if (!needsTransform) return src
        val transformed = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
        if (transformed !== src) {
            src.recycle()
        }
        return transformed
    }

    private fun capBitmapDimension(src: Bitmap, maxDimensionPx: Int): Bitmap {
        if (src.width <= maxDimensionPx && src.height <= maxDimensionPx) return src
        val scale = maxDimensionPx.toFloat() / max(src.width, src.height).toFloat()
        val nw = (src.width * scale).roundToInt().coerceAtLeast(1)
        val nh = (src.height * scale).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(src, nw, nh, true)
        if (scaled !== src) {
            src.recycle()
        }
        return scaled
    }
}
