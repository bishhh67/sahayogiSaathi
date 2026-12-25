package com.example.sahayogi_sathi

import com.example.sahayogi_sathi.contacts.ContactMatchResult
import com.example.sahayogi_sathi.contacts.ContactMatcher
import com.example.sahayogi_sathi.contacts.PhoneContact
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactMatcherTest {

    @Test
    fun exactNameIgnoresCaseSpacesAndAccents() {
        val contact = contact(1, "José van der Berg")

        val result = ContactMatcher.match(listOf("JOSEVANDERBERG"), listOf(contact))

        assertEquals(ContactMatchResult.Unique(contact), result)
    }

    @Test
    fun misheardSoundAlikeNameFindsOneContact() {
        val contact = contact(1, "Kevin Sharma")

        val result = ContactMatcher.match(listOf("Keven"), listOf(contact))

        assertEquals(ContactMatchResult.Unique(contact), result)
    }

    @Test
    fun nepaliTransliterationMatchesPodelToPoudel() {
        val expected = contact(1, "Manjil Poudel")
        val contacts = listOf(expected, contact(2, "Manjil Shrestha"))

        listOf("Manjil podel", "Manjil Paudel").forEach { spokenName ->
            assertEquals(
                ContactMatchResult.Unique(expected),
                ContactMatcher.match(listOf(spokenName), contacts),
            )
        }
    }

    @Test
    fun nepaliTransliterationMatchesBikashToVikas() {
        val expected = contact(1, "Bikash Rai")

        val result = ContactMatcher.match(listOf("Vikas"), listOf(expected))

        assertEquals(ContactMatchResult.Unique(expected), result)
    }

    @Test
    fun fullNameAlternativeBeatsAmbiguousFirstNameAlternative() {
        val expected = contact(1, "Kevin Sharma")

        val result = ContactMatcher.match(
            listOf("Kevin Sharma", "Kevin"),
            listOf(expected, contact(2, "Kevin Patel")),
        )

        assertEquals(ContactMatchResult.Unique(expected), result)
    }

    @Test
    fun duplicateFirstNamesRequireAChoice() {
        val contacts = listOf(
            contact(1, "Kevin Sharma"),
            contact(2, "Kevin Patel"),
        )

        val result = ContactMatcher.match(listOf("Kevin"), contacts)

        assertTrue(result is ContactMatchResult.Multiple)
        result as ContactMatchResult.Multiple
        assertEquals(2, result.totalCount)
        assertEquals(contacts.toSet(), result.contacts.toSet())
    }

    @Test
    fun duplicateChoicesAreLimitedToThree() {
        val contacts = listOf(
            contact(1, "Kevin Sharma"),
            contact(2, "Kevin Patel"),
            contact(3, "Kevin Smith"),
            contact(4, "Kevin Adams"),
        )

        val result = ContactMatcher.match(listOf("Kevin"), contacts)

        assertTrue(result is ContactMatchResult.Multiple)
        result as ContactMatchResult.Multiple
        assertEquals(4, result.totalCount)
        assertEquals(3, result.contacts.size)
    }

    @Test
    fun considersEverySpeechAlternative() {
        val expected = contact(1, "Michael Smith")
        val contacts = listOf(expected, contact(2, "Michael Jones"))

        val result = ContactMatcher.match(
            spokenNames = listOf("Micheal", "Michael Smith"),
            contacts = contacts,
        )

        assertEquals(ContactMatchResult.Unique(expected), result)
    }

    @Test
    fun noGoodMatchReturnsNoMatch() {
        val result = ContactMatcher.match(
            spokenNames = listOf("Zelda"),
            contacts = listOf(contact(1, "Kevin Sharma")),
        )

        assertEquals(ContactMatchResult.NoMatch, result)
    }

    @Test
    fun disambiguationCanUseOrdinalOrUniqueName() {
        val contacts = listOf(
            contact(1, "Kevin Sharma"),
            contact(2, "Kevin Patel"),
        )

        assertEquals(contacts[1], ContactMatcher.selectFromSpeech(listOf("second"), contacts))
        assertEquals(contacts[0], ContactMatcher.selectFromSpeech(listOf("Kevin Sharma"), contacts))
        assertEquals(contacts[0], ContactMatcher.selectFromSpeech(listOf("Keven Sharma"), contacts))
        assertEquals(null, ContactMatcher.selectFromSpeech(listOf("Kevin"), contacts))
        assertEquals(
            contact(3, "Kevin"),
            ContactMatcher.selectFromSpeech(
                listOf("Kevin"),
                listOf(contact(3, "Kevin"), contacts[0]),
            ),
        )
    }

    @Test
    fun vishleshanPortalMatchesBishleshanPoudel() {
        val expected = contact(1, "Bishleshan Poudel")
        val contacts = listOf(expected, contact(2, "Ramesh Thapa"))

        val extracted = com.example.sahayogi_sathi.speech.VoiceGoalParser.extractContactName("call vishleshan portal")
        assertEquals("vishleshan portal", extracted)
        assertEquals(ContactMatchResult.Unique(expected), ContactMatcher.match(listOf(extracted), contacts))
    }

    @Test
    fun strongFirstNameWithWeakSurnameStillOffersContact() {
        val expected = contact(1, "Bishleshan Poudel")
        val contacts = listOf(expected, contact(2, "Ramesh Thapa"))

        val result = ContactMatcher.match(listOf("Bishleshan Xyz"), contacts)

        assertEquals(ContactMatchResult.Unique(expected), result)
    }

    @Test
    fun matchesCachedNicknameMiddleAndStructuredNames() {
        val contact = PhoneContact(
            id = 1L,
            displayName = "Uncle Bishu",
            phoneNumber = "+9779800000001",
            firstName = "Bishleshan",
            middleName = "Raj",
            lastName = "Poudel",
            nickname = "Bishu",
        )
        val other = contact(2, "Anita Gurung")
        val contacts = listOf(contact, other)

        assertEquals(ContactMatchResult.Unique(contact), ContactMatcher.match(listOf("Bishu"), contacts))
        assertEquals(ContactMatchResult.Unique(contact), ContactMatcher.match(listOf("vishleshan portal"), contacts))
        assertEquals(ContactMatchResult.Unique(contact), ContactMatcher.match(listOf("Raj"), contacts))
    }

    @Test
    fun unrelatedNameDoesNotMatchBishleshanPoudel() {
        val contacts = listOf(contact(1, "Bishleshan Poudel"))

        assertEquals(ContactMatchResult.NoMatch, ContactMatcher.match(listOf("Ramesh Thapa"), contacts))
        assertEquals(ContactMatchResult.NoMatch, ContactMatcher.match(listOf("Sita"), contacts))
    }

    private fun contact(id: Long, name: String) = PhoneContact(
        id = id,
        displayName = name,
        phoneNumber = "+1555000$id",
    )
}
