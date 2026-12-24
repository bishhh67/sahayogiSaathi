package com.sahayogisathi.app.data

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        ContactAliasEntity::class,
        CommandHistoryEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun contactAliasDao(): ContactAliasDao
    abstract fun commandHistoryDao(): CommandHistoryDao
}
