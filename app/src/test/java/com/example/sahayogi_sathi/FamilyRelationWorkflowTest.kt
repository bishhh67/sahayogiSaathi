package com.example.sahayogi_sathi

import com.example.sahayogi_sathi.contacts.PhoneContact
import com.example.sahayogi_sathi.voice.FamilyRelation
import com.example.sahayogi_sathi.voice.FamilyRelationResolution
import com.example.sahayogi_sathi.voice.FamilyRelationStorage
import com.example.sahayogi_sathi.voice.FamilyRelationWorkflow
import com.example.sahayogi_sathi.voice.RememberedFamilyRelation
import com.example.sahayogi_sathi.voice.SharedPreferencesFamilyRelationStorage
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FamilyRelationWorkflowTest {

    @Test
    fun firstUseAsksForNameAndSavesOnlyAfterConfirmation() {
        val storage = FakeRelationStorage()
        val workflow = FamilyRelationWorkflow(storage)
        val relation = FamilyRelation.GRANDSON
        val contact = PhoneContact(id = 1, displayName = "Kevin Sharma", phoneNumber = "5550100")

        assertEquals(FamilyRelationResolution.AskForName(relation), workflow.begin(relation))
        val confirmation = workflow.matchSpokenName(relation, listOf("Kevin Sharma"), listOf(contact))
            as FamilyRelationResolution.Confirm
        assertFalse(confirmation.remembered)
        assertTrue(storage.all().isEmpty())

        workflow.confirm(confirmation, accepted = true)

        assertEquals(listOf(RememberedFamilyRelation(relation, "Kevin Sharma")), storage.all())
    }

    @Test
    fun rememberedRelationSkipsNameQuestionButStillRequiresConfirmation() {
        val storage = FakeRelationStorage().apply {
            remember(FamilyRelation.GRANDSON, "Kevin Sharma")
        }
        val workflow = FamilyRelationWorkflow(storage)

        val resolution = workflow.begin(FamilyRelation.GRANDSON)

        assertEquals(
            FamilyRelationResolution.Confirm(FamilyRelation.GRANDSON, "Kevin Sharma", remembered = true),
            resolution,
        )
    }

    @Test
    fun multipleRememberedGrandsonsCanBeSelectedByOrdinal() {
        val storage = FakeRelationStorage().apply {
            remember(FamilyRelation.GRANDSON, "Kevin Sharma")
            remember(FamilyRelation.GRANDSON, "Kiran Sharma")
        }
        val workflow = FamilyRelationWorkflow(storage)
        val choices = workflow.begin(FamilyRelation.GRANDSON) as FamilyRelationResolution.ChooseRemembered

        val selected = workflow.chooseRemembered(choices, listOf("दोस्रो"))

        assertEquals(
            FamilyRelationResolution.Confirm(FamilyRelation.GRANDSON, "Kiran Sharma", remembered = true),
            selected,
        )
    }

    @Test
    fun rejectedConfirmationDoesNotRememberRelation() {
        val storage = FakeRelationStorage()
        val workflow = FamilyRelationWorkflow(storage)
        val confirmation = FamilyRelationResolution.Confirm(
            FamilyRelation.GRANDSON,
            "Kevin Sharma",
            remembered = false,
        )

        workflow.confirm(confirmation, accepted = false)

        assertTrue(storage.all().isEmpty())
    }

    @Test
    fun persistedRelationContainsOnlyRelationAndContactName() {
        val json = SharedPreferencesFamilyRelationStorage.encode(
            listOf(RememberedFamilyRelation(FamilyRelation.GRANDSON, "Kevin Sharma")),
        )
        val saved = JSONArray(json).getJSONObject(0)

        assertEquals(setOf("relation", "contactName"), saved.keys().asSequence().toSet())
        assertFalse(json.contains("phoneNumber"))
        assertFalse(json.contains("5550100"))
    }

    @Test
    fun unknownContactIsNotSavedOrConfirmed() {
        val storage = FakeRelationStorage()
        val workflow = FamilyRelationWorkflow(storage)

        val result = workflow.matchSpokenName(
            FamilyRelation.GRANDSON,
            listOf("Unknown Person"),
            listOf(PhoneContact(id = 1, displayName = "Kevin Sharma", phoneNumber = "5550100")),
        )

        assertEquals(FamilyRelationResolution.NoContact(FamilyRelation.GRANDSON, "Unknown Person"), result)
        assertTrue(storage.all().isEmpty())
    }

    private class FakeRelationStorage : FamilyRelationStorage {
        private val entries = mutableListOf<RememberedFamilyRelation>()

        override fun all(): List<RememberedFamilyRelation> = entries.toList()

        override fun remember(relation: FamilyRelation, contactName: String) {
            if (entries.none { it.relation == relation && it.contactName.equals(contactName, true) }) {
                entries += RememberedFamilyRelation(relation, contactName)
            }
        }

        override fun forget(relation: FamilyRelation, contactName: String) {
            entries.removeAll { it.relation == relation && it.contactName.equals(contactName, true) }
        }
    }
}
