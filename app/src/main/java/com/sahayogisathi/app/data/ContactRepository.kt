package com.sahayogisathi.app.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.sahayogisathi.app.core.AppLog
import com.sahayogisathi.app.nlu.FuzzyMatcher
import com.sahayogisathi.app.nlu.NepaliNormalizer
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

data class ResolvedContact(
    val displayName: String,
    val phoneNumber: String,
    val matchedAlias: String? = null,
)

sealed interface ContactLookupResult {
    data class Found(val contact: ResolvedContact) : ContactLookupResult
    data class Ambiguous(val candidates: List<ResolvedContact>) : ContactLookupResult
    data object NotFound : ContactLookupResult
}

sealed interface AliasSaveResult {
    data object Saved : AliasSaveResult
    data object DuplicateAlias : AliasSaveResult
    data object InvalidInput : AliasSaveResult
}

/** Source of device phonebook entries (abstracted for JVM unit testing). */
interface PhoneBookProvider {
    fun queryContacts(): List<ResolvedContact>
}

@Singleton
class AndroidPhoneBookProvider @Inject constructor(
    @ApplicationContext private val context: Context,
) : PhoneBookProvider {
    override fun queryContacts(): List<ResolvedContact> {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return emptyList()
        }
        val results = mutableListOf<ResolvedContact>()
        val seen = HashSet<String>()
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
        )
        try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC",
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext()) {
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx)?.trim().orEmpty() else ""
                    val num = if (numIdx >= 0) cursor.getString(numIdx)?.trim().orEmpty() else ""
                    if (name.isEmpty() || num.isEmpty()) continue
                    val key = "${name.lowercase()}|${num.filter { it.isDigit() }}"
                    if (seen.add(key)) {
                        results.add(ResolvedContact(displayName = name, phoneNumber = num))
                    }
                }
            }
        } catch (t: Throwable) {
            AppLog.w("PhoneBook", "Failed querying ContactsContract", t)
        }
        return results
    }
}

/**
 * Resolves spoken Nepali aliases (e.g. `"छोरा"` / `"Chhora"`) and saved phone contacts.
 *
 * Safety invariant: Never returns [ContactLookupResult.Found] when multiple contacts match
 * equally well — returns [ContactLookupResult.Ambiguous] so the user is asked to clarify.
 */
@Singleton
class ContactRepository @Inject constructor(
    private val aliasDao: ContactAliasDao,
    private val phoneBookProvider: PhoneBookProvider,
    private val normalizer: NepaliNormalizer,
) {
    fun observeAliases(): Flow<List<ContactAliasEntity>> = aliasDao.observeAll()

    suspend fun saveAlias(
        aliasSpoken: String,
        contactName: String,
        phoneNumber: String,
        editingId: Long? = null,
    ): AliasSaveResult {
        val cleanAlias = aliasSpoken.trim()
        val cleanName = contactName.trim()
        val cleanPhone = phoneNumber.trim()
        if (cleanAlias.isEmpty() || cleanName.isEmpty() || cleanPhone.isEmpty()) {
            return AliasSaveResult.InvalidInput
        }

        val normalized = normalizer.normalize(cleanAlias).normalized
        if (normalized.isEmpty()) return AliasSaveResult.InvalidInput

        val existing = aliasDao.findByNormalizedAlias(normalized)
        if (existing != null && existing.id != editingId) {
            return AliasSaveResult.DuplicateAlias
        }

        if (editingId != null) {
            aliasDao.update(
                ContactAliasEntity(
                    id = editingId,
                    aliasSpoken = cleanAlias,
                    aliasNormalized = normalized,
                    contactName = cleanName,
                    phoneNumber = cleanPhone,
                ),
            )
        } else {
            aliasDao.insert(
                ContactAliasEntity(
                    aliasSpoken = cleanAlias,
                    aliasNormalized = normalized,
                    contactName = cleanName,
                    phoneNumber = cleanPhone,
                ),
            )
        }
        return AliasSaveResult.Saved
    }

    suspend fun deleteAlias(id: Long) {
        aliasDao.deleteById(id)
    }

    fun listDeviceContacts(): List<ResolvedContact> = phoneBookProvider.queryContacts()

    suspend fun resolveContact(spokenQuery: String): ContactLookupResult {
        val normQuery = normalizer.normalize(spokenQuery).normalized
        if (normQuery.isBlank()) return ContactLookupResult.NotFound

        // 1. Exact normalized alias match in Room DB (highest priority)
        aliasDao.findByNormalizedAlias(normQuery)?.let { alias ->
            return ContactLookupResult.Found(
                ResolvedContact(
                    displayName = alias.contactName,
                    phoneNumber = alias.phoneNumber,
                    matchedAlias = alias.aliasSpoken,
                ),
            )
        }

        // 2. Fuzzy / partial match against saved aliases
        val allAliases = aliasDao.getAll()
        val aliasMatches = allAliases.filter { alias ->
            alias.aliasNormalized == normQuery ||
                alias.aliasNormalized.contains(normQuery) ||
                FuzzyMatcher.similarity(normQuery, alias.aliasNormalized) >= 0.82
        }.map {
            ResolvedContact(it.contactName, it.phoneNumber, it.aliasSpoken)
        }
        if (aliasMatches.size == 1) return ContactLookupResult.Found(aliasMatches.first())
        if (aliasMatches.size > 1) return ContactLookupResult.Ambiguous(aliasMatches)

        // 3. Match against device phonebook contacts
        val phoneContacts = phoneBookProvider.queryContacts()
        val exactOrPrefix = phoneContacts.filter { c ->
            val normName = normalizer.normalize(c.displayName).normalized
            normName == normQuery ||
                normName.split(' ').any { it == normQuery || (normQuery.length >= 3 && it.startsWith(normQuery)) }
        }
        if (exactOrPrefix.size == 1) return ContactLookupResult.Found(exactOrPrefix.first())
        if (exactOrPrefix.size > 1) return ContactLookupResult.Ambiguous(exactOrPrefix.take(4))

        // 4. Fuzzy match against device phonebook contacts
        val fuzzyContacts = phoneContacts.filter { c ->
            val normName = normalizer.normalize(c.displayName).normalized
            FuzzyMatcher.similarity(normQuery, normName) >= 0.80 ||
                normName.split(' ').any { FuzzyMatcher.similarity(normQuery, it) >= 0.82 }
        }
        return when {
            fuzzyContacts.isEmpty() -> ContactLookupResult.NotFound
            fuzzyContacts.size == 1 -> ContactLookupResult.Found(fuzzyContacts.first())
            else -> ContactLookupResult.Ambiguous(fuzzyContacts.take(4))
        }
    }
}
