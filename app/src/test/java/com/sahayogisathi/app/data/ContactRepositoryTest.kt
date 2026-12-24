package com.sahayogisathi.app.data

import com.sahayogisathi.app.nlu.NepaliNormalizer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactRepositoryTest {

    private class InMemoryAliasDao : ContactAliasDao {
        private val items = mutableListOf<ContactAliasEntity>()
        private val flow = MutableStateFlow<List<ContactAliasEntity>>(emptyList())
        private var nextId = 1L

        override fun observeAll(): Flow<List<ContactAliasEntity>> = flow
        override suspend fun getAll(): List<ContactAliasEntity> = items.toList()
        override suspend fun findByNormalizedAlias(normalized: String): ContactAliasEntity? =
            items.firstOrNull { it.aliasNormalized == normalized }

        override suspend fun insert(entity: ContactAliasEntity): Long {
            val saved = entity.copy(id = nextId++)
            items.add(saved)
            flow.value = items.toList()
            return saved.id
        }

        override suspend fun update(entity: ContactAliasEntity) {
            val idx = items.indexOfFirst { it.id == entity.id }
            if (idx >= 0) {
                items[idx] = entity
                flow.value = items.toList()
            }
        }

        override suspend fun delete(entity: ContactAliasEntity) = deleteById(entity.id)

        override suspend fun deleteById(id: Long) {
            items.removeAll { it.id == id }
            flow.value = items.toList()
        }
    }

    private class FakePhoneBook(private val contacts: List<ResolvedContact>) : PhoneBookProvider {
        override fun queryContacts(): List<ResolvedContact> = contacts
    }

    @Test
    fun resolvesDevanagariAndRomanAliasAndPreventsDuplicates() = runTest {
        val repo = ContactRepository(
            aliasDao = InMemoryAliasDao(),
            phoneBookProvider = FakePhoneBook(emptyList()),
            normalizer = NepaliNormalizer(),
        )

        assertEquals(AliasSaveResult.Saved, repo.saveAlias("छोरा", "Ramesh Sharma", "9841000001"))
        // Saving Romanized equivalent "Chhora" must be caught as duplicate normalized alias!
        assertEquals(AliasSaveResult.DuplicateAlias, repo.saveAlias("Chhora", "Other Person", "9841000002"))

        val foundRoman = repo.resolveContact("Chhora")
        assertTrue(foundRoman is ContactLookupResult.Found)
        assertEquals("Ramesh Sharma", (foundRoman as ContactLookupResult.Found).contact.displayName)

        val foundDeva = repo.resolveContact("छोरा")
        assertTrue(foundDeva is ContactLookupResult.Found)
        assertEquals("9841000001", (foundDeva as ContactLookupResult.Found).contact.phoneNumber)
    }

    @Test
    fun returnsAmbiguousWhenMultiplePhoneContactsMatch() = runTest {
        val repo = ContactRepository(
            aliasDao = InMemoryAliasDao(),
            phoneBookProvider = FakePhoneBook(
                listOf(
                    ResolvedContact("Ramesh Sharma", "9841000001"),
                    ResolvedContact("Ramesh Thapa", "9841000002"),
                ),
            ),
            normalizer = NepaliNormalizer(),
        )

        val res = repo.resolveContact("रमेश")
        assertTrue("Expected Ambiguous for two Ramesh contacts", res is ContactLookupResult.Ambiguous)
        assertEquals(2, (res as ContactLookupResult.Ambiguous).candidates.size)
    }
}
