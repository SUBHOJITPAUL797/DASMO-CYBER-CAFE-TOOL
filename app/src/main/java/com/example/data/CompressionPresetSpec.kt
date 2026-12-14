package com.example.data

enum class PresetMutationStatus {
    SUCCESS,
    INVALID_RANGE,
    ALREADY_EXISTS,
    LIMIT_REACHED,
    MIN_ONE_REQUIRED,
    NOT_FOUND
}

data class PresetMutationResult(
    val presets: List<Int>,
    val status: PresetMutationStatus,
    val feedbackMessage: String? = null
)

/**
 * Pure-Kotlin manager for user-customizable Target Size (KB) quick presets.
 * Keeps presets sorted, deduplicated, within safe compression bounds, and never empty.
 */
object CompressionPresetSpec {
    const val MIN_PRESET_KB = 10
    const val MAX_PRESET_KB = 25_000
    const val MAX_PRESET_COUNT = 12
    const val MAX_RECENT_SIZES_COUNT = 5

    val DEFAULT_PRESETS_KB: List<Int> = listOf(100, 200, 250, 500, 2000)

    fun formatPresetLabel(kb: Int): String = "$kb KB"

    fun parseRecentSizes(rawCsv: String?): List<Int> {
        if (rawCsv.isNullOrBlank()) return emptyList()
        return rawCsv
            .split(',', ';', ' ')
            .mapNotNull { token -> token.trim().toIntOrNull() }
            .filter { it in MIN_PRESET_KB..MAX_PRESET_KB }
            .distinct()
            .take(MAX_RECENT_SIZES_COUNT)
    }

    fun serializeRecentSizes(sizes: Iterable<Int>): String =
        sizes
            .filter { it in MIN_PRESET_KB..MAX_PRESET_KB }
            .distinct()
            .take(MAX_RECENT_SIZES_COUNT)
            .joinToString(",")

    fun recordRecentSize(current: List<Int>, sizeKb: Int): List<Int> {
        val safeKb = sizeKb.coerceIn(MIN_PRESET_KB, MAX_PRESET_KB)
        val cleaned = current
            .filter { it in MIN_PRESET_KB..MAX_PRESET_KB && it != safeKb }
            .distinct()
        return (listOf(safeKb) + cleaned).take(MAX_RECENT_SIZES_COUNT)
    }

    fun normalizePresets(presets: Iterable<Int>): List<Int> {
        val cleaned = presets
            .filter { it in MIN_PRESET_KB..MAX_PRESET_KB }
            .distinct()
            .sorted()
            .take(MAX_PRESET_COUNT)
        return cleaned.ifEmpty { DEFAULT_PRESETS_KB }
    }

    fun parseStoredPresets(rawCsv: String?): List<Int> {
        if (rawCsv.isNullOrBlank()) return DEFAULT_PRESETS_KB
        val parsed = rawCsv
            .split(',', ';', ' ')
            .mapNotNull { token -> token.trim().toIntOrNull() }
        return normalizePresets(parsed)
    }

    fun serializePresets(presets: Iterable<Int>): String =
        normalizePresets(presets).joinToString(",")

    fun addPreset(current: List<Int>, candidateKb: Int?): PresetMutationResult {
        val base = normalizePresets(current)
        if (candidateKb == null || candidateKb !in MIN_PRESET_KB..MAX_PRESET_KB) {
            return PresetMutationResult(
                presets = base,
                status = PresetMutationStatus.INVALID_RANGE,
                feedbackMessage = "Enter a size between $MIN_PRESET_KB and $MAX_PRESET_KB KB."
            )
        }
        if (candidateKb in base) {
            return PresetMutationResult(
                presets = base,
                status = PresetMutationStatus.ALREADY_EXISTS,
                feedbackMessage = "$candidateKb KB is already in your presets."
            )
        }
        if (base.size >= MAX_PRESET_COUNT) {
            return PresetMutationResult(
                presets = base,
                status = PresetMutationStatus.LIMIT_REACHED,
                feedbackMessage = "Maximum $MAX_PRESET_COUNT presets allowed. Remove or edit one first."
            )
        }
        val updated = (base + candidateKb).sorted()
        return PresetMutationResult(
            presets = updated,
            status = PresetMutationStatus.SUCCESS,
            feedbackMessage = "Added $candidateKb KB preset."
        )
    }

    fun removePreset(current: List<Int>, targetKb: Int): PresetMutationResult {
        val base = normalizePresets(current)
        if (targetKb !in base) {
            return PresetMutationResult(
                presets = base,
                status = PresetMutationStatus.NOT_FOUND,
                feedbackMessage = "$targetKb KB preset not found."
            )
        }
        if (base.size <= 1) {
            return PresetMutationResult(
                presets = base,
                status = PresetMutationStatus.MIN_ONE_REQUIRED,
                feedbackMessage = "Keep at least 1 quick preset or tap Reset Defaults."
            )
        }
        val updated = base.filter { it != targetKb }
        return PresetMutationResult(
            presets = updated,
            status = PresetMutationStatus.SUCCESS,
            feedbackMessage = "Removed $targetKb KB preset."
        )
    }

    fun replacePreset(current: List<Int>, oldKb: Int, newKb: Int?): PresetMutationResult {
        val base = normalizePresets(current)
        if (oldKb !in base) {
            return PresetMutationResult(
                presets = base,
                status = PresetMutationStatus.NOT_FOUND,
                feedbackMessage = "$oldKb KB preset not found."
            )
        }
        if (newKb == null || newKb !in MIN_PRESET_KB..MAX_PRESET_KB) {
            return PresetMutationResult(
                presets = base,
                status = PresetMutationStatus.INVALID_RANGE,
                feedbackMessage = "Enter a size between $MIN_PRESET_KB and $MAX_PRESET_KB KB."
            )
        }
        if (newKb == oldKb) {
            return PresetMutationResult(presets = base, status = PresetMutationStatus.SUCCESS)
        }
        if (newKb in base) {
            return PresetMutationResult(
                presets = base,
                status = PresetMutationStatus.ALREADY_EXISTS,
                feedbackMessage = "$newKb KB is already in your presets."
            )
        }
        val updated = (base.filter { it != oldKb } + newKb).sorted()
        return PresetMutationResult(
            presets = updated,
            status = PresetMutationStatus.SUCCESS,
            feedbackMessage = "Updated $oldKb KB to $newKb KB."
        )
    }

    /**
     * Merges user's saved KB presets first, followed by extra MB quick limits from PortalCaptureSpec
     * whose decimal-KB value isn't already covered by a custom KB preset.
     */
    fun mergePortalPresets(
        customPresetsKb: List<Int>,
        basePresets: List<PortalSizePreset> = PortalCaptureSpec.PRESETS
    ): List<PortalSizePreset> {
        val normalizedCustom = normalizePresets(customPresetsKb)
        val customPortalPresets = normalizedCustom.map { kb ->
            PortalSizePreset(
                label = formatPresetLabel(kb),
                value = kb.toDouble(),
                unit = PortalSizeUnit.KB,
                safeTargetKb = PortalCaptureSpec.computeSafeTargetKb(kb.toDouble(), PortalSizeUnit.KB)
            )
        }
        val existingKbValues = normalizedCustom.toSet()
        val extraMbPresets = basePresets.filter { preset ->
            preset.unit == PortalSizeUnit.MB &&
                kotlin.math.round(preset.value * 1000.0).toInt() !in existingKbValues
        }
        return customPortalPresets + extraMbPresets
    }
}
