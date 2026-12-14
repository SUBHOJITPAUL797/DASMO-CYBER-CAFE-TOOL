package com.example

import com.example.data.PortalPresetMutationStatus
import com.example.data.PortalPresetSpec
import com.example.data.PortalRuleFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PortalPresetSpecTest {

    @Test
    fun addPortalAndDocumentRules_supportsEDistrictWorkflowAndRoundTripsJson() {
        val step1 = PortalPresetSpec.addPortal(emptyList(), "e-District", generatedId = "p1")
        assertEquals(PortalPresetMutationStatus.SUCCESS, step1.status)
        assertEquals(1, step1.profiles.size)

        val step2 = PortalPresetSpec.upsertDocumentRule(
            current = step1.profiles,
            portalId = "p1",
            ruleId = null,
            docName = "Aadhaar Card",
            targetKb = 150,
            format = PortalRuleFormat.PDF,
            generatedRuleId = "r1"
        )
        assertEquals(PortalPresetMutationStatus.SUCCESS, step2.status)

        val step3 = PortalPresetSpec.upsertDocumentRule(
            current = step2.profiles,
            portalId = "p1",
            ruleId = null,
            docName = "Income Certificate",
            targetKb = 200,
            format = PortalRuleFormat.PDF,
            generatedRuleId = "r2"
        )
        val step4 = PortalPresetSpec.upsertDocumentRule(
            current = step3.profiles,
            portalId = "p1",
            ruleId = null,
            docName = "Photo",
            targetKb = 1000,
            format = PortalRuleFormat.JPEG,
            generatedRuleId = "r3"
        )

        val encoded = PortalPresetSpec.serializeProfiles(step4.profiles)
        val decoded = PortalPresetSpec.parseProfiles(encoded)
        assertEquals(1, decoded.size)
        assertEquals("e-District", decoded.first().portalName)
        assertEquals(3, decoded.first().rules.size)
        assertEquals("1 MB", PortalPresetSpec.formatCompactSize(decoded.first().rules[2].targetKb))
        assertEquals("150 KB", PortalPresetSpec.formatCompactSize(decoded.first().rules[0].targetKb))
    }

    @Test
    fun upsertAndDuplicateValidation_rejectsEmptyAndDuplicateNames() {
        val p = PortalPresetSpec.addPortal(emptyList(), "SSC", generatedId = "ssc")
        val dupPortal = PortalPresetSpec.addPortal(p.profiles, "ssc")
        assertEquals(PortalPresetMutationStatus.DUPLICATE_NAME, dupPortal.status)

        val blankDoc = PortalPresetSpec.upsertDocumentRule(p.profiles, "ssc", null, "   ", 100)
        assertEquals(PortalPresetMutationStatus.EMPTY_NAME, blankDoc.status)

        val invalidSize = PortalPresetSpec.upsertDocumentRule(p.profiles, "ssc", null, "Photo", 2)
        assertEquals(PortalPresetMutationStatus.INVALID_SIZE, invalidSize.status)

        val firstDoc = PortalPresetSpec.upsertDocumentRule(p.profiles, "ssc", null, "Photo", 50, generatedRuleId = "r1")
        val dupDoc = PortalPresetSpec.upsertDocumentRule(firstDoc.profiles, "ssc", null, "photo", 100)
        assertEquals(PortalPresetMutationStatus.DUPLICATE_NAME, dupDoc.status)

        val updatedDoc = PortalPresetSpec.upsertDocumentRule(firstDoc.profiles, "ssc", "r1", "Photo", 80, PortalRuleFormat.JPEG)
        assertEquals(PortalPresetMutationStatus.SUCCESS, updatedDoc.status)
        assertEquals(80, updatedDoc.profiles.first().rules.first().targetKb)
    }

    @Test
    fun starterEDistrictProfile_createsExpectedFourDocumentsAndHandlesRemoval() {
        val loaded = PortalPresetSpec.addStarterEDistrictProfile(emptyList())
        assertEquals(PortalPresetMutationStatus.SUCCESS, loaded.status)
        val portal = loaded.profiles.first()
        assertEquals("e-District", portal.portalName)
        assertEquals(listOf(150, 200, 1000, 1000), portal.rules.map { it.targetKb })

        val ruleRemoved = PortalPresetSpec.removeDocumentRule(loaded.profiles, portal.id, portal.rules.first().id)
        assertEquals(3, ruleRemoved.profiles.first().rules.size)

        val portalRemoved = PortalPresetSpec.removePortal(ruleRemoved.profiles, portal.id)
        assertTrue(portalRemoved.profiles.isEmpty())
    }

    @Test
    fun renamePortalAndParseCorruption_handlesDuplicatesAndMalformedJsonSafely() {
        val p1 = PortalPresetSpec.addPortal(emptyList(), "e-District", generatedId = "p1").profiles
        val p2 = PortalPresetSpec.addPortal(p1, "SSC", generatedId = "p2").profiles

        val dupRename = PortalPresetSpec.renamePortal(p2, "p2", "e-district")
        assertEquals(PortalPresetMutationStatus.DUPLICATE_NAME, dupRename.status)

        val emptyRename = PortalPresetSpec.renamePortal(p2, "p2", "   ")
        assertEquals(PortalPresetMutationStatus.EMPTY_NAME, emptyRename.status)

        val validRename = PortalPresetSpec.renamePortal(p2, "p2", "Scholarship")
        assertEquals(PortalPresetMutationStatus.SUCCESS, validRename.status)
        assertEquals("Scholarship", validRename.profiles[1].portalName)

        assertTrue(PortalPresetSpec.parseProfiles("{invalid-json").isEmpty())
    }
}
