package com.example.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

@Serializable
enum class PortalRuleFormat(val shortLabel: String) {
    AUTO("Any"),
    JPEG("JPEG"),
    PDF("PDF")
}

@Serializable
data class PortalDocumentPreset(
    val id: String,
    val docName: String,
    val targetKb: Int,
    val format: PortalRuleFormat = PortalRuleFormat.AUTO
)

@Serializable
data class PortalProfile(
    val id: String,
    val portalName: String,
    val rules: List<PortalDocumentPreset> = emptyList()
)

enum class PortalPresetMutationStatus {
    SUCCESS,
    EMPTY_NAME,
    INVALID_SIZE,
    DUPLICATE_NAME,
    LIMIT_REACHED,
    NOT_FOUND
}

data class PortalPresetMutationResult(
    val profiles: List<PortalProfile>,
    val status: PortalPresetMutationStatus,
    val affectedPortalId: String? = null,
    val affectedRuleId: String? = null,
    val feedbackMessage: String? = null
)

/**
 * Pure-Kotlin manager for Portal-based Document Presets (e.g., e-District -> Aadhaar 150 KB,
 * Income Certificate 200 KB, Photo 1 MB, Other Documents 1 MB).
 */
object PortalPresetSpec {
    const val MAX_PORTALS = 20
    const val MAX_RULES_PER_PORTAL = 20

