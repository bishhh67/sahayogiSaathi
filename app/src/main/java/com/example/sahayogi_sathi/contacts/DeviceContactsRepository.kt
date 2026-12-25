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
import android.provider.ContactsContract.CommonDataKinds.Phone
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

                contacts += PhoneContact(
                    id = contactId,
                    displayName = displayName,
                    phoneNumber = phoneNumber,
                )
            }
            ContactDeduplicator.merge(contacts)
        }
    }
}
