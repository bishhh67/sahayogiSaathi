package com.example.sahayogi_sathi

import com.example.sahayogi_sathi.contacts.ContactDeduplicator
import com.example.sahayogi_sathi.contacts.PhoneContact
import com.example.sahayogi_sathi.contacts.PhoneNumberNormalizer
import org.junit.Assert.assertEquals
import org.junit.Test

class ContactDeduplicatorTest {

    @Test
    fun duplicatePhoneNumbersInNepalFormatsMerge() {
        val merged = ContactDeduplicator.merge(
            listOf(
                contact(1, "Manjil Poudel", "+977 980-123-4567"),
                contact(2, "Manjil Paudel", "0980 123 4567"),
            ),
        )

        assertEquals(1, merged.size)
        assertEquals("Manjil Poudel", merged.single().displayName)
        assertEquals(listOf("+977 980-123-4567"), merged.single().phoneNumbers)
        assertEquals(
            PhoneNumberNormalizer.normalize("+977 980-123-4567"),
            PhoneNumberNormalizer.normalize("0980 123 4567"),
        )
    }

    @Test
    fun sameNameIgnoringCaseAndExtraSpacesKeepsEveryNumber() {
        val merged = ContactDeduplicator.merge(
            listOf(
                contact(1, "Asha  Rai", "980-111-2222"),
                contact(2, " asha rai ", "981 333 4444"),
            ),
        )

        assertEquals(1, merged.size)
        assertEquals("Asha Rai", merged.single().displayName)
        assertEquals(
            setOf("980-111-2222", "981 333 4444"),
            merged.single().phoneNumbers.toSet(),
        )
    }

    private fun contact(id: Long, name: String, number: String) = PhoneContact(
        id = id,
        displayName = name,
        phoneNumber = number,
    )
}