    val SUGGESTED_DOCUMENT_NAMES = listOf(
        "Aadhaar Card",
        "Income Certificate",
        "Caste Certificate",
        "Domicile",
        "Photo",
        "Signature",
        "Marksheet",
        "PAN Card",
        "Other Documents"
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun formatCompactSize(kb: Int): String {
        val safe = kb.coerceIn(CompressionPresetSpec.MIN_PRESET_KB, CompressionPresetSpec.MAX_PRESET_KB)
        return if (safe >= 1000 && safe % 1000 == 0) {
            "${safe / 1000} MB"
        } else {
            "$safe KB"
        }
    }

    fun formatDetailedSize(kb: Int): String {
        val safe = kb.coerceIn(CompressionPresetSpec.MIN_PRESET_KB, CompressionPresetSpec.MAX_PRESET_KB)
        return if (safe >= 1000 && safe % 1000 == 0) {
            "${safe / 1000} MB ($safe KB)"
        } else {
            "$safe KB"
        }
    }

    fun parseProfiles(rawJson: String?): List<PortalProfile> {
        if (rawJson.isNullOrBlank()) return emptyList()
        return runCatching {
            val decoded = json.decodeFromString<List<PortalProfile>>(rawJson)
            normalizeProfiles(decoded)
        }.getOrDefault(emptyList())
    }

    fun serializeProfiles(profiles: List<PortalProfile>): String {
        val clean = normalizeProfiles(profiles)
        return json.encodeToString(clean)
    }

    fun normalizeProfiles(profiles: List<PortalProfile>): List<PortalProfile> {
        val seenPortals = mutableSetOf<String>()
        return profiles.mapNotNull { portal ->
            val trimmedPortal = portal.portalName.trim().take(40)
            if (trimmedPortal.isEmpty()) return@mapNotNull null
            val portalKey = trimmedPortal.lowercase()
            if (!seenPortals.add(portalKey)) return@mapNotNull null

            val seenDocs = mutableSetOf<String>()
            val cleanRules = portal.rules.mapNotNull { rule ->
                val trimmedDoc = rule.docName.trim().take(48)
                if (trimmedDoc.isEmpty()) return@mapNotNull null
                val docKey = trimmedDoc.lowercase()
                if (!seenDocs.add(docKey)) return@mapNotNull null
                PortalDocumentPreset(
                    id = rule.id.ifBlank { UUID.randomUUID().toString() },
                    docName = trimmedDoc,
                    targetKb = rule.targetKb.coerceIn(
                        CompressionPresetSpec.MIN_PRESET_KB,
                        CompressionPresetSpec.MAX_PRESET_KB
                    ),
                    format = rule.format
                )
            }.take(MAX_RULES_PER_PORTAL)

            PortalProfile(
                id = portal.id.ifBlank { UUID.randomUUID().toString() },
                portalName = trimmedPortal,
                rules = cleanRules
            )
        }.take(MAX_PORTALS)
    }

    fun addPortal(
        current: List<PortalProfile>,
        portalName: String,
        generatedId: String = UUID.randomUUID().toString()
    ): PortalPresetMutationResult {
        val clean = normalizeProfiles(current)
        val trimmed = portalName.trim().take(40)
        if (trimmed.isEmpty()) {
            return PortalPresetMutationResult(
                profiles = clean,
                status = PortalPresetMutationStatus.EMPTY_NAME,
                feedbackMessage = "Enter a portal name (e.g. e-District or SSC)."
            )
        }
        if (clean.any { it.portalName.equals(trimmed, ignoreCase = true) }) {
            return PortalPresetMutationResult(
                profiles = clean,
                status = PortalPresetMutationStatus.DUPLICATE_NAME,
                feedbackMessage = "\"$trimmed\" already exists."
            )
        }
        if (clean.size >= MAX_PORTALS) {
            return PortalPresetMutationResult(
                profiles = clean,
                status = PortalPresetMutationStatus.LIMIT_REACHED,
                feedbackMessage = "Maximum $MAX_PORTALS portals allowed."
            )
        }
        val created = PortalProfile(id = generatedId, portalName = trimmed, rules = emptyList())
        return PortalPresetMutationResult(
            profiles = clean + created,
            status = PortalPresetMutationStatus.SUCCESS,
            affectedPortalId = created.id,
            feedbackMessage = "Created portal \"$trimmed\"."
        )
    }

    fun renamePortal(
        current: List<PortalProfile>,
        portalId: String,
        newName: String
    ): PortalPresetMutationResult {
        val clean = normalizeProfiles(current)
        val trimmed = newName.trim().take(40)
        if (trimmed.isEmpty()) {
            return PortalPresetMutationResult(
                profiles = clean,
                status = PortalPresetMutationStatus.EMPTY_NAME,
                feedbackMessage = "Portal name cannot be empty."
            )
        }
        val target = clean.find { it.id == portalId }
            ?: return PortalPresetMutationResult(
                profiles = clean,
                status = PortalPresetMutationStatus.NOT_FOUND,
                feedbackMessage = "Portal not found."
            )
        if (clean.any { it.id != portalId && it.portalName.equals(trimmed, ignoreCase = true) }) {
            return PortalPresetMutationResult(
                profiles = clean,
                status = PortalPresetMutationStatus.DUPLICATE_NAME,
                feedbackMessage = "\"$trimmed\" already exists."
            )
        }
        val updated = clean.map { if (it.id == portalId) it.copy(portalName = trimmed) else it }
        return PortalPresetMutationResult(
            profiles = updated,
            status = PortalPresetMutationStatus.SUCCESS,
            affectedPortalId = target.id,
            feedbackMessage = "Renamed to \"$trimmed\"."
        )
    }

    fun removePortal(
        current: List<PortalProfile>,
        portalId: String
    ): PortalPresetMutationResult {
        val clean = normalizeProfiles(current)
        val target = clean.find { it.id == portalId }
            ?: return PortalPresetMutationResult(
                profiles = clean,
                status = PortalPresetMutationStatus.NOT_FOUND,
                feedbackMessage = "Portal not found."
            )
        return PortalPresetMutationResult(
            profiles = clean.filterNot { it.id == portalId },
            status = PortalPresetMutationStatus.SUCCESS,
            affectedPortalId = portalId,
            feedbackMessage = "Removed portal \"${target.portalName}\"."
        )
    }

    fun upsertDocumentRule(
        current: List<PortalProfile>,
        portalId: String,
        ruleId: String?,
        docName: String,
        targetKb: Int?,
        format: PortalRuleFormat = PortalRuleFormat.AUTO,
        generatedRuleId: String = UUID.randomUUID().toString()
    ): PortalPresetMutationResult {
        val clean = normalizeProfiles(current)
        val portal = clean.find { it.id == portalId }
            ?: return PortalPresetMutationResult(
                profiles = clean,
                status = PortalPresetMutationStatus.NOT_FOUND,
                feedbackMessage = "Portal not found."
            )
        val trimmedDoc = docName.trim().take(48)
        if (trimmedDoc.isEmpty()) {
            return PortalPresetMutationResult(
                profiles = clean,
                status = PortalPresetMutationStatus.EMPTY_NAME,
                feedbackMessage = "Enter a document name (e.g. Aadhaar Card)."
            )
        }
        if (targetKb == null || targetKb !in CompressionPresetSpec.MIN_PRESET_KB..CompressionPresetSpec.MAX_PRESET_KB) {
            return PortalPresetMutationResult(
                profiles = clean,
                status = PortalPresetMutationStatus.INVALID_SIZE,
                feedbackMessage = "Enter a limit between ${CompressionPresetSpec.MIN_PRESET_KB} and ${CompressionPresetSpec.MAX_PRESET_KB} KB."
            )
        }
        val existingRule = ruleId?.let { id -> portal.rules.find { it.id == id } }
        if (portal.rules.any { it.id != existingRule?.id && it.docName.equals(trimmedDoc, ignoreCase = true) }) {
            return PortalPresetMutationResult(
                profiles = clean,
                status = PortalPresetMutationStatus.DUPLICATE_NAME,
                feedbackMessage = "\"$trimmedDoc\" already exists in ${portal.portalName}."
            )
        }
        if (existingRule == null && portal.rules.size >= MAX_RULES_PER_PORTAL) {
            return PortalPresetMutationResult(
                profiles = clean,
                status = PortalPresetMutationStatus.LIMIT_REACHED,
                feedbackMessage = "Maximum $MAX_RULES_PER_PORTAL documents per portal."
            )
        }

        val finalRuleId = existingRule?.id ?: generatedRuleId
        val newRule = PortalDocumentPreset(
            id = finalRuleId,
            docName = trimmedDoc,
            targetKb = targetKb,
            format = format
        )
        val updatedRules = if (existingRule != null) {
            portal.rules.map { if (it.id == existingRule.id) newRule else it }
        } else {
            portal.rules + newRule
        }
        val updatedProfiles = clean.map { if (it.id == portalId) it.copy(rules = updatedRules) else it }
        return PortalPresetMutationResult(
            profiles = updatedProfiles,
            status = PortalPresetMutationStatus.SUCCESS,
            affectedPortalId = portalId,
            affectedRuleId = finalRuleId,
            feedbackMessage = "${if (existingRule != null) "Updated" else "Added"} $trimmedDoc (${formatCompactSize(targetKb)})."
        )
    }

    fun removeDocumentRule(
        current: List<PortalProfile>,
        portalId: String,
        ruleId: String
    ): PortalPresetMutationResult {
        val clean = normalizeProfiles(current)
        val portal = clean.find { it.id == portalId }
            ?: return PortalPresetMutationResult(
                profiles = clean,
                status = PortalPresetMutationStatus.NOT_FOUND,
                feedbackMessage = "Portal not found."
            )
        val targetRule = portal.rules.find { it.id == ruleId }
            ?: return PortalPresetMutationResult(
                profiles = clean,
                status = PortalPresetMutationStatus.NOT_FOUND,
                feedbackMessage = "Document rule not found."
            )
        val updatedProfiles = clean.map {
            if (it.id == portalId) it.copy(rules = portal.rules.filterNot { r -> r.id == ruleId }) else it
        }
        return PortalPresetMutationResult(
            profiles = updatedProfiles,
            status = PortalPresetMutationStatus.SUCCESS,
            affectedPortalId = portalId,
            affectedRuleId = ruleId,
            feedbackMessage = "Removed ${targetRule.docName}."
        )
    }

    fun addStarterEDistrictProfile(current: List<PortalProfile>): PortalPresetMutationResult {
        val clean = normalizeProfiles(current)
        val baseName = "e-District"
        val resolvedName = if (clean.none { it.portalName.equals(baseName, ignoreCase = true) }) {
            baseName
        } else {
            "$baseName (${clean.size + 1})"
        }
        if (clean.size >= MAX_PORTALS) {
            return PortalPresetMutationResult(
                profiles = clean,
                status = PortalPresetMutationStatus.LIMIT_REACHED,
                feedbackMessage = "Maximum $MAX_PORTALS portals allowed."
            )
        }
        val starter = PortalProfile(
            id = "portal_edistrict_${UUID.randomUUID().toString().take(6)}",
            portalName = resolvedName,
            rules = listOf(
                PortalDocumentPreset(
                    id = UUID.randomUUID().toString(),
                    docName = "Aadhaar Card",
                    targetKb = 150,
                    format = PortalRuleFormat.PDF
                ),
                PortalDocumentPreset(
                    id = UUID.randomUUID().toString(),
                    docName = "Income Certificate",
                    targetKb = 200,
                    format = PortalRuleFormat.PDF
                ),
                PortalDocumentPreset(
                    id = UUID.randomUUID().toString(),
                    docName = "Photo",
                    targetKb = 1000,
                    format = PortalRuleFormat.JPEG
                ),
                PortalDocumentPreset(
                    id = UUID.randomUUID().toString(),
                    docName = "Other Documents",
                    targetKb = 1000,
                    format = PortalRuleFormat.PDF
                )
            )
        )
        return PortalPresetMutationResult(
            profiles = clean + starter,
            status = PortalPresetMutationStatus.SUCCESS,
            affectedPortalId = starter.id,
            feedbackMessage = "Loaded \"$resolvedName\" with 4 ready document presets."
        )
    }
}
