package com.example.sahayogi_sathi.contacts

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.CommonDataKinds.Nickname
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.Data
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.sahayogi_sathi.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

object DeviceContactsRepository {

    private const val TAG = "SathiContacts"
    private val cacheMutex = Mutex()
    private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile
    private var cachedContacts: List<PreparedPhoneContact>? = null
    @Volatile
    private var appContext: Context? = null
    private var observerRegistered = false
    private val observerLock = Any()
    private val contactsObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            cachedContacts = null
            appContext?.let { context ->
                refreshScope.launch { refreshCache(context) }
            }
        }
    }

    suspend fun loadContacts(context: Context): List<PhoneContact> =
        loadPreparedContacts(context).map(PreparedPhoneContact::contact)

    suspend fun loadPickedContact(context: Context, contactUri: Uri): PhoneContact? =
        withContext(Dispatchers.IO) {
            val projection = arrayOf(Contacts._ID, Contacts.DISPLAY_NAME)
            val cursor = context.applicationContext.contentResolver.query(
                contactUri,
                projection,
                null,
                null,
                null,
            ) ?: throw IllegalStateException("Contact picker returned no readable contact")

            cursor.use { result ->
                if (!result.moveToFirst()) return@use null
                val id = result.getLong(result.getColumnIndexOrThrow(Contacts._ID))
                val displayName = result.getString(
                    result.getColumnIndexOrThrow(Contacts.DISPLAY_NAME),
                ).orEmpty().trim()
                if (displayName.isBlank()) {
                    null
                } else {
                    PhoneContact(
                        id = id,
                        displayName = displayName,
                        phoneNumber = "",
                        phoneNumbers = emptyList(),
                    )
                }
            }
        }

    suspend fun loadPreparedContacts(context: Context): List<PreparedPhoneContact> =
        withContext(Dispatchers.IO) {
            val applicationContext = context.applicationContext
            ensureReadPermission(applicationContext)
            registerObserver(applicationContext)
            val startedAtMs = SystemClock.elapsedRealtime()
            var cacheHit = false
            val contacts = cacheMutex.withLock {
                cachedContacts?.let {
                    cacheHit = true
                    it
                } ?: ContactMatcher.prepareContacts(queryContacts(applicationContext)).also {
                    cachedContacts = it
                }
            }
            if (BuildConfig.DEBUG) {
                Log.d(
                    TAG,
                    "contacts_load_ms=${SystemClock.elapsedRealtime() - startedAtMs} cacheHit=$cacheHit count=${contacts.size}",
                )
            }
            contacts
        }

    private fun registerObserver(context: Context) {
        synchronized(observerLock) {
            if (observerRegistered) return
            appContext = context
            context.contentResolver.registerContentObserver(Phone.CONTENT_URI, true, contactsObserver)
            context.contentResolver.registerContentObserver(Data.CONTENT_URI, true, contactsObserver)
            observerRegistered = true
        }
    }

    private suspend fun refreshCache(context: Context) {
        val startedAtMs = SystemClock.elapsedRealtime()
        try {
            ensureReadPermission(context)
            val contacts = cacheMutex.withLock {
                ContactMatcher.prepareContacts(queryContacts(context)).also { cachedContacts = it }
            }
            if (BuildConfig.DEBUG) {
                Log.d(
                    TAG,
                    "contacts_refresh_ms=${SystemClock.elapsedRealtime() - startedAtMs} count=${contacts.size}",
                )
            }
        } catch (e: SecurityException) {
            cacheMutex.withLock { cachedContacts = null }
            Log.w(TAG, "Contacts permission unavailable during refresh", e)
        } catch (e: RuntimeException) {
            cacheMutex.withLock { cachedContacts = null }
            Log.w(TAG, "Could not refresh contacts cache", e)
        }
    }

    private suspend fun ensureReadPermission(context: Context) {
        if (ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_CONTACTS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            cacheMutex.withLock { cachedContacts = null }
            throw SecurityException("READ_CONTACTS permission is not granted")
        }
    }

    private fun queryContacts(context: Context): List<PhoneContact> {
        val resolver = context.contentResolver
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

        val nameFieldsByContactId = queryNameFields(context)
        return cursor.use { result ->
            val idColumn = result.getColumnIndexOrThrow(Phone.CONTACT_ID)
            val nameColumn = result.getColumnIndexOrThrow(Phone.DISPLAY_NAME)
            val numberColumn = result.getColumnIndexOrThrow(Phone.NUMBER)
            val contacts = mutableListOf<PhoneContact>()
            while (result.moveToNext()) {
                val contactId = result.getLong(idColumn)
                val displayName = result.getString(nameColumn).orEmpty().trim()
                val phoneNumber = result.getString(numberColumn).orEmpty().trim()
                if (displayName.isBlank() || phoneNumber.isBlank()) continue

                val extra = nameFieldsByContactId[contactId]
                contacts += PhoneContact(
                    id = contactId,
                    displayName = displayName,
                    phoneNumber = phoneNumber,
                    firstName = extra?.firstName.orEmpty(),
                    middleName = extra?.middleName.orEmpty(),
                    lastName = extra?.lastName.orEmpty(),
                    nickname = extra?.nickname.orEmpty(),
                )
            }
            ContactDeduplicator.merge(contacts)
        }
    }

    private fun queryNameFields(context: Context): Map<Long, ContactNameFields> {
        val resolver = context.contentResolver
        val projection = arrayOf(
            Data.CONTACT_ID,
            Data.MIMETYPE,
            Data.DATA1,
            Data.DATA2,
            Data.DATA3,
            Data.DATA5,
        )
        val cursor = try {
            resolver.query(
                Data.CONTENT_URI,
                projection,
                "${Data.MIMETYPE} IN (?, ?)",
                arrayOf(StructuredName.CONTENT_ITEM_TYPE, Nickname.CONTENT_ITEM_TYPE),
                null,
            )
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not query structured contact names and nicknames", e)
            return emptyMap()
        } ?: return emptyMap()

        val resultByContact = mutableMapOf<Long, ContactNameFields>()
        cursor.use { rows ->
            val idCol = rows.getColumnIndexOrThrow(Data.CONTACT_ID)
            val mimeCol = rows.getColumnIndexOrThrow(Data.MIMETYPE)
            val data1Col = rows.getColumnIndexOrThrow(Data.DATA1)
            val data2Col = rows.getColumnIndexOrThrow(Data.DATA2)
            val data3Col = rows.getColumnIndexOrThrow(Data.DATA3)
            val data5Col = rows.getColumnIndexOrThrow(Data.DATA5)

            while (rows.moveToNext()) {
                val contactId = rows.getLong(idCol)
                val mime = rows.getString(mimeCol).orEmpty()
                val current = resultByContact[contactId] ?: ContactNameFields()
                resultByContact[contactId] = when (mime) {
                    StructuredName.CONTENT_ITEM_TYPE -> current.copy(
                        firstName = current.firstName.ifBlank { rows.getString(data2Col).orEmpty().trim() },
                        middleName = current.middleName.ifBlank { rows.getString(data5Col).orEmpty().trim() },
                        lastName = current.lastName.ifBlank { rows.getString(data3Col).orEmpty().trim() },
                    )
                    Nickname.CONTENT_ITEM_TYPE -> current.copy(
                        nickname = current.nickname.ifBlank { rows.getString(data1Col).orEmpty().trim() },
                    )
                    else -> current
                }
            }
        }
        return resultByContact
    }

    private data class ContactNameFields(
        val firstName: String = "",
        val middleName: String = "",
        val lastName: String = "",
        val nickname: String = "",
    )
}
