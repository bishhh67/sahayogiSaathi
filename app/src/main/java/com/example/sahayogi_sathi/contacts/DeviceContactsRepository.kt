package com.example.sahayogi_sathi.contacts

import android.content.Context
import android.provider.ContactsContract.CommonDataKinds.Phone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object DeviceContactsRepository {

    suspend fun loadContacts(context: Context): List<PhoneContact> = withContext(Dispatchers.IO) {
        val resolver = context.applicationContext.contentResolver
        val projection = arrayOf(
            Phone.CONTACT_ID,
            Phone.DISPLAY_NAME,
            Phone.NUMBER,
            Phone.IS_SUPER_PRIMARY,
        )
        val cursor = resolver.query(
            Phone.CONTENT_URI,
            projection,
            null,
            null,
            "${Phone.IS_SUPER_PRIMARY} DESC, ${Phone.DISPLAY_NAME} COLLATE NOCASE ASC",
        ) ?: throw IllegalStateException("Contacts provider returned no cursor")

        cursor.use { result ->
            val idColumn = result.getColumnIndexOrThrow(Phone.CONTACT_ID)
            val nameColumn = result.getColumnIndexOrThrow(Phone.DISPLAY_NAME)
            val numberColumn = result.getColumnIndexOrThrow(Phone.NUMBER)
            val primaryColumn = result.getColumnIndexOrThrow(Phone.IS_SUPER_PRIMARY)
            val contactsById = linkedMapOf<Long, PhoneContact>()
            while (result.moveToNext()) {
                val contactId = result.getLong(idColumn)
                val displayName = result.getString(nameColumn).orEmpty().trim()
                val phoneNumber = result.getString(numberColumn).orEmpty().trim()
                if (displayName.isBlank() || phoneNumber.isBlank()) continue

                val existing = contactsById[contactId]
                val isPrimaryNumber = result.getInt(primaryColumn) != 0
                if (existing == null || isPrimaryNumber) {
                    contactsById[contactId] = PhoneContact(
                        id = contactId,
                        displayName = displayName,
                        phoneNumber = phoneNumber,
                    )
                }
            }
            contactsById.values.toList()
        }
    }
}
