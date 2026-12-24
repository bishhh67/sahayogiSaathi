package com.sahayogisathi.app.data

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppDatabaseTest {

    private lateinit var db: AppDatabase
    private lateinit var aliasDao: ContactAliasDao
    private lateinit var historyDao: CommandHistoryDao

    @Before
    fun createDb() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        aliasDao = db.contactAliasDao()
        historyDao = db.commandHistoryDao()
    }

    @After
    fun closeDb() {
        db.close()
    }

    @Test
    fun insertQueryUpdateAndDeleteContactAlias() = runTest {
        val id = aliasDao.insert(
            ContactAliasEntity(
                aliasSpoken = "छोरा",
                aliasNormalized = "chhora",
                contactName = "Ramesh Sharma",
                phoneNumber = "9841000001",
            ),
        )
        val found = aliasDao.findByNormalizedAlias("chhora")
        assertNotNull(found)
        assertEquals("Ramesh Sharma", found!!.contactName)

        aliasDao.update(found.copy(contactName = "Ramesh Prasad Sharma"))
        assertEquals("Ramesh Prasad Sharma", aliasDao.findByNormalizedAlias("chhora")!!.contactName)

        aliasDao.deleteById(id)
        assertNull(aliasDao.findByNormalizedAlias("chhora"))
    }

    @Test(expected = SQLiteConstraintException::class)
    fun uniqueIndexPreventsDuplicateNormalizedAlias() = runTest {
        aliasDao.insert(
            ContactAliasEntity(
                aliasSpoken = "छोरा",
                aliasNormalized = "chhora",
                contactName = "Ramesh",
                phoneNumber = "9841000001",
            ),
        )
        aliasDao.insert(
            ContactAliasEntity(
                aliasSpoken = "Chhora",
                aliasNormalized = "chhora",
                contactName = "Other",
                phoneNumber = "9841000002",
            ),
        )
    }

    @Test
    fun recordsAndClearsCommandHistory() = runTest {
        historyDao.insert(CommandHistoryEntity(utterance = "YouTube kholnu", intentName = "OPEN_APP", succeeded = true))
        historyDao.clearAll()
    }
}
