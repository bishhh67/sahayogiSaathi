package com.example.sahayogi_sathi.contacts

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import java.util.Locale
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Persists up to [MAX_RECENT_CONTACTS] confirmed contacts locally on the device,
 * ordered newest first without duplicates.
 */
object RecentContactsStore {

    const val MAX_RECENT_CONTACTS = 3
    private const val PREFS_NAME = "recent_contacts"
    private const val KEY_RECENT_CONTACTS = "confirmed_contacts"
    private val MULTIPLE_SPACES = Regex("\\s+")

    fun load(context: Context): List<PhoneContact> =
        decode(prefs(context).getString(KEY_RECENT_CONTACTS, null))

    fun recordConfirmed(context: Context, contact: PhoneContact): List<PhoneContact> {
        val updated = addConfirmed(load(context), contact)
        prefs(context).edit {
            putString(KEY_RECENT_CONTACTS, encode(updated))
        }
        return updated
    }

    internal fun addConfirmed(
        existing: List<PhoneContact>,
        confirmed: PhoneContact,
        maxCount: Int = MAX_RECENT_CONTACTS,
    ): List<PhoneContact> {
        if (maxCount <= 0) return emptyList()
        val cleanedName = normalizeDisplayName(confirmed.displayName)
        if (cleanedName.isEmpty()) return existing.take(maxCount)

        val normalizedConfirmed = confirmed.copy(displayName = cleanedName)
        val deduplicatedTail = existing.filterNot { item ->
            isSameContact(item, normalizedConfirmed)
        }
        return (listOf(normalizedConfirmed) + deduplicatedTail).take(maxCount)
    }

    internal fun encode(contacts: List<PhoneContact>): String =
        JSONArray().apply {
            contacts.forEach { contact ->
                put(
                    JSONObject().apply {
                        put("id", contact.id)
                        put("displayName", contact.displayName)
                        put("phoneNumber", contact.phoneNumber)
                        put(
                            "phoneNumbers",
                            JSONArray().apply {
                                val numbers = contact.phoneNumbers.ifEmpty {
                                    listOfNotNull(contact.phoneNumber.takeIf(String::isNotBlank))
                                }
                                numbers.forEach(::put)
                            },
                        )
                    },
                )
            }
        }.toString()

    internal fun decode(rawJson: String?): List<PhoneContact> {
        if (rawJson.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(rawJson)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val displayName = normalizeDisplayName(item.optString("displayName"))
                    if (displayName.isEmpty()) continue
                    val phoneNumber = item.optString("phoneNumber").trim()
                    val numbersArray = item.optJSONArray("phoneNumbers")
                    val phoneNumbers = buildList {
                        if (numbersArray != null) {
                            for (numIdx in 0 until numbersArray.length()) {
                                val num = numbersArray.optString(numIdx).trim()
                                if (num.isNotEmpty()) add(num)
                            }
                        }
                        if (isEmpty() && phoneNumber.isNotEmpty()) {
                            add(phoneNumber)
                        }
                    }
                    add(
                        PhoneContact(
                            id = item.optLong("id", 0L),
                            displayName = displayName,
                            phoneNumber = phoneNumber.ifEmpty { phoneNumbers.firstOrNull().orEmpty() },
                            phoneNumbers = phoneNumbers,
                        ),
                    )
                }
            }.take(MAX_RECENT_CONTACTS)
        } catch (_: JSONException) {
            emptyList()
        }
    }

    private fun isSameContact(first: PhoneContact, second: PhoneContact): Boolean {
        if (first.id > 0L && second.id > 0L && first.id == second.id) {
            return true
        }
        val firstNumbers = normalizedNumbers(first)
        val secondNumbers = normalizedNumbers(second)
        if (firstNumbers.isNotEmpty() && firstNumbers.any(secondNumbers::contains)) {
            return true
        }
        return normalizeNameKey(first.displayName) == normalizeNameKey(second.displayName)
    }

    private fun normalizedNumbers(contact: PhoneContact): Set<String> =
        (contact.phoneNumbers + contact.phoneNumber)
            .map(PhoneNumberNormalizer::normalize)
            .filter(String::isNotEmpty)
            .toSet()

    private fun normalizeDisplayName(name: String): String =
        name.trim().replace(MULTIPLE_SPACES, " ")

    private fun normalizeNameKey(name: String): String =
        normalizeDisplayName(name).lowercase(Locale.ROOT)

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
