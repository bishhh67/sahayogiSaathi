package com.example.sahayogi_sathi

import com.example.sahayogi_sathi.contacts.PhoneContact
import com.example.sahayogi_sathi.contacts.RecentContactsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentContactsStoreTest {

    @Test
    fun keepsNewestFirstAndCapsAtThreeContacts() {
        val kevin = PhoneContact(id = 1L, displayName = "Kevin", phoneNumber = "9800000001")
        val mom = PhoneContact(id = 2L, displayName = "Mom", phoneNumber = "9800000002")
        val alex = PhoneContact(id = 3L, displayName = "Alex", phoneNumber = "9800000003")
        val sita = PhoneContact(id = 4L, displayName = "Sita", phoneNumber = "9800000004")

        var recents = emptyList<PhoneContact>()
        recents = RecentContactsStore.addConfirmed(recents, kevin)
        recents = RecentContactsStore.addConfirmed(recents, mom)
        recents = RecentContactsStore.addConfirmed(recents, alex)
        assertEquals(listOf(alex, mom, kevin), recents)

        recents = RecentContactsStore.addConfirmed(recents, sita)
        assertEquals(listOf(sita, alex, mom), recents)
    }

    @Test
    fun movesReconfirmedContactToFrontWithoutDuplicates() {
        val kevin = PhoneContact(id = 1L, displayName = "Kevin", phoneNumber = "9800000001")
        val mom = PhoneContact(id = 2L, displayName = "Mom", phoneNumber = "9800000002")
        val alex = PhoneContact(id = 3L, displayName = "Alex", phoneNumber = "9800000003")

        val initial = listOf(alex, mom, kevin)
        val reconfirmedKevin = PhoneContact(id = 1L, displayName = "Kevin", phoneNumber = "+977 9800000001")
        val afterIdMatch = RecentContactsStore.addConfirmed(initial, reconfirmedKevin)
        assertEquals(listOf("Kevin", "Alex", "Mom"), afterIdMatch.map(PhoneContact::displayName))

        val pickedMom = PhoneContact(id = 99L, displayName = "  mom ", phoneNumber = "")
        val afterNameMatch = RecentContactsStore.addConfirmed(afterIdMatch, pickedMom)
        assertEquals(listOf("mom", "Kevin", "Alex"), afterNameMatch.map(PhoneContact::displayName))

        val numberMatchKevin = PhoneContact(id = 42L, displayName = "Grandson Kevin", phoneNumber = "9800000001")
        val afterNumberMatch = RecentContactsStore.addConfirmed(afterNameMatch, numberMatchKevin)
        assertEquals(listOf("Grandson Kevin", "mom", "Alex"), afterNumberMatch.map(PhoneContact::displayName))
    }

    @Test
    fun roundTripsRecentContactsThroughJsonWithoutCorruptData() {
        val kevin = PhoneContact(
            id = 1L,
            displayName = "Kevin",
            phoneNumber = "9800000001",
            phoneNumbers = listOf("9800000001", "9800000099"),
        )
        val mom = PhoneContact(id = 2L, displayName = "Mom", phoneNumber = "", phoneNumbers = emptyList())

        val encoded = RecentContactsStore.encode(listOf(kevin, mom))
        val decoded = RecentContactsStore.decode(encoded)
        assertEquals(listOf(kevin, mom), decoded)
        assertTrue(RecentContactsStore.decode(null).isEmpty())
        assertTrue(RecentContactsStore.decode("not-json").isEmpty())
    }

    @Test
    fun ignoresBlankContactNames() {
        val kevin = PhoneContact(id = 1L, displayName = "Kevin", phoneNumber = "9800000001")
        val blank = PhoneContact(id = 2L, displayName = "   ", phoneNumber = "9800000002")

        val updated = RecentContactsStore.addConfirmed(listOf(kevin), blank)
        assertEquals(listOf(kevin), updated)
    }
}
