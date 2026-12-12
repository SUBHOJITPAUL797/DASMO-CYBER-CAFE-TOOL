package com.example.data

enum class PortalMimeMode {
    IMAGE_ONLY,
    PDF_ONLY,
    IMAGE_OR_PDF
}

data class PortalRequestConfig(
    val mimeMode: PortalMimeMode,
    val defaultOutputAsPdf: Boolean,
    val allowMultiple: Boolean
)

enum class PortalSizeUnit {
    KB,
    MB
}

data class PortalSizePreset(
    val label: String,
    val value: Double,
    val unit: PortalSizeUnit,
    val safeTargetKb: Int
)

/**
 * Pure-Kotlin Portal Direct-Size Capture specification & math helpers.
 * Tested independently on JVM so browser MIME negotiation and decimal/binary MB bounds stay exact.
 */
object PortalCaptureSpec {

    val PRESETS: List<PortalSizePreset> = listOf(
        PortalSizePreset("50 KB", 50.0, PortalSizeUnit.KB, safeTargetKb = 48),
        PortalSizePreset("100 KB", 100.0, PortalSizeUnit.KB, safeTargetKb = 96),
        PortalSizePreset("200 KB", 200.0, PortalSizeUnit.KB, safeTargetKb = 194),
        PortalSizePreset("300 KB", 300.0, PortalSizeUnit.KB, safeTargetKb = 292),
        PortalSizePreset("500 KB", 500.0, PortalSizeUnit.KB, safeTargetKb = 485),
        PortalSizePreset("1 MB", 1.0, PortalSizeUnit.MB, safeTargetKb = 980),
        PortalSizePreset("2 MB", 2.0, PortalSizeUnit.MB, safeTargetKb = 1950),
        PortalSizePreset("5 MB", 5.0, PortalSizeUnit.MB, safeTargetKb = 4875)
    )

    /**
     * Parses Chrome / Android `<input type="file">` / `ACTION_GET_CONTENT` / `ACTION_PICK`
     * MIME constraints (including comma-separated strings and `.pdf`/`.jpg` file extensions)
     * so Image-only websites receive JPEG and PDF-only websites receive PDF.
     */
    fun parsePortalRequestConfig(
        intentType: String?,
        extraMimeTypes: Array<String>?,
        allowMultiple: Boolean = false
    ): PortalRequestConfig {
        val rawEntries = buildList {
            if (!intentType.isNullOrBlank()) add(intentType)
            extraMimeTypes?.forEach { mime ->
                if (mime.isNotBlank()) add(mime)
            }
        }

        val candidates = rawEntries
            .flatMap { it.split(',', ';') }
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }

        if (candidates.isEmpty()) {
            return PortalRequestConfig(
                mimeMode = PortalMimeMode.IMAGE_OR_PDF,
                defaultOutputAsPdf = false,
                allowMultiple = allowMultiple
            )
        }

        val hasWildcard = candidates.any { it == "*/*" || it == "*" }
        val hasImage = hasWildcard || candidates.any { token ->
            token == "image" ||
                token.startsWith("image/") ||
                token == ".jpg" ||
                token == ".jpeg" ||
                token == ".png" ||
                token == ".webp" ||
                token == ".heic" ||
                token == ".bmp" ||
                token == ".gif"
        }
        val hasPdf = hasWildcard || candidates.any { token ->
            token == "application/pdf" ||
                token == "application/x-pdf" ||
                token == "application/*" ||
                token == ".pdf" ||
                token == "pdf"
        }

        val mimeMode = when {
            hasImage && !hasPdf -> PortalMimeMode.IMAGE_ONLY
            hasPdf && !hasImage -> PortalMimeMode.PDF_ONLY
            else -> PortalMimeMode.IMAGE_OR_PDF
        }

        return PortalRequestConfig(
            mimeMode = mimeMode,
            defaultOutputAsPdf = mimeMode == PortalMimeMode.PDF_ONLY,
            allowMultiple = allowMultiple
        )
    }

    /**
     * Inspects the first bytes of an incoming stream/file for `%PDF-` magic signature so files
     * without extensions (common from WhatsApp / Chrome downloads) are classified reliably.
     */
    fun isPdfMagicBytes(headerBytes: ByteArray?): Boolean {
        if (headerBytes == null || headerBytes.size < 4) return false
        return headerBytes[0] == 0x25.toByte() && // '%'
            headerBytes[1] == 0x50.toByte() && // 'P'
            headerBytes[2] == 0x44.toByte() && // 'D'
            headerBytes[3] == 0x46.toByte() // 'F'
    }

    /**
     * Computes a safe KiB compression budget that satisfies BOTH decimal (1 MB = 1,000,000 B)
     * and binary (1 MiB = 1,048,576 B) website upload validators, with a small header safety margin.
     */
    fun computeSafeTargetKb(value: Double, unit: PortalSizeUnit): Int {
        if (!value.isFinite() || value <= 0.0) return 194
        return when (unit) {
            PortalSizeUnit.KB -> {
                val raw = value.toInt()
                when {
                    raw >= 250 -> (raw * 0.975).toInt().coerceIn(20, 25_000)
                    raw >= 60 -> (raw - 4).coerceAtLeast(15)
                    raw >= 25 -> (raw - 2).coerceAtLeast(15)
                    else -> raw.coerceIn(15, 25_000)
                }
            }
            PortalSizeUnit.MB -> {
                // 975 KiB = 998,400 bytes -> strictly under both 1,000,000 B (decimal MB) and 1,048,576 B (binary MiB)
                (value * 975.0).toInt().coerceIn(20, 25_000)
            }
        }
    }

    fun formatReadableSize(bytes: Long): String {
        if (bytes < 0L) return "0 KB"
        val kb = bytes / 1024.0
        return if (kb >= 1000.0) {
            val mb = bytes / (1024.0 * 1024.0)
            String.format(java.util.Locale.US, "%.2f MB", mb)
        } else {
            String.format(java.util.Locale.US, "%.1f KB", kb)
        }
    }

    fun formatTargetLimitLabel(value: Double, unit: PortalSizeUnit): String {
        val cleanNum = if (value % 1.0 == 0.0) {
            value.toInt().toString()
        } else {
            String.format(java.util.Locale.US, "%.1f", value)
        }
        return "$cleanNum ${unit.name}"
    }

    /**
     * Smoothly translates the custom size input text when the user switches between KB and MB,
     * avoiding nonsensical numbers like "200 MB" after having "200 KB" selected.
     */
    fun convertTargetBetweenUnits(
        currentText: String,
        fromUnit: PortalSizeUnit,
        toUnit: PortalSizeUnit
    ): String {
        if (fromUnit == toUnit) return currentText
        val parsed = currentText.toDoubleOrNull() ?: return if (toUnit == PortalSizeUnit.MB) "2" else "200"
        if (!parsed.isFinite() || parsed <= 0.0) {
            return if (toUnit == PortalSizeUnit.MB) "2" else "200"
        }
        return if (fromUnit == PortalSizeUnit.KB && toUnit == PortalSizeUnit.MB) {
            val mbVal = (parsed / 1000.0).coerceIn(0.5, 25.0)
            // Snap close-to-integer MB cleanly, else 1 decimal
            val rounded = kotlin.math.round(mbVal * 10.0) / 10.0
            if (rounded % 1.0 == 0.0) rounded.toInt().toString()
            else String.format(java.util.Locale.US, "%.1f", rounded)
        } else {
            val kbVal = kotlin.math.round(parsed * 1000.0).toInt().coerceIn(20, 25_000)
            kbVal.toString()
        }
    }
}
