package com.sahayogisathi.app.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "contact_aliases",
    indices = [Index(value = ["aliasNormalized"], unique = true)],
)
data class ContactAliasEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val aliasSpoken: String,
    val aliasNormalized: String,
    val contactName: String,
    val phoneNumber: String,
    val createdAtMs: Long = System.currentTimeMillis(),
)

@Entity(tableName = "command_history")
data class CommandHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val utterance: String,
    val intentName: String,
    val succeeded: Boolean,
    val timestampMs: Long = System.currentTimeMillis(),
)
