package com.example

import com.example.data.CompressionPresetSpec
import com.example.data.PortalSizeUnit
import com.example.data.PresetMutationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompressionPresetSpecTest {

    @Test
    fun defaultPresets_includeExactRequestedCyberCafeSizesSorted() {
        assertEquals(listOf(100, 200, 250, 500, 2000), CompressionPresetSpec.DEFAULT_PRESETS_KB)
    }

    @Test
    fun parseStoredPresets_handlesNullBlankCorruptAndUnorderedValues() {
        assertEquals(CompressionPresetSpec.DEFAULT_PRESETS_KB, CompressionPresetSpec.parseStoredPresets(null))
        assertEquals(CompressionPresetSpec.DEFAULT_PRESETS_KB, CompressionPresetSpec.parseStoredPresets("  "))
        assertEquals(CompressionPresetSpec.DEFAULT_PRESETS_KB, CompressionPresetSpec.parseStoredPresets("abc,-5,0,99999"))
        assertEquals(
            listOf(75, 150, 250, 2000),
            CompressionPresetSpec.parseStoredPresets("2000, 150, 75, 150, 250, 3")
        )
    }

    @Test
    fun serializeAndParseRoundTrip_preservesSortedDistinctPresets() {
        val serialized = CompressionPresetSpec.serializePresets(listOf(500, 100, 250, 100, 2000, 200))
        assertEquals("100,200,250,500,2000", serialized)
        assertEquals(
            listOf(100, 200, 250, 500, 2000),
            CompressionPresetSpec.parseStoredPresets(serialized)
        )
    }

    @Test
    fun addPreset_validatesBoundsDuplicatesAndMaxCapacity() {
        val initial = CompressionPresetSpec.DEFAULT_PRESETS_KB

        val added = CompressionPresetSpec.addPreset(initial, 150)
        assertEquals(PresetMutationStatus.SUCCESS, added.status)
        assertEquals(listOf(100, 150, 200, 250, 500, 2000), added.presets)

        val duplicate = CompressionPresetSpec.addPreset(added.presets, 250)
        assertEquals(PresetMutationStatus.ALREADY_EXISTS, duplicate.status)
        assertEquals(added.presets, duplicate.presets)

        val tooSmall = CompressionPresetSpec.addPreset(initial, 5)
        assertEquals(PresetMutationStatus.INVALID_RANGE, tooSmall.status)

        val tooLarge = CompressionPresetSpec.addPreset(initial, 30_000)
        assertEquals(PresetMutationStatus.INVALID_RANGE, tooLarge.status)

        val fullList = (1..CompressionPresetSpec.MAX_PRESET_COUNT).map { it * 50 }
        val overflow = CompressionPresetSpec.addPreset(fullList, 999)
        assertEquals(PresetMutationStatus.LIMIT_REACHED, overflow.status)
        assertEquals(fullList.size, overflow.presets.size)
    }

    @Test
    fun removePreset_preventsDeletingLastRemainingPreset() {
        val step1 = CompressionPresetSpec.removePreset(listOf(100, 250), 100)
        assertEquals(PresetMutationStatus.SUCCESS, step1.status)
        assertEquals(listOf(250), step1.presets)

        val step2 = CompressionPresetSpec.removePreset(step1.presets, 250)
        assertEquals(PresetMutationStatus.MIN_ONE_REQUIRED, step2.status)
        assertEquals(listOf(250), step2.presets)
    }

    @Test
    fun replacePreset_updatesValueSortedAndRejectsDuplicates() {
        val initial = listOf(100, 200, 250, 500, 2000)
        val edited = CompressionPresetSpec.replacePreset(initial, oldKb = 250, newKb = 300)
        assertEquals(PresetMutationStatus.SUCCESS, edited.status)
        assertEquals(listOf(100, 200, 300, 500, 2000), edited.presets)

        val conflict = CompressionPresetSpec.replacePreset(initial, oldKb = 250, newKb = 200)
        assertEquals(PresetMutationStatus.ALREADY_EXISTS, conflict.status)
        assertEquals(initial, conflict.presets)
    }

    @Test
    fun mergePortalPresets_prioritizesCustomKbPresetsAndAvoids2MbRedundancy() {
        val merged = CompressionPresetSpec.mergePortalPresets(listOf(100, 200, 250, 500, 2000))
        val labels = merged.map { it.label }
        assertEquals(
            listOf("100 KB", "200 KB", "250 KB", "500 KB", "2000 KB", "1 MB", "5 MB"),
            labels
        )
        val twoThousandPreset = merged.first { it.label == "2000 KB" }
        assertEquals(PortalSizeUnit.KB, twoThousandPreset.unit)
        assertTrue(twoThousandPreset.safeTargetKb in 1900..1980)
    }

    @Test
    fun recordRecentSize_keepsMostRecentFirstDeduplicatedAndBounded() {
        var recent = CompressionPresetSpec.parseRecentSizes(null)
        assertTrue(recent.isEmpty())

        recent = CompressionPresetSpec.recordRecentSize(recent, 200)
        recent = CompressionPresetSpec.recordRecentSize(recent, 150)
        recent = CompressionPresetSpec.recordRecentSize(recent, 1000)
        recent = CompressionPresetSpec.recordRecentSize(recent, 200) // moves 200 back to front cleanly
        assertEquals(listOf(200, 1000, 150), recent)

        recent = CompressionPresetSpec.recordRecentSize(recent, 300)
        recent = CompressionPresetSpec.recordRecentSize(recent, 500)
        recent = CompressionPresetSpec.recordRecentSize(recent, 750) // pushes oldest out at MAX_RECENT_SIZES_COUNT = 5
        assertEquals(listOf(750, 500, 300, 200, 1000), recent)

        val serialized = CompressionPresetSpec.serializeRecentSizes(recent)
        assertEquals(recent, CompressionPresetSpec.parseRecentSizes(serialized))
    }
}
